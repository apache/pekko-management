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

package org.apache.pekko.discovery.kubernetes

import java.nio.charset.StandardCharsets

import com.github.pjfanning.pekkohttpjsoniterscala.JsoniterScalaSupport
import com.github.plokhotnyuk.jsoniter_scala.core.{ JsonReader, JsonValueCodec, JsonWriter }
import com.github.plokhotnyuk.jsoniter_scala.macros.{ CodecMakerConfig, JsonCodecMaker }
import org.apache.pekko
import pekko.annotation.InternalApi
import pekko.discovery.kubernetes.PodList.{
  Added,
  Bookmark,
  Deleted,
  Error,
  Metadata,
  Modified,
  Pod,
  PodSpec,
  PodStatus,
  WatchEvent,
  WatchEventType
}

/**
 * INTERNAL API
 */
@InternalApi private[pekko] object JsonFormat extends JsoniterScalaSupport {
  // Only the keys of `ContainerStatus.state` are used, so its values are skipped rather than read.
  private implicit val unitFormat: JsonValueCodec[Unit] = new JsonValueCodec[Unit] {
    def decodeValue(in: JsonReader, default: Unit): Unit = in.skip()
    def encodeValue(x: Unit, out: JsonWriter): Unit = out.writeVal(1)
    def nullValue: Unit = ()
  }

  private implicit val podStatusFormat: JsonValueCodec[PodStatus] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podFormat: JsonValueCodec[Pod] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podListFormat: JsonValueCodec[PodList] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))

  implicit val watchEventTypeFormat: JsonValueCodec[WatchEventType] = new JsonValueCodec[WatchEventType] {
    def decodeValue(in: JsonReader, default: WatchEventType): WatchEventType = in.readString(null) match {
      case "ADDED"    => Added
      case "MODIFIED" => Modified
      case "DELETED"  => Deleted
      case "BOOKMARK" => Bookmark
      case "ERROR"    => Error
      case other      => in.decodeError(s"Unknown watch event type: $other")
    }

    def encodeValue(x: WatchEventType, out: JsonWriter): Unit = out.writeVal(x match {
      case Added    => "ADDED"
      case Modified => "MODIFIED"
      case Deleted  => "DELETED"
      case Bookmark => "BOOKMARK"
      case Error    => "ERROR"
    })

    def nullValue: WatchEventType = null
  }

  /** A scalar field of a `Status`, kept as text whatever its JSON type is. */
  private final case class StatusField(text: String)

  private implicit val statusFieldFormat: JsonValueCodec[StatusField] = new JsonValueCodec[StatusField] {
    def decodeValue(in: JsonReader, default: StatusField): StatusField = {
      val isString = in.isNextToken('"')
      in.rollbackToken()
      if (isString) StatusField(in.readString(null))
      else StatusField(new String(in.readRawValAsBytes(), StandardCharsets.UTF_8).trim)
    }
    def encodeValue(x: StatusField, out: JsonWriter): Unit = out.writeVal(x.text)
    def nullValue: StatusField = null
  }

  /** The `status` of a watched object: an object for a pod, but a plain string for a `Status`. */
  private final case class WatchObjectStatus(podStatus: Option[PodStatus])

  private implicit val watchObjectStatusFormat: JsonValueCodec[WatchObjectStatus] =
    new JsonValueCodec[WatchObjectStatus] {
      def decodeValue(in: JsonReader, default: WatchObjectStatus): WatchObjectStatus = {
        val isObject = in.isNextToken('{')
        in.rollbackToken()
        if (isObject) WatchObjectStatus(Some(podStatusFormat.decodeValue(in, podStatusFormat.nullValue)))
        else {
          in.skip()
          WatchObjectStatus(None)
        }
      }
      def encodeValue(x: WatchObjectStatus, out: JsonWriter): Unit = x.podStatus match {
        case Some(podStatus) => podStatusFormat.encodeValue(podStatus, out)
        case None            => out.writeNull()
      }
      def nullValue: WatchObjectStatus = null
    }

  /**
   * What a watch event carries as its `object`: a pod or, for an `ERROR` event, a `Status`. Which of the
   * two it is depends on the event's `type`, which need not come before the `object`, so this reads the
   * fields of both.
   */
  private final case class WatchObject(
      spec: Option[PodSpec],
      status: Option[WatchObjectStatus],
      metadata: Option[Metadata],
      code: Option[StatusField],
      reason: Option[StatusField],
      message: Option[StatusField])

  private final case class RawWatchEvent(`type`: WatchEventType, `object`: Option[WatchObject])

  private val rawWatchEventFormat: JsonValueCodec[RawWatchEvent] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))

  implicit val watchEventFormat: JsonValueCodec[WatchEvent] = new JsonValueCodec[WatchEvent] {
    def decodeValue(in: JsonReader, default: WatchEvent): WatchEvent = {
      val raw = rawWatchEventFormat.decodeValue(in, rawWatchEventFormat.nullValue)
      if (raw eq null) in.decodeError("WatchEvent expected")
      else
        raw.`type` match {
          case Error =>
            // the object is a `Status` - whose own `status` field is a string - so it cannot be read as a pod
            val message = raw.`object`.toList
              .flatMap(status => List("code" -> status.code, "reason" -> status.reason, "message" -> status.message))
              .collect { case (key, Some(field)) => s"$key=${field.text}" }
            WatchEvent(Error, Pod(None, None, None), if (message.isEmpty) None else Some(message.mkString(", ")))
          case eventType =>
            raw.`object` match {
              case Some(pod) => WatchEvent(eventType, Pod(pod.spec, pod.status.flatMap(_.podStatus), pod.metadata))
              case None      => in.decodeError("WatchEvent without an object")
            }
        }
    }

    def encodeValue(x: WatchEvent, out: JsonWriter): Unit = {
      out.writeObjectStart()
      out.writeNonEscapedAsciiKey("type")
      watchEventTypeFormat.encodeValue(x.eventType, out)
      out.writeNonEscapedAsciiKey("object")
      podFormat.encodeValue(x.pod, out)
      out.writeObjectEnd()
    }

    def nullValue: WatchEvent = null
  }
}
