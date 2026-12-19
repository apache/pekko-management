<!--
  Licensed to the Apache Software Foundation (ASF) under one or more
  license agreements; and to You under the Apache License, version 2.0:

    https://www.apache.org/licenses/LICENSE-2.0

  This file is part of the Apache Pekko project, which was derived from Akka.
-->

# Apache Pekko Management

Pekko Management is the core module of the management utilities which provides a central HTTP endpoint for Pekko
management extensions.

## Project Info

@@project-info{ projectId="management" }

## Dependencies

The main Pekko Management dependency is called `pekko-management`. By itself however it does not provide any capabilities,
and you have to combine it with the management extension libraries that you want to make use of (e.g. cluster http management,
or cluster bootstrap). This design choice enables users to include only the minimal set of features they
actually want to use (and load) in their project.

@@dependency[sbt,Gradle,Maven] {
  symbol1=PekkoManagementVersion
  value1="$project.version$"
  group="org.apache.pekko"
  artifact="pekko-management_$scala.binary.version$"
  version=PekkoManagementVersion
}

And in addition to that, include all of the dependencies for the features you'd like to use,
like `pekko-management-bootstrap` etc. Refer to each extensions documentation page to learn about how
to configure and use it.

Pekko Management can be used with Apache Pekko $pekko.version$ or later.
You have to override the following Pekko dependencies by defining them explicitly in your build and
define the Pekko version to the one that you are using. Latest patch version of Pekko is recommended and
a later version than $pekko.version$ can be used.

@@dependency[sbt,Gradle,Maven] {
  symbol1=PekkoVersion
  value1="$pekko.version$"
  group=org.apache.pekko
  artifact=pekko-stream_$scala.binary.version$
  version=PekkoVersion
}

## Basic Usage

Remember that Pekko Management does not start automatically and the routes will only be exposed once you trigger:

