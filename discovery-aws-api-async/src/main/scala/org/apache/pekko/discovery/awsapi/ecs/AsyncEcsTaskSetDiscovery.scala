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

package org.apache.pekko.discovery.awsapi.ecs

import java.net.InetAddress
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

import scala.concurrent.duration._
import scala.concurrent.{ ExecutionContext, Future }
import scala.jdk.CollectionConverters._
import scala.jdk.FutureConverters._
import scala.util.Try

import com.github.pjfanning.pekkohttpjsoniterscala.JsoniterScalaSupport._
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker
import org.apache.pekko
import pekko.Done
import pekko.actor.{ ActorSystem, CoordinatedShutdown }
import pekko.annotation.ApiMayChange
import pekko.discovery.ServiceDiscovery.{ Resolved, ResolvedTarget }
import pekko.discovery.awsapi.ecs.AsyncEcsTaskSetDiscovery.resolveTasks
import pekko.discovery.{ Lookup, ServiceDiscovery }
import pekko.http.scaladsl.model._
import pekko.http.scaladsl.unmarshalling.Unmarshal
import pekko.http.scaladsl.{ Http, HttpExt }
import pekko.pattern.after
import pekko.stream.Materializer
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.retries.DefaultRetryStrategy
import software.amazon.awssdk.services.ecs._
import software.amazon.awssdk.services.ecs.model.{
  DescribeTasksRequest,
  DesiredStatus,
  ListTasksRequest,
  Tag => _,
  Task,
  TaskField
}

@ApiMayChange
class AsyncEcsTaskSetDiscovery(system: ActorSystem) extends ServiceDiscovery {

  private val config = system.settings.config.getConfig("pekko.discovery.aws-api-ecs-task-set-async")
  private val cluster = config.getString("cluster")

  private[ecs] def createEcsClient(): EcsAsyncClient = {
    val conf = ClientOverrideConfiguration.builder().retryStrategy(DefaultRetryStrategy.doNotRetry()).build()
    EcsAsyncClient.builder().overrideConfiguration(conf).build()
  }

  // holds the client once it has been successfully built, so that shutdown never forces
  // (or re-attempts) the lazy initialisation
  private val builtEcsClient = new AtomicReference[EcsAsyncClient]()

  // set when coordinated shutdown closes the client, so that a client whose construction was still
  // in progress at that point is closed as soon as it has been built rather than leaked
  @volatile private var shuttingDown = false

  private lazy val ecsClient: EcsAsyncClient = {
    val client = createEcsClient()
    builtEcsClient.set(client)
    // shutdown started while the client was being built, and so found nothing to close
    if (shuttingDown) takeBuiltEcsClient().foreach(close)
    client
  }

  private def takeBuiltEcsClient(): Option[EcsAsyncClient] = Option(builtEcsClient.getAndSet(null))

  private lazy val blockingEc: ExecutionContext =
    system.dispatchers.lookup("pekko.actor.default-blocking-io-dispatcher")

  // closing the client blocks until the underlying HTTP client has shut down, so it is kept off the
  // calling thread - a coordinated shutdown task, or a lookup overtaken by shutdown
  private def close(client: EcsAsyncClient): Future[Done] =
    Future {
      client.close()
      Done
    }(blockingEc)

  /**
   * The client to send a request with. Fails once shutdown has started: no client is built from then
   * on, and one that shutdown has closed - or is closing - is never handed out for a request.
   */
  private def activeEcsClient(): EcsAsyncClient = {
    def ensureNotShutDown(): Unit =
      if (shuttingDown) throw new IllegalStateException("ECS service discovery has been shut down")
    ensureNotShutDown()
    val client = ecsClient
    // shutdown may have started while the client was being built
    ensureNotShutDown()
    client
  }

  private implicit val actorSystem: ActorSystem = system
  private implicit val ec: ExecutionContext = system.dispatcher

  private val httpClient: HttpExt = Http()

  CoordinatedShutdown(system).addTask(CoordinatedShutdown.PhaseServiceUnbind, "ecs-task-set-async-client-close") { () =>
    shuttingDown = true
    takeBuiltEcsClient() match {
      case None         => Future.successful(Done)
      case Some(client) => close(client)
    }
  }

