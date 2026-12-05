<!--
  Licensed to the Apache Software Foundation (ASF) under one or more
  license agreements; and to You under the Apache License, version 2.0:

    https://www.apache.org/licenses/LICENSE-2.0

  This file is part of the Apache Pekko project, which was derived from Akka.
-->

# Rolling Updates

Rolling updates allow you to update an application by gradually replacing old nodes with new ones. This ensures that the application remains available throughout the update process, with minimal disruption to clients.

#### Graceful shutdown

Pekko Cluster can handle hard failures using a downing provider such as Lightbend's @extref:[Split Brain Resolver](pekko:split-brain-resolver.html).
However, this should not be relied upon for regular rolling redeploys. Features such as `ClusterSingleton`s and `ClusterSharding`
can safely restart actors on new nodes far quicker when it is certain that a node has shutdown rather than crashed.

Graceful leaving will happen with the default settings as it is part of @extref:[Coordinated Shutdown](pekko:actors.html#coordinated-shutdown).
Just ensure that a node is sent a `SIGTERM` and not a `SIGKILL`. Environments such as Kubernetes will do this, it is important to ensure
that if JVM is wrapped with a script that it forwards the signal.

Upon receiving a `SIGTERM` Coordinated Shutdown will:

* Perform a `Cluster(system).leave` on itself
* The status of the member will be changed to Exiting while allowing any shards to be shutdown gracefully and
  `ClusterSingleton`s to be migrated if this was the oldest node. Finally, the node is removed from the Pekko Cluster membership.


#### Number of nodes to redeploy at once

Pekko bootstrap requires a `stable-period` where service discovery returns a stable set of contact points. When doing rolling
updates it is best to wait for a node (or group of nodes) to finish joining the cluster before adding and removing other nodes.

#### Cluster Singletons

`ClusterSingleton`s run on the oldest node in the cluster. To avoid singletons moving during every node deployment it is advised
to start a rolling redeploy starting at the newest node. Then `ClusterSingleton`s only move once. Cluster Sharding uses a singleton internally so this is important even if not using singletons directly.


## Kubernetes Rolling Updates

Kubernetes may not remove the youngest pod first when scaling down a ReplicaSet. For example, pods created around the same time can be grouped into the same age bucket.

The Pod Deletion Cost extension assigns higher costs to older Pekko members. Kubernetes uses the `controller.kubernetes.io/pod-deletion-cost` pod annotation as a [best-effort preference](https://kubernetes.io/docs/concepts/workloads/controllers/replicaset/#pod-deletion-cost) to remove lower-cost pods in the same ReplicaSet first. This can reduce unnecessary singleton moves, but it does not guarantee pod deletion order.

A [Deployment rolling update](https://kubernetes.io/docs/concepts/workloads/controllers/deployment/#rolling-update-deployment) scales down old ReplicaSets and scales up a new one. As Kubernetes scales down an old ReplicaSet, higher deletion costs can favor keeping older Pekko members until later in that ReplicaSet's scale-down. This preference cannot keep a pod in a ReplicaSet that is scaled to zero.

### Project Info

@@project-info{ projectId="rolling-update-kubernetes" }


### Dependency

Add `pekko-rolling-update-kubernetes` to your dependency management tool:

@@dependency[sbt,Gradle,Maven] {
symbol=PekkoManagementVersion
value=$project.version$
group=org.apache.pekko
artifact=pekko-rolling-update-kubernetes_$scala.binary.version$
version=PekkoManagementVersion
}


### Using

Pekko Pod Deletion Cost extension must be started, this can either be done through config or programmatically.

**Through config**

Listing the `PodDeletionCost` extension among the autoloaded `pekko.extensions` in `application.conf` will also cause it to autostart:

```
pekko.extensions = ["org.apache.pekko.rollingupdate.kubernetes.PodDeletionCost"]
```

If management or bootstrap configuration is incorrect, the autostart will log an error and terminate the actor system.

**Programmatically**

Scala
:  @@snip [PodDeletionCostCompileOnly.scala](/rolling-update-kubernetes/src/test/scala/doc/pekko/rollingupdate/kubernetes/PodDeletionCostCompileOnly.scala) { #start }

Java
:  @@snip [PodDeletionCostCompileOnly.java](/rolling-update-kubernetes/src/test/java/jdoc/pekko/rollingupdate/kubernetes/PodDeletionCostCompileOnly.java) { #start }


#### Configuration

The following configuration is required, more details for each and additional configurations can be found in [reference.conf](https://github.com/apache/pekko-management/blob/main/rolling-update-kubernetes/src/main/resources/reference.conf):

* `pekko.rollingupdate.kubernetes.pod-name`: this can be provided by setting `KUBERNETES_POD_NAME` environment variable to `metadata.name` on the Kubernetes container spec.

```yaml
        env:
        - name: KUBERNETES_POD_NAME
          valueFrom:
            fieldRef:
              fieldPath: metadata.name
```

Additionally, the pod annotator needs to know which namespace the pod belongs to. By default, this will be detected by reading the namespace
from the service account secret, in `/var/run/secrets/kubernetes.io/serviceaccount/namespace`, but can be overridden by
setting `pekko.rollingupdate.kubernetes.namespace` or by providing `KUBERNETES_NAMESPACE` environment variable.

```yaml
        env:
        - name: KUBERNETES_NAMESPACE
          valueFrom:
            fieldRef:
              fieldPath: metadata.namespace
```

##### Role based access control

@@@ warning

This extension uses the Kubernetes API to set the `pod-deletion-cost` annotation on its own pod. To be able to do that, it requires special permission to be able to `patch` the pod configuration. Each pod only needs access to the namespace they are in. If this is a security concern in your environment you may instead use @ref:[Alternative with Custom Resource Definition](#alternative-with-custom-resource-definition).

@@@

An example RBAC that can be used:
```yaml
kind: Role
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: pod-patcher
rules:
  - apiGroups: [""] # "" indicates the core API group
    resources: ["pods"]
    verbs: ["patch"] # requires "patch" to annotate the pod
---
kind: RoleBinding
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: annotate-pods
subjects:
  - kind: User
    name: system:serviceaccount:<YOUR NAMESPACE>:default
roleRef:
  kind: Role
  name: pod-patcher
  apiGroup: rbac.authorization.k8s.io
```

This defines a `Role` that is allowed to `patch` pod objects and a `RoleBinding`
that gives the default service user this role in `<YOUR NAMESPACE>`.

@@@ note

This RBAC example covers only the permissions needed for this `PodDeletionCost` extension specifically. However, usually you'll also be using @ref:[Kubernetes API](bootstrap/kubernetes-api.md) for discovery and bootstrap of your cluster, so you'll need to combine this with any other role required already configured, either by keeping them separately or merging them into a single role.

@@@

#### Alternative with Custom Resource Definition

If it's a security concern in your environment to allow "patch" in RBAC as described above, you can instead use an
intermediate Custom Resource Definition (CRD). Instead of updating the `controller.kubernetes.io/pod-deletion-cost`
annotation directly it will update a `PodCost` custom resource and then you would have an operator that reconciles
that and updates the pod-deletion-cost annotation of the pod resource.

@@@ note

You would have to write the Kubernetes operator that watches the `PodCost` resource and updates the
`controller.kubernetes.io/pod-deletion-cost` annotation of the corresponding pod resource. This operator
is not provided by Pekko.

@@@

Enable updates of custom resource with configuration:

```
pekko.rollingupdate.kubernetes.custom-resource.enabled = true
```

The `PodCost` CRD:

@@snip [pod-cost.yml](/rolling-update-kubernetes/pod-cost.yml) {}

The RBAC for the application to update the `PodCost` CR, instead of "patch" of the "pods" resources:

```
kind: Role
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: podcost-access
rules:
  - apiGroups: ["pekko.apache.org"]
    resources: ["podcosts"]
    verbs: ["get", "create", "update", "delete", "list"]
---
kind: RoleBinding
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: podcost-access
subjects:
  - kind: User
    name: system:serviceaccount:<YOUR NAMESPACE>:default
roleRef:
  kind: Role
  name: podcost-access
  apiGroup: rbac.authorization.k8s.io
```

## app-version from Deployment

When using Cluster Sharding, it is [recommended](https://pekko.apache.org/docs/pekko/current/additional/rolling-updates.html#cluster-sharding) to define an increasing `pekko.cluster.app-version` configuration property for each roll out.

This works well unless you use `kubectl rollout undo` which deploys the previous ReplicaSet configuration which contains the previous value for that config.

To fix this, you can use `AppVersionRevision` to read the current annotation `deployment.kubernetes.io/revision` (part of the ReplicaSet) from the Kubernetes Deployment via the Kubernetes API which always increases, also during a rollback.

### Using

The AppVersionRevision extension must be started, this can either be done through config or programmatically.

**Through config**

Listing the `AppVersionRevision` extension among the autoloaded `pekko.extensions` in `application.conf` will also cause it to autostart:

```
pekko.extensions = ["org.apache.pekko.rollingupdate.kubernetes.AppVersionRevision"]
```

If the extension configuration is incorrect, the autostart will log an error and terminate the actor system.

**Programmatically**

Scala
:  @@snip [AppVersionRevisionCompileOnly.scala](/rolling-update-kubernetes/src/test/scala/doc/pekko/rollingupdate/kubernetes/AppVersionRevisionCompileOnly.scala) { #start }

Java
:  @@snip [AppVersionRevisionCompileOnly.java](/rolling-update-kubernetes/src/test/java/jdoc/pekko/rollingupdate/kubernetes/AppVersionRevisionCompileOnly.java) { #start }

#### Configuration

The following configuration is required, more details for each and additional configurations can be found in [reference.conf](https://github.com/apache/pekko-management/blob/main/rolling-update-kubernetes/src/main/resources/reference.conf):

* `pekko.rollingupdate.kubernetes.pod-name`: this can be provided by setting `KUBERNETES_POD_NAME` environment variable to `metadata.name` on the Kubernetes container spec.

```yaml
        env:
        - name: KUBERNETES_POD_NAME
          valueFrom:
            fieldRef:
              fieldPath: metadata.name
```

Additionally, the pod annotator needs to know which namespace the pod belongs to. By default, this will be detected by reading the namespace
from the service account secret, in `/var/run/secrets/kubernetes.io/serviceaccount/namespace`, but can be overridden by
setting `pekko.rollingupdate.kubernetes.namespace` or by providing `KUBERNETES_NAMESPACE` environment variable.

```yaml
        env:
        - name: KUBERNETES_NAMESPACE
          valueFrom:
            fieldRef:
              fieldPath: metadata.namespace
```

#### Role based access control

`AppVersionRevision` reads its own Pod and then its owning ReplicaSet by name. It only needs `get` on those resources.
If you also use @ref:[Kubernetes API discovery](discovery/kubernetes.md#role-based-access-control), also grant permission to list pods.

```yaml
kind: Role
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: pod-reader
rules:
- apiGroups: [""]
  resources: ["pods"]
  verbs: ["get"]
- apiGroups: ["apps"]
  resources: ["replicasets"]
  verbs: ["get"]
---
kind: RoleBinding
apiVersion: rbac.authorization.k8s.io/v1
metadata:
  name: pod-reader
subjects:
- kind: ServiceAccount
  name: default
roleRef:
  kind: Role
  name: pod-reader
  apiGroup: rbac.authorization.k8s.io
```
