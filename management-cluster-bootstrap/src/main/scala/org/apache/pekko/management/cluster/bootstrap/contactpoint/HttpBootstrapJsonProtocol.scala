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

package org.apache.pekko.management.cluster.bootstrap.contactpoint

import com.github.pjfanning.pekkohttpjsoniterscala.JsoniterScalaSupport
import com.github.plokhotnyuk.jsoniter_scala.core.{ JsonReader, JsonValueCodec, JsonWriter }
import com.github.plokhotnyuk.jsoniter_scala.macros.{ CodecMakerConfig, JsonCodecMaker }
import org.apache.pekko
import pekko.actor.{ Address, AddressFromURIString }

trait HttpBootstrapJsonProtocol extends JsoniterScalaSupport {
  import HttpBootstrapJsonProtocol._

  implicit object AddressFormat extends JsonValueCodec[Address] {
    override def decodeValue(in: JsonReader, default: Address): Address = {
      val s = in.readString(null)
      if (s eq null) in.decodeError("Illegal address value! Was [null]")
      else AddressFromURIString.parse(s)
    }

    override def encodeValue(x: Address, out: JsonWriter): Unit = out.writeVal(x.toString)

    override def nullValue: Address = null
  }
  implicit val SeedNodeFormat: JsonValueCodec[SeedNode] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val ClusterMemberFormat: JsonValueCodec[ClusterMember] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val ClusterMembersFormat: JsonValueCodec[SeedNodes] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
}

object HttpBootstrapJsonProtocol {

  final case class SeedNode(address: Address)

  // we use Address since we want to know which protocol is being used (tcp, artery, artery-tcp etc)
  final case class ClusterMember(node: Address, nodeUid: Long, status: String, roles: Set[String])
  implicit val clusterMemberOrdering: Ordering[ClusterMember] = Ordering.by(_.node)

  final case class SeedNodes(selfNode: Address, seedNodes: Set[ClusterMember])

}
