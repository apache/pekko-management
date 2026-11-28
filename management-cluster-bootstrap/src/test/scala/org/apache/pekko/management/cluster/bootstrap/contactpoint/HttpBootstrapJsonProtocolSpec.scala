/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.pekko.management.cluster.bootstrap.contactpoint

import com.github.plokhotnyuk.jsoniter_scala.core.{ readFromString, writeToString }
import org.apache.pekko
import pekko.actor.{ Address, AddressFromURIString }
import pekko.management.cluster.bootstrap.contactpoint.HttpBootstrapJsonProtocol.{ ClusterMember, SeedNode, SeedNodes }
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.{ DefaultJsonProtocol, JsString, JsValue, RootJsonFormat }
import spray.json.enrichString

/**
 * The contact point protocol is spoken between nodes that can be on different versions during a rolling
 * update, so what it writes has to stay readable by the spray-json protocol of the earlier versions, and
 * it has to keep reading what that writes.
 */
class HttpBootstrapJsonProtocolSpec extends AnyWordSpec with Matchers with HttpBootstrapJsonProtocol {

  /** The protocol as it was defined with spray-json. */
  private object SprayJsonProtocol extends DefaultJsonProtocol {
    implicit object SprayAddressFormat extends RootJsonFormat[Address] {
      override def read(json: JsValue): Address = json match {
        case JsString(s) => AddressFromURIString.parse(s)
        case invalid     => throw new IllegalArgumentException(s"Illegal address value! Was [$invalid]")
      }

      override def write(obj: Address): JsValue = JsString(obj.toString)
    }
    val seedNodeFormat: RootJsonFormat[SeedNode] = jsonFormat1(SeedNode.apply)
    implicit val clusterMemberFormat: RootJsonFormat[ClusterMember] = jsonFormat4(ClusterMember.apply)
    val seedNodesFormat: RootJsonFormat[SeedNodes] = jsonFormat2(SeedNodes.apply)
  }

  private val selfNode = Address("pekko", "System", "10.0.0.1", 7355)
  private val otherNode = Address("pekko", "System", "node-2.example.org", 17355)

  private val seedNodes = List(
    // a node that has not joined yet answers without any seed nodes
    SeedNodes(selfNode, Set.empty),
    SeedNodes(
      selfNode,
      Set(
        ClusterMember(selfNode, Long.MaxValue, "Up", Set("backend", "dc-default")),
        ClusterMember(otherNode, -42L, "Joining", Set.empty))))

  "The contact point JSON protocol" should {
    "write seed nodes as the spray-json protocol does" in {
      seedNodes.foreach { nodes =>
        val json = writeToString(nodes)
        // compared as JSON values, so regardless of the order the fields are written in
        json.parseJson should ===(SprayJsonProtocol.seedNodesFormat.write(nodes))
        SprayJsonProtocol.seedNodesFormat.read(json.parseJson) should ===(nodes)
      }
    }

    "read the seed nodes that the spray-json protocol writes" in {
      seedNodes.foreach { nodes =>
        readFromString[SeedNodes](SprayJsonProtocol.seedNodesFormat.write(nodes).compactPrint) should ===(nodes)
        readFromString[SeedNodes](SprayJsonProtocol.seedNodesFormat.write(nodes).prettyPrint) should ===(nodes)
      }
    }

    "write and read a seed node as the spray-json protocol does" in {
      val seedNode = SeedNode(selfNode)
      writeToString(seedNode).parseJson should ===(SprayJsonProtocol.seedNodeFormat.write(seedNode))
      readFromString[SeedNode](SprayJsonProtocol.seedNodeFormat.write(seedNode).compactPrint) should ===(seedNode)
    }

    "write the fields that spray-json requires even when they are empty" in {
      writeToString(SeedNodes(selfNode, Set.empty)) should ===(
        """{"selfNode":"pekko://System@10.0.0.1:7355","seedNodes":[]}""")
    }
  }
}
