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

import com.github.plokhotnyuk.jsoniter_scala.core.{ writeToString, JsonValueCodec }
import com.github.plokhotnyuk.jsoniter_scala.macros.{ CodecMakerConfig, JsonCodecMaker }
import org.apache.pekko
import pekko.actor.Address
import pekko.cluster.{ ClusterEvent, Member, MemberStatus, UniqueAddress }
import pekko.http.scaladsl.model.sse.ServerSentEvent

/**
 * Encodes a supplied `ClusterEvent.ClusterDomainEvent` into a `ServerSentEvent`.
 */
object ClusterDomainEventServerSentEventEncoder {
  // The JSON shapes of the events. Fields are written in the order they are declared in, which is the
  // alphabetical order that the events have always been written in.
  private final case class UniqueAddressJson(address: String, longUid: Long)
  private final case class MemberJson(
      dataCenter: String,
      roles: Vector[String],
      status: String,
      uniqueAddress: UniqueAddressJson)
  private final case class MemberEventJson(member: MemberJson, previousStatus: Option[String], `type`: String)
  private final case class LeaderEventJson(address: Option[String], role: Option[String], `type`: String)
  private final case class DataCenterEventJson(dataCenter: Option[String], `type`: String)

  private val memberEventFormat: JsonValueCodec[MemberEventJson] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  private val leaderEventFormat: JsonValueCodec[LeaderEventJson] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  private val dataCenterEventFormat: JsonValueCodec[DataCenterEventJson] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))

  def encode(event: ClusterEvent.ClusterDomainEvent): Option[ServerSentEvent] = {
    def sse(eventType: String, data: String): Some[ServerSentEvent] =
      Some(ServerSentEvent(data = data, eventType = Some(eventType)))

    def memberSse(eventType: String, member: Member, previousStatus: Option[MemberStatus] = None) =
      sse(
        eventType,
        writeToString(MemberEventJson(encode(member), previousStatus.map(encode), eventType))(memberEventFormat))

    def leaderSse(eventType: String, address: Option[Address], role: Option[String] = None) =
      sse(eventType, writeToString(LeaderEventJson(address.map(_.toString), role, eventType))(leaderEventFormat))

    def dataCenterSse(eventType: String, dataCenter: Option[String]) =
      sse(eventType, writeToString(DataCenterEventJson(dataCenter, eventType))(dataCenterEventFormat))

    event match {
      case memberEvent: ClusterEvent.MemberEvent =>
        memberEvent match {
          case ClusterEvent.MemberJoined(member) =>
            memberSse("MemberJoined", member)

          case ClusterEvent.MemberWeaklyUp(member) =>
            memberSse("MemberWeaklyUp", member)

          case ClusterEvent.MemberUp(member) =>
            memberSse("MemberUp", member)

          case ClusterEvent.MemberLeft(member) =>
            memberSse("MemberLeft", member)

          case ClusterEvent.MemberExited(member) =>
            memberSse("MemberExited", member)

          case ClusterEvent.MemberDowned(member) =>
            memberSse("MemberDowned", member)

          case ClusterEvent.MemberRemoved(member, previousStatus) =>
            memberSse("MemberRemoved", member, Some(previousStatus))

          case _ =>
            None
        }

      case leaderChanged: ClusterEvent.LeaderChanged =>
        leaderSse("LeaderChanged", leaderChanged.leader)

      case roleLeaderChanged: ClusterEvent.RoleLeaderChanged =>
        leaderSse("RoleLeaderChanged", roleLeaderChanged.leader, Some(roleLeaderChanged.role))

      case ClusterEvent.ClusterShuttingDown =>
        dataCenterSse("ClusterShuttingDown", None)

      case reachabilityEvent: ClusterEvent.ReachabilityEvent =>
        reachabilityEvent match {
          case ClusterEvent.UnreachableMember(member) =>
            memberSse("UnreachableMember", member)

          case ClusterEvent.ReachableMember(member) =>
            memberSse("ReachableMember", member)
        }

      case dataCenterReachabilityEvent: ClusterEvent.DataCenterReachabilityEvent =>
        dataCenterReachabilityEvent match {
          case ClusterEvent.UnreachableDataCenter(dataCenter) =>
            dataCenterSse("UnreachableDataCenter", Some(dataCenter))
          case ClusterEvent.ReachableDataCenter(dataCenter) =>
            dataCenterSse("ReachableDataCenter", Some(dataCenter))
        }

      case _ =>
        // these are either internal events we don't want to expose, or new events
        // that this code is unaware of. either way, let's ignore them

        None
    }
  }

  private def encode(address: UniqueAddress): UniqueAddressJson =
    UniqueAddressJson(address.address.toString, address.longUid)

  private def encode(memberStatus: MemberStatus): String =
    memberStatus match {
      case MemberStatus.Joining  => "Joining"
      case MemberStatus.WeaklyUp => "WeaklyUp"
      case MemberStatus.Up       => "Up"
      case MemberStatus.Leaving  => "Leaving"
      case MemberStatus.Exiting  => "Exiting"
      case MemberStatus.Down     => "Down"
      case MemberStatus.Removed  => "Removed"
      case other                 => other.toString
    }

  private def encode(member: Member): MemberJson = MemberJson(
    dataCenter = member.dataCenter,
    roles = member.roles.toVector,
    status = encode(member.status),
    uniqueAddress = encode(member.uniqueAddress))
}
