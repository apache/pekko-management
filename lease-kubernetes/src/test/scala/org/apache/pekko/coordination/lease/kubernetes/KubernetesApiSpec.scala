/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * license agreements; and to You under the Apache License, version 2.0:
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * This file is part of the Apache Pekko project, which was derived from Akka.
 */

/*
 * Copyright (C) 2017-2021 Lightbend Inc. <https://www.lightbend.com>
 */

package org.apache.pekko.coordination.lease.kubernetes

import java.io.{ File, IOException }
import java.nio.file.{ Files, Path }
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.{ Future, Promise }
import scala.concurrent.duration._
import org.apache.pekko
import pekko.Done
import pekko.actor.ActorSystem
import pekko.coordination.lease.kubernetes.internal.{ KubernetesApiImpl, NativeKubernetesApiImpl }
import pekko.coordination.lease.LeaseException
import pekko.dispatch.Dispatchers.DefaultBlockingDispatcherId
import pekko.http.scaladsl.model.{ HttpRequest, HttpResponse, StatusCodes }
import pekko.testkit.TestKit
import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock
import com.github.tomakehurst.wiremock.client.WireMock._
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig
import com.typesafe.config.ConfigFactory
import org.scalatest.BeforeAndAfterAll
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpecLike

class KubernetesApiSpec
    extends TestKit(
      ActorSystem(
        "KubernetesApiSpec",
        ConfigFactory.parseString("""pekko.coordination.lease.kubernetes {
        |    lease-operation-timeout = 10s
        |}
        |""".stripMargin)))
    with ScalaFutures
    with AnyWordSpecLike
    with BeforeAndAfterAll
    with Matchers
    with BeforeAndAfterEach {

  val wireMockServer = new WireMockServer(wireMockConfig().port(0))
  wireMockServer.start()

  // Generous request deadline for the functional tests. Every request inside
  // `AbstractKubernetesApiImpl.makeRequest` is raced against `apiServerRequestTimeout`, and the
  // first HTTP request through Pekko HTTP pays connection-pool/JIT warm-up cost (observed ~0.8s
  // locally, more on a loaded CI box). A 1s deadline here is what made this suite flaky: the
  // warm-up request would lose the race and fail with a spurious LeaseTimeoutException.
  // See https://github.com/apache/pekko-management/issues/216
  private val robustRequestTimeout = 10.seconds

  val settings = new KubernetesSettings(
    "",
    "",
    "localhost",
    wireMockServer.port(),
    namespace = Some("lease"),
    "",
    apiServerRequestTimeout = robustRequestTimeout,
    secure = false,
    bodyReadTimeout = robustRequestTimeout)

  // Short deadline used ONLY by the deliberate "timeout on ..." tests, so they fail fast.
  val timeoutSettings = new KubernetesSettings(
    "",
    "",
    "localhost",
    wireMockServer.port(),
    namespace = Some("lease"),
    "",
    apiServerRequestTimeout = 1.second,
    secure = false)

  WireMock.configureFor(settings.apiServerPort)

  implicit val patience: PatienceConfig = PatienceConfig(testKitSettings.DefaultTimeout.duration.*(2))

  val underTest = new KubernetesApiImpl(system, settings) {
    // avoid touching slow CI filesystem
    override protected def readConfigVarFromFilesystem(path: String, name: String): Future[Option[String]] =
      Future.successful(None)
  }

  // Same as `underTest`, but with the short `timeoutSettings`, for the deliberate timeout tests.
  val underTestTimeouts = new KubernetesApiImpl(system, timeoutSettings) {
    // avoid touching slow CI filesystem
    override protected def readConfigVarFromFilesystem(path: String, name: String): Future[Option[String]] =
      Future.successful(None)
  }
  val leaseName = "lease-1"
  val client1 = "client-1"
  val client2 = "client-2"

  private def fileSettings(path: Path, namespace: Option[String] = None): KubernetesSettings =
    new KubernetesSettings(
      "",
      path.toString,
      "localhost",
      wireMockServer.port(),
      namespace,
      path.toString,
      apiServerRequestTimeout = robustRequestTimeout,
      secure = false)

  override protected def afterAll(): Unit = {
    TestKit.shutdownActorSystem(system)
  }

  override protected def beforeEach(): Unit = {
    wireMockServer.resetAll()
  }

  "Kubernetes lease resource" should {
    "be able to be created" in {
      val version = "1234"
      stubFor(
        post(urlEqualTo("/apis/pekko.apache.org/v1/namespaces/lease/leases/lease-1"))
          .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(s"""
               |{
               |    "apiVersion": "pekko.apache.org/v1",
               |    "kind": "Lease",
               |    "metadata": {
               |        "name": "lease-1",
               |        "namespace": "pekko-lease-tests",
               |        "resourceVersion": "$version",
               |        "selfLink": "/apis/pekko.apache.org/v1/namespaces/pekko-lease-tests/leases/lease-1",
               |        "uid": "c369949e-296c-11e9-9c62-16f8dd5735ba"
               |    },
               |    "spec": {
               |        "owner": "",
               |        "time": 1549439255948
               |    }
               |}
            """.stripMargin)))

      underTest.removeLease(leaseName).futureValue shouldEqual Done
      val leaseRecord = underTest.readOrCreateLeaseResource(leaseName).futureValue
      leaseRecord.owner shouldEqual None
      leaseRecord.version shouldNot equal("")
      leaseRecord.version shouldEqual version
    }

    "update a lease successfully" in {
      val owner = "client1"
      val lease = "lease-1"
      val version = "2"
      val updatedVersion = "3"
      val timestamp = System.currentTimeMillis()
      stubFor(
        put(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease"))
          .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(s"""
               |{
               |    "apiVersion": "pekko.apache.org/v1",
               |    "kind": "Lease",
               |    "metadata": {
               |        "name": "lease-1",
               |        "namespace": "pekko-lease-tests",
               |        "resourceVersion": "$updatedVersion",
               |        "selfLink": "/apis/pekko.apache.org/v1/namespaces/pekko-lease-tests/leases/$lease",
               |        "uid": "c369949e-296c-11e9-9c62-16f8dd5735ba"
               |    },
               |    "spec": {
               |        "owner": "$owner",
               |        "time": $timestamp
               |    }
               |}
            """.stripMargin)))

      val response = underTest.updateLeaseResource(lease, owner, version, timestamp).futureValue
      response shouldEqual Right(LeaseResource(Some(owner), updatedVersion, timestamp))
    }

    "update a lease conflict" in {
      val owner = "client1"
      val conflictedOwner = "client2"
      val lease = "lease-1"
      val version = "2"
      val updatedVersion = "3"
      val timestamp = System.currentTimeMillis()
      // Conflict
      stubFor(
        put(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease"))
          .willReturn(aResponse().withStatus(StatusCodes.Conflict.intValue)))

      // Read to get version
      stubFor(
        get(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease")).willReturn(
          aResponse().withStatus(StatusCodes.OK.intValue).withHeader("Content-Type", "application/json").withBody(s"""
               |{
               |    "apiVersion": "pekko.apache.org/v1",
               |    "kind": "Lease",
               |    "metadata": {
               |        "name": "lease-1",
               |        "namespace": "pekko-lease-tests",
               |        "resourceVersion": "$updatedVersion",
               |        "selfLink": "/apis/pekko.apache.org/v1/namespaces/pekko-lease-tests/leases/$lease",
               |        "uid": "c369949e-296c-11e9-9c62-16f8dd5735ba"
               |    },
               |    "spec": {
               |        "owner": "$conflictedOwner",
               |        "time": $timestamp
               |    }
               |}
            """.stripMargin)))

      val response = underTest.updateLeaseResource(lease, owner, version, timestamp).futureValue
      response shouldEqual Left(LeaseResource(Some(conflictedOwner), updatedVersion, timestamp))
    }

    "strip characters that are not valid in a resource name from the lease path" in {
      underTest.pathForLease("My_Lease.1@host:7355/x").futureValue.toString shouldEqual
      "/apis/pekko.apache.org/v1/namespaces/lease/leases/mylease.1host7355x"
    }

    "remove lease via DELETE" in {
      val lease = "lease-1"
      stubFor(
        delete(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease"))
          .willReturn(aResponse().withStatus(StatusCodes.OK.intValue)))

      val response = underTest.removeLease(lease).futureValue
      response shouldEqual Done
    }

    "timeout on readOrCreateLeaseResource" in {
      val owner = "client1"
      val lease = "lease-1"
      val version = "2"
      val timestamp = System.currentTimeMillis()

      stubFor(
        get(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease")).willReturn(
          aResponse()
            .withFixedDelay((timeoutSettings.apiServerRequestTimeout * 2).toMillis.toInt) // Oh noes
            .withStatus(StatusCodes.OK.intValue)
            .withHeader("Content-Type", "application/json")
            .withBody(s"""
               |{
               |    "apiVersion": "pekko.apache.org/v1",
               |    "kind": "Lease",
               |    "metadata": {
               |        "name": "lease-1",
               |        "namespace": "pekko-lease-tests",
               |        "resourceVersion": "$version",
               |        "selfLink": "/apis/pekko.apache.org/v1/namespaces/pekko-lease-tests/leases/$lease",
               |        "uid": "c369949e-296c-11e9-9c62-16f8dd5735ba"
               |    },
               |    "spec": {
               |        "owner": "$owner",
               |        "time": $timestamp
               |    }
               |}
            """.stripMargin)))

      underTestTimeouts
        .readOrCreateLeaseResource(lease)
        .failed
        .futureValue
        .getMessage shouldEqual s"Timed out reading lease $lease. Is the API server up?"
    }

    "timeout on create lease" in {
      val lease = "lease-1"

      stubFor(
        get(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease"))
          .willReturn(aResponse().withStatus(StatusCodes.NotFound.intValue)))

      stubFor(
        post(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease")).willReturn(
          aResponse()
            .withFixedDelay((timeoutSettings.apiServerRequestTimeout * 2).toMillis.toInt) // Oh noes
            .withStatus(StatusCodes.OK.intValue)
            .withHeader("Content-Type", "application/json")))

      underTestTimeouts
        .readOrCreateLeaseResource(lease)
        .failed
        .futureValue
        .getMessage shouldEqual s"Timed out creating lease $lease. Is the API server up?"
    }

    "timeout on updating lease" in {
      val lease = "lease-1"
      val owner = "client"
      stubFor(
        put(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease")).willReturn(
          aResponse()
            .withFixedDelay((timeoutSettings.apiServerRequestTimeout * 2).toMillis.toInt) // Oh noes
            .withStatus(StatusCodes.OK.intValue)
            .withHeader("Content-Type", "application/json")))

      underTestTimeouts.updateLeaseResource(lease, owner, "1").failed.futureValue.getMessage shouldEqual
      s"Timed out updating lease [$lease] to owner [$owner]. It is not known if the update happened. Is the API server up?"
    }

    "timeout on remove lease" in {
      val lease = "lease-1"
      stubFor(
        delete(urlEqualTo(s"/apis/pekko.apache.org/v1/namespaces/lease/leases/$lease")).willReturn(
          aResponse()
            .withFixedDelay((timeoutSettings.apiServerRequestTimeout * 2).toMillis.toInt) // Oh noes
            .withStatus(StatusCodes.OK.intValue)))

      underTestTimeouts.removeLease(lease).failed.futureValue.getMessage shouldEqual
      s"Timed out removing lease [$lease]. It is not known if the remove happened. Is the API server up?"
    }

    "use the missing-file fallbacks if the configured file disappears before it is opened" in {
      val ioDispatcher = "lease-test-file-io"
      val fileSystem = ActorSystem(
        "LeaseFileIO",
        ConfigFactory.parseString(s"""
          $DefaultBlockingDispatcherId {
            executor = "thread-pool-executor"
            thread-pool-executor.fixed-pool-size = 1
            thread-pool-executor.virtualize = off
          }
          $ioDispatcher = $${$DefaultBlockingDispatcherId}
          pekko.stream.materializer.blocking-io-dispatcher = "$ioDispatcher"
          """).resolve())
      val release = new CountDownLatch(1)
      try {
        val started = Promise[Unit]()
        fileSystem.dispatchers.lookup(ioDispatcher).execute(() => {
          started.success(())
          release.await()
        })
        started.future.futureValue

        val file = Files.createTempFile("lease-config", ".txt")
        try {
          val config = fileSettings(file)
          val legacy = new KubernetesApiImpl(fileSystem, config)
          val native = new NativeKubernetesApiImpl(fileSystem, config)
          val legacyToken = legacy.apiToken()
          val nativeToken = native.apiToken()
          val legacyPath = legacy.pathForLease("test")
          val nativePath = native.pathForLease("test")

          // Any separately scheduled existence probe sees the file before it is removed.
          val probesDone = Promise[Unit]()
          fileSystem.dispatchers.lookup(DefaultBlockingDispatcherId).execute(() => {
            val _ = probesDone.success(())
          })
          probesDone.future.futureValue
          legacyToken.isCompleted shouldBe false
          nativeToken.isCompleted shouldBe false

          Files.delete(file)
          release.countDown()
          legacyToken.futureValue shouldBe ""
          nativeToken.futureValue shouldBe ""
          legacyPath.futureValue.toString shouldBe "/apis/pekko.apache.org/v1/namespaces/default/leases/test"
          nativePath.futureValue.toString shouldBe "/apis/coordination.k8s.io/v1/namespaces/default/leases/test"
        } finally Files.deleteIfExists(file)
      } finally {
        release.countDown()
        TestKit.shutdownActorSystem(fileSystem)
      }
    }

    "not treat a directory at the token path as a missing token" in {
      val directory = Files.createTempDirectory("lease-token-directory")
      try {
        val config = fileSettings(directory, namespace = Some("lease"))
        new KubernetesApiImpl(system, config).apiToken().failed.futureValue shouldBe an[IOException]
        new NativeKubernetesApiImpl(system, config).apiToken().failed.futureValue shouldBe an[IOException]
      } finally Files.delete(directory)
    }

    "not cache token so it can be rotated" in {
      val path = File.createTempFile("kubernetes-api-spec", null)
      path.deleteOnExit()

      val newSettings = new KubernetesSettings(
        "",
        path.getAbsolutePath,
        "localhost",
        wireMockServer.port(),
        namespace = Some("lease"),
        "",
        apiServerRequestTimeout = 1.second,
        secure = false)

      val tokenTest = new KubernetesApiImpl(system, newSettings)

      val firstTokenValue = "first"
      val secondTokenValue = "second"

      Files.write(path.toPath, firstTokenValue.getBytes)
      tokenTest.apiToken().futureValue shouldEqual firstTokenValue
      Files.write(path.toPath, secondTokenValue.getBytes)
      tokenTest.apiToken().futureValue shouldEqual secondTokenValue
    }

    "retry on 401 to handle token timeout" in {
      val newSettings = new KubernetesSettings(
        "",
        "",
        "localhost",
        wireMockServer.port(),
        namespace = Some("lease"),
        "",
        apiServerRequestTimeout = robustRequestTimeout,
        secure = false)

      val toFail = new AtomicBoolean(true)
      val retryUnauthorized = new KubernetesApiImpl(system, newSettings) {
        // avoid touching slow CI filesystem
        override protected def readConfigVarFromFilesystem(path: String, name: String): Future[Option[String]] =
          Future.successful(None)

        override def makeRawRequest(request: HttpRequest): Future[HttpResponse] =
          if (toFail.getAndSet(false))
            Future.successful(HttpResponse(
              StatusCodes.Unauthorized
            ))
          else
            Future.successful(HttpResponse(
              StatusCodes.NotFound
            ))
      }

      retryUnauthorized.getLeaseResource("").futureValue shouldEqual None
    }

    "eventually return unauthorized LeaseException when token rotation is not happening" in {
      val newSettings = new KubernetesSettings(
        "",
        "",
        "localhost",
        wireMockServer.port(),
        namespace = Some("lease"),
        "",
        apiServerRequestTimeout = robustRequestTimeout,
        secure = false)

      val retryUnauthorized = new KubernetesApiImpl(system, newSettings) {
        // avoid touching slow CI filesystem
        override protected def readConfigVarFromFilesystem(path: String, name: String): Future[Option[String]] =
          Future.successful(None)

        override def makeRawRequest(request: HttpRequest): Future[HttpResponse] =
          Future.successful(HttpResponse(
            StatusCodes.Unauthorized
          ))
      }

      retryUnauthorized.getLeaseResource("").failed.futureValue shouldBe an[LeaseException]
    }

  }
}