Scala
:   @@snip[DemoApp.scala](/integration-test/kubernetes-api/src/main/scala/org/apache/pekko/cluster/bootstrap/DemoApp.scala){ #start-pekko-management }

Java
:   @@snip[DemoApp.java](/integration-test/kubernetes-api-java/src/main/java/org/apache/pekko/cluster/bootstrap/demo/DemoApp.java){ #start-pekko-management }
    
This allows users to prepare anything further before exposing routes for 
the bootstrap joining process and other purposes.

Remember to call `stop` method preferably in @extref:[Coordinated Shutdown](pekko:coordinated-shutdown.html).

## Basic Configuration

You can configure hostname and port to use for the HTTP Cluster management by overriding the following:

@@snip[application.conf](/management/src/test/scala/org/apache/pekko/management/PekkoManagementHttpEndpointSpec.scala){ #management-host-port }

Note that the default value for hostname is `InetAddress.getLocalHost.getHostAddress`, which may or may not evaluate to
`127.0.0.1`.

When running Pekko nodes behind NATs or inside docker containers in bridge mode,
it is necessary to set different hostname and port number to bind for the HTTP Server for HTTP Cluster Management:

application.conf
:   ```hocon
  # Get hostname from environmental variable HOST
  pekko.management.http.hostname = ${HOST}
  # Use port 7626 by default, but use environment variable PORT_7626 if it is defined
  pekko.management.http.port = 7626
  pekko.management.http.port = ${?PORT_7626}
  # Bind to 0.0.0.0:7626 'internally': 
  pekko.management.http.bind-hostname = 0.0.0.0
  pekko.management.http.bind-port = 7626
    ```

It is also possible to modify the base path of the API, by setting the appropriate value in application.conf:

application.conf
:   ```hocon
    pekko.management.http.base-path = "myClusterName"
    ```

In this example, with this configuration, then the Pekko Management routes will will be exposed at under the `/myClusterName/...`,
base path. For example, when using Pekko Cluster Management routes the members information would then be available under
`/myClusterName/shards/{name}` etc.

## Read only routes

By default extensions to Pekko Management should only provide read only routes. This can be changed
via setting `pekko.management.http.route-providers-read-only` to `false`. Each extension can access
the value of this property via `ManagementRouteProviderSettings.readOnly` to decide which routes to expose.

For example the `cluster-http` extension only provides read only access to Cluster membership but if `route-provider-read-only` is set
to `false` additional endpoints for managing the cluster are exposed e.g. downing members.

## Configuring Security

@@@ note

HTTPS is not enabled by default, as additional configuration from the developer is required. This module does not provide security by default.
It is the developer's choice to add security to this API, and when. If enabled, it is generally advisable not to expose management endpoints
publicly.

@@@

The non-secured usage of the module is as follows:

Scala
:   @@snip[DemoApp.scala](/integration-test/kubernetes-api/src/main/scala/org/apache/pekko/cluster/bootstrap/DemoApp.scala){ #start-pekko-management }

Java
:   @@snip[DemoApp.java](/integration-test/kubernetes-api-java/src/main/java/org/apache/pekko/cluster/bootstrap/demo/DemoApp.java){ #start-pekko-management }

### Enabling TLS/SSL (HTTPS) for Cluster HTTP Management

To enable SSL you need to provide an `SSLContext`. You can find more information about it in
@extref:[Server HTTPS Support](pekko-http:server-side/server-https-support.html).

Scala
:   @@snip[PekkoManagementHttpEndpointSpec.scala](/management/src/test/scala/org/apache/pekko/management/PekkoManagementHttpEndpointSpec.scala){ #start-pekko-management-with-https-context }

Java
:   @@snip[CodeExamples.java](/management/src/test/java/org/apache/pekko/management/CodeExamples.java){ #start-pekko-management-with-https-context }

You can also refer to [PekkoManagementHttpEndpointSpec](https://github.com/apache/pekko-management/blob/main/management/src/test/scala/org/apache/pekko/management/PekkoManagementHttpEndpointSpec.scala) where a full example configuring the HTTPS context is shown.

### Enabling Basic Authentication

To enable Basic Authentication you need to provide an authenticator object before starting the management extension.
You can find more information in @extref:[Authenticate Basic Async directive](pekko-http:routing-dsl/directives/security-directives/authenticateBasicAsync.html)

A warning is logged when the management HTTP endpoint is started without an authenticator. If the endpoint is intentionally
unauthenticated, for example because it is only reachable from trusted pods within the cluster, you can acknowledge that and
suppress the warning with:

```
pekko.management.http.warn-on-missing-authenticator = off
```

Scala
:  @@snip[CompileOnly.scala](/management/src/test/scala/org/apache/pekko/management/CompileOnly.scala){ #basic-auth }

Java
:  @@snip[CodeExamples.java](/management/src/test/java/org/apache/pekko/management/CodeExamples.java){ #basic-auth }


You can combine the two security options in order to enable HTTPS as well as basic authentication.
In order to do this, invoke `start(transformSettings)` where `transformSettings` is a function
to amend the `ManagementRouteProviderSettings`. Use `.withAuth` and `.withHttpsConnectionContext`
if the `ManagementRouteProviderSettings` to enable authentication and HTTPS respectively.

#### Basic Authentication and Cluster Bootstrap

When the management endpoints require Basic Authentication, @ref[Pekko Cluster Bootstrap](bootstrap/index.md) has to
authenticate as well, because every node probes the `/bootstrap/seed-nodes` endpoint of the other nodes. Configure
the credentials that the bootstrap client sends, on every node, and make sure the authenticator accepts them:

```
pekko.management.cluster.bootstrap.contact-point.http-client.basic-auth {
  username = "bootstrap"
  password = ${?MANAGEMENT_PASSWORD}
}
```

The `Authorization` header is only sent when `username` is not empty. Supply the password through an environment
variable or a mounted secret rather than hardcoding it in a config file.

Basic credentials are only base64 encoded, so Cluster Bootstrap only sends them over HTTPS. If credentials are
configured and Pekko Management is not served over HTTPS, Cluster Bootstrap logs an error and does not start.
If the connections between the nodes are protected in some other way, for example by a service mesh that applies
mTLS, you can allow the credentials to be sent over plain HTTP:

```
pekko.management.cluster.bootstrap.contact-point.http-client.basic-auth.allow-insecure-http = on
```

While credentials are configured, a contact point is only probed for as long as service discovery keeps returning it.
Probing of a contact point that is no longer discovered stops right away, instead of continuing until the
`probing-failure-timeout` has passed, so that the credentials are not sent to an address that has left the deployment.

## Stopping Pekko Management

In a dynamic environment you might stop instances of Pekko Management, for example if you want to free up resources
taken by the HTTP server serving the Management routes.

You can do so by calling `stop()` on @scaladoc[PekkoManagement](org.apache.pekko.management.scaladsl.PekkoManagement).
This method return a `Future[Done]` to inform when the server has been stopped.

Scala
:  @@snip[CompileOnly.java](/management/src/test/scala/org/apache/pekko/management/CompileOnly.scala) { #stopping }

Java
:  @@snip[CodeExamples.java](/management/src/test/scala/org/apache/pekko/management/CompileOnly.scala) { #stopping }

## Developing Extensions

This project provides a set of management extensions. To write third-party extensions to Pekko Management, here
are few pointers about how it all works together.

The `pekko-management` module provides the central HTTP endpoint to which extensions can register themselves.

An extension can contribute to the exposed HTTP routes by defining named route providers in the
`pekko.management.http.routes` configuration section in its own `reference.conf`. The core `PekkoManagement`
extension collects all the routes and serves them together under the Management HTTP server. This enables
easy extension of management capabilities (such as health-checks or cluster information etc)
without the boilerplate and overhead to start separate HTTP servers for each extension.

For example, the "Cluster HTTP Management" module exposes HTTP routes that can be used to monitor,
and even trigger joining/leaving/downing decisions via HTTP calls to these routes. The routes and
logic for these are implemented inside the `pekko-management-cluster-http`.

Implement the route provider interface for the DSL you use:
`org.apache.pekko.management.scaladsl.ManagementRouteProvider` for Scala or
`org.apache.pekko.management.javadsl.ManagementRouteProvider` for Java.

Libraries may register routes into the management routes by defining entries to this setting
the library `reference.conf`:

```
pekko.management.http.routes {
  name = "FQCN"
}
```

Where the `name` of the entry should be unique to allow different route providers to be registered
by different libraries and applications.

Use the fully qualified name of your provider class or of the `ExtensionIdProvider` that creates the provider.

Route providers included by a library (from reference.conf) can be excluded by an application
by using `""` or `null` as the FQCN of the named entry, for example:

```
pekko.management.http.routes {
  cluster-management = ""
}
```

As a best practice, Management extensions that do something proactively should not be
started automatically, but rather manually by the user. One example of that is Cluster Bootstrap.
It contributes routes to Pekko Management, but the bootstrapping process does not start unless
`ClusterBootstrap().start()` is invoked. Thus, the user can decide when exactly
the application is ready to start joining an existing cluster. When cluster bootstrap is autostarted through configuration
there is no control over this and the extension is started with the actor system.
