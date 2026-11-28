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

package org.apache.pekko.management.cluster

import com.github.pjfanning.pekkohttpjsoniterscala.JsoniterScalaSupport
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.github.plokhotnyuk.jsoniter_scala.macros.{ CodecMakerConfig, JsonCodecMaker }
import org.apache.pekko
import pekko.annotation.InternalApi

import scala.collection.immutable

final case class ClusterUnreachableMember(node: String, observedBy: Seq[String])
final case class ClusterMember(node: String, nodeUid: String, status: String, roles: Set[String])
object ClusterMember {
  implicit val clusterMemberOrdering: Ordering[ClusterMember] = Ordering.by(_.node)
}
final case class ClusterMembers(
    selfNode: String,
    members: Set[ClusterMember],
    unreachable: Seq[ClusterUnreachableMember],
    leader: Option[String],
    oldest: Option[String],
    oldestPerRole: Map[String, String])
final case class ClusterHttpManagementMessage(message: String)
final case class ShardEntityTypeKeys(entityTypeKeys: immutable.Set[String])
final case class ShardRegionInfo(shardId: String, numEntities: Int)
final case class ShardDetails(regions: Seq[ShardRegionInfo])

/** INTERNAL API */
@InternalApi private[pekko] sealed trait ClusterHttpManagementMemberOperation

/** INTERNAL API */
@InternalApi private[pekko] case object Down extends ClusterHttpManagementMemberOperation

/** INTERNAL API */
@InternalApi private[pekko] case object Leave extends ClusterHttpManagementMemberOperation

/** INTERNAL API */
@InternalApi private[pekko] case object Join extends ClusterHttpManagementMemberOperation

/** INTERNAL API */
@InternalApi private[pekko] object ClusterHttpManagementMemberOperation {
  def fromString(value: String): Option[ClusterHttpManagementMemberOperation] =
    Vector(Down, Leave, Join).find(_.toString.equalsIgnoreCase(value))
}

trait ClusterHttpManagementJsonProtocol extends JsoniterScalaSupport {
  implicit val clusterUnreachableMemberFormat: JsonValueCodec[ClusterUnreachableMember] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val clusterMemberFormat: JsonValueCodec[ClusterMember] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val clusterMembersFormat: JsonValueCodec[ClusterMembers] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val clusterMemberMessageFormat: JsonValueCodec[ClusterHttpManagementMessage] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val shardEntityTypeKeysFormat: JsonValueCodec[ShardEntityTypeKeys] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val shardRegionInfoFormat: JsonValueCodec[ShardRegionInfo] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val shardDetailsFormat: JsonValueCodec[ShardDetails] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
}