  override def lookup(lookup: Lookup, resolveTimeout: FiniteDuration): Future[Resolved] =
    Future.firstCompletedOf(
      Seq(
        after(resolveTimeout, using = system.scheduler)(
          Future.failed(new TimeoutException(s"$lookup timed out after $resolveTimeout"))),
        Future.fromTry(Try(activeEcsClient())).flatMap(resolveTasks(_, cluster, httpClient)).map(tasks =>
          Resolved(
            serviceName = lookup.serviceName,
            addresses = for {
              task <- tasks
              container <- task.containers().asScala
              networkInterface <- container.networkInterfaces().asScala
            } yield {
              val address = networkInterface.privateIpv4Address()
              ResolvedTarget(host = address, port = None, address = Try(InetAddress.getByName(address)).toOption)
            }))))

}

@ApiMayChange
object AsyncEcsTaskSetDiscovery {

  private case class TaskMetadata(TaskARN: String)
  private case class TaskSet(value: String) extends AnyVal

  private implicit val orderFormat: JsonValueCodec[TaskMetadata] = JsonCodecMaker.make

  private val ECS_CONTAINER_METADATA_URI_PATH = "ECS_CONTAINER_METADATA_URI"

  private def resolveTasks(ecsClient: EcsAsyncClient, cluster: String, httpClient: HttpExt)(
      implicit
      ec: ExecutionContext,
      mat: Materializer): Future[Seq[Task]] =
    for {
      taskArn <- resolveTaskMetadata(httpClient).map(_.map(_.TaskARN))
      taskSet <- taskArn match {
        case Some(arn) => resolveTaskSet(ecsClient, cluster, arn)
        case None      => Future.successful(None)
      }
      taskArns <- taskSet match {
        case Some(ts) => listTaskArns(ecsClient, cluster, ts)
        case None     => Future.successful(Seq.empty[String])
      }
      tasks <- describeTasks(ecsClient, cluster, taskArns)
    } yield tasks

  // https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-metadata-endpoint-v3.html
  private def resolveTaskMetadata(httpClient: HttpExt)(
      implicit
      ec: ExecutionContext,
      mat: Materializer): Future[Option[TaskMetadata]] = {
    val ecsContainerMetadataUri = sys.env.get(ECS_CONTAINER_METADATA_URI_PATH) match {
      case Some(uri) => uri
      case None      =>
        throw new IllegalStateException("The environment variable ECS_CONTAINER_METADATA_URI cannot be found")
    }

    httpClient.singleRequest(HttpRequest(uri = s"$ecsContainerMetadataUri/task")).flatMap {
      case HttpResponse(StatusCodes.OK, _, entity, _) =>
        val metadata = Unmarshal(entity).to[TaskMetadata].map(Option(_))
        metadata
      case resp: HttpResponse =>
        resp.discardEntityBytes()
        Future.successful(None)
    }
  }

  private def resolveTaskSet(ecsClient: EcsAsyncClient, cluster: String, taskArn: String)(
      implicit ec: ExecutionContext): Future[Option[TaskSet]] =
    ecsClient.describeTasks(
      DescribeTasksRequest.builder().cluster(cluster).tasks(taskArn).include(TaskField.TAGS).build()).asScala.map(
      _.tasks().asScala.headOption).map(_.map(task => TaskSet(task.startedBy())))

  private def listTaskArns(
      ecsClient: EcsAsyncClient,
      cluster: String,
      taskSet: TaskSet,
      pageTaken: Option[String] = None,
      accumulator: Seq[String] = Seq.empty)(implicit ec: ExecutionContext): Future[Seq[String]] =
    for {
      listTasksResponse <- ecsClient.listTasks(
        ListTasksRequest
          .builder()
          .cluster(cluster)
          .startedBy(taskSet.value)
          .nextToken(pageTaken.orNull)
          .desiredStatus(DesiredStatus.RUNNING)
          .build()).asScala
      accumulatedTasksArns = accumulator ++ listTasksResponse.taskArns().asScala
      taskArns <- listTasksResponse.nextToken() match {
        case null =>
          Future.successful(accumulatedTasksArns)

        case nextPageToken =>
          listTaskArns(
            ecsClient,
            cluster,
            taskSet,
            Some(nextPageToken),
            accumulatedTasksArns)
      }
    } yield taskArns

  private def describeTasks(ecsClient: EcsAsyncClient, cluster: String, taskArns: Seq[String])(
      implicit ec: ExecutionContext): Future[Seq[Task]] =
    for {
      // Each DescribeTasksRequest can contain at most 100 task ARNs.
      describeTasksResponses <- Future.traverse(taskArns.grouped(100))(taskArnGroup =>
        ecsClient.describeTasks(
          DescribeTasksRequest.builder().cluster(cluster).tasks(taskArnGroup.asJava).include(
            TaskField.TAGS).build()).asScala)
      tasks = describeTasksResponses.flatMap(_.tasks().asScala).toList
    } yield tasks

}
