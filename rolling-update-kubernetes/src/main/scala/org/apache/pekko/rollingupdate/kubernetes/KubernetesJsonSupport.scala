/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * license agreements; and to You under the Apache License, version 2.0:
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * This file is part of the Apache Pekko project, which was derived from Akka.
 */

/*
 * Copyright (C) 2017-2023 Lightbend Inc. <https://www.lightbend.com>
 */

package org.apache.pekko.rollingupdate.kubernetes

import com.github.pjfanning.pekkohttpjsoniterscala.JsoniterScalaSupport
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.github.plokhotnyuk.jsoniter_scala.macros.{ CodecMakerConfig, JsonCodecMaker }
import org.apache.pekko.annotation.InternalApi

/**
 * INTERNAL API
 */
@InternalApi
case class ReplicaAnnotation(`deployment.kubernetes.io/revision`: String)

/**
 * INTERNAL API
 */
@InternalApi
case class ReplicaSetMetadata(annotations: ReplicaAnnotation)

/**
 * INTERNAL API
 */
@InternalApi
case class ReplicaSet(metadata: ReplicaSetMetadata)

/**
 * INTERNAL API
 */
@InternalApi
case class PodOwnerRef(name: String, kind: String)

/**
 * INTERNAL API
 */
@InternalApi
case class PodMetadata(ownerReferences: Seq[PodOwnerRef])

/**
 * INTERNAL API
 */
@InternalApi
case class Pod(metadata: PodMetadata)

/**
 * INTERNAL API
 */
@InternalApi
case class PodCostCustomResource(
    metadata: Metadata,
    spec: Spec,
    kind: String = "PodCost",
    apiVersion: String = "pekko.apache.org/v1")

/**
 * INTERNAL API
 */
@InternalApi
case class Metadata(name: String, resourceVersion: Option[String])

/**
 * INTERNAL API
 */
@InternalApi
case class Spec(pods: Seq[PodCost])

/**
 * INTERNAL API
 */
@InternalApi
trait KubernetesJsonSupport extends JsoniterScalaSupport {
  implicit val metadataFormat: JsonValueCodec[Metadata] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podCostFormat: JsonValueCodec[PodCost] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val specFormat: JsonValueCodec[Spec] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podCostCustomResourceFormat: JsonValueCodec[PodCostCustomResource] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))

  implicit val podOwnerRefFormat: JsonValueCodec[PodOwnerRef] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podMetadataFormat: JsonValueCodec[PodMetadata] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podFormat: JsonValueCodec[Pod] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))

  implicit val replicaAnnotationFormat: JsonValueCodec[ReplicaAnnotation] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val replicaSetMetadataFormat: JsonValueCodec[ReplicaSetMetadata] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
  implicit val podReplicaSetFormat: JsonValueCodec[ReplicaSet] = JsonCodecMaker.make(
    CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withRequireCollectionFields(
      true).withRequireDefaultFields(true))
}
