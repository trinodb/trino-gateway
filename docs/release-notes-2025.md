# Release notes 2025

The [release notes](release-notes.md) page lists newer releases and links to
the pages for other years.

## Trino Gateway 16 (17 Sep 2025) { id="16" }

Artifacts:

* [JAR file gateway-ha-16-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/16/gateway-ha-16-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:16`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/16.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/16.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.16.0`

Changes:

**General**

* [:warning: Breaking change:](release-notes.md#breaking) Require Java 24 to run Trino Gateway
  and use it in the container image.
  ([#727](https://github.com/trinodb/trino-gateway/pull/727))
* Update database testing and therefore support to PostgreSQL version 17.
  ([#753](https://github.com/trinodb/trino-gateway/pull/753))
* Allow configuration of a default routing group and error propagation to client
  tools. ([#687](https://github.com/trinodb/trino-gateway/pull/687))
* Add an option to add the `X-Forwarded-Proto` HTTP header when fetching cluster
  stats to enable Trino Gateway use with clusters behind a TLS-terminations load
  balancer.
  ([#729](https://github.com/trinodb/trino-gateway/pull/729))  
* Improve error propagation when using an external routing service.
  ([#687](https://github.com/trinodb/trino-gateway/pull/687))
* Add support for HTTP header modifications by an external routing service.
  ([#646](https://github.com/trinodb/trino-gateway/pull/646))
* Add cluster activation status metric and emit to `/v1/jmx`.
  ([#673](https://github.com/trinodb/trino-gateway/pull/673))
* Improve properties handling for JDBC connection to the database.
  ([#651](https://github.com/trinodb/trino-gateway/pull/651))
* [:warning: Breaking change:](release-notes.md#breaking) Rename the task delay configuration
  for the monitor from `taskDelaySeconds` to `taskDelay` and to support Airlift
  duration string instead of second values only.
  ([#695](https://github.com/trinodb/trino-gateway/pull/695))

**UI**

* Display routing group name in the query history page.
  ([#607](https://github.com/trinodb/trino-gateway/pull/607))
* Rename `RoutedTo` to `Name` field in query history page.
  ([#639](https://github.com/trinodb/trino-gateway/pull/639))
* Use external URL for query routing history display.
  ([#693](https://github.com/trinodb/trino-gateway/pull/693))
* Add separate window for query text in query history page and enable display of
  the full query text. 
  ([#740](https://github.com/trinodb/trino-gateway/pull/740))
* Show counts for healthy and unhealthy clusters in the summary section of the 
  dashboard page.
  ([#758](https://github.com/trinodb/trino-gateway/pull/758))
* A column sorting to the clusters list on the dashboard page and column sorting
  and filtering to the query list on the query history page.
  ([#752](https://github.com/trinodb/trino-gateway/pull/752))
* Fix UI rendering issues on routing rules page.
  ([#660](https://github.com/trinodb/trino-gateway/pull/660))
* Fix bug for non-admin users seeing login errors when accessing the UI when
  page restrictions are configured.
  ([#664](https://github.com/trinodb/trino-gateway/pull/664))

More details and a list of all merged pull requests are [available in the
milestone 16 list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A16+is%3Aclosed).

## Trino Gateway 15 (12 Mar 2025) { id="15" }

Artifacts:

* [JAR file gateway-ha-15-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/15/gateway-ha-15-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:15`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/15.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/15.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.15.0`

Changes:

* Add pop up messages for operations in the user interface.
  ([#617](https://github.com/trinodb/trino-gateway/pull/617))
* Add support for configuring custom OpenMetrics from the Trino clusters for the
  metrics monitor health check.
  ([#621](https://github.com/trinodb/trino-gateway/pull/621))
* [:warning: Breaking change:](release-notes.md#breaking) Change paths and file names in the
  Docker image. Configuration file name is `/opt/trino-gateway/config.yaml` and 
  folder names use `trino-gateway` consistently.  
  ([#623](https://github.com/trinodb/trino-gateway/pull/623)) and 
  ([#628](https://github.com/trinodb/trino-gateway/pull/628))
* Prevent proxy failures resulting from backend URL configuration containing a 
  trailing slash.
  ([#564](https://github.com/trinodb/trino-gateway/issues/564))
* Fix query errors when adhoc routing group has no healthy backends.
  ([#630](https://github.com/trinodb/trino-gateway/pull/630)) and
  ([#641](https://github.com/trinodb/trino-gateway/issues/641))

More details and a list of all merged pull requests are [available in the
milestone 15 list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A15+is%3Aclosed).

## Trino Gateway 14 (14 Feb 2025) { id="14" }

Artifacts:

* [JAR file gateway-ha-14-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/14/gateway-ha-14-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:14`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/14.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/14.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.14.0`

Changes:

* Add display of the cluster health status on the cluster page.
  ([#601](https://github.com/trinodb/trino-gateway/pull/601))
* Add user interface page to show and edit routing rules.
  ([#433](https://github.com/trinodb/trino-gateway/pull/433))
* Add support for [automatic database schema validation and 
  upgrade](installation.md#backend-database) during Trino Gateway startup.
  ([#575](https://github.com/trinodb/trino-gateway/pull/575))
* Enable use of Oracle as backend database for Trino Gateway.
  ([#588](https://github.com/trinodb/trino-gateway/pull/588))
* Add support to configure HTTP client options for the external routing group
  selector. ([#580](https://github.com/trinodb/trino-gateway/pull/580))
* Add a cluster monitor using JMX data from Trino.
  ([#472](https://github.com/trinodb/trino-gateway/pull/472))
* Add a cluster monitor using the Trino OpenMetrics endpoint with customizable
  health definition. ([#584](https://github.com/trinodb/trino-gateway/pull/584))
* Add API health endpoints at `/trino-gateway/livez` and `/trino-gateway/readyz`
  for monitoring liveness and readiness.
  ([#595](https://github.com/trinodb/trino-gateway/pull/595))
* [:warning: Breaking change:](release-notes.md#breaking) Change configuration file name from 
  `gateway-ha-config.yml` to `config.yaml`.
  ([#598](https://github.com/trinodb/trino-gateway/issues/598))
* [:warning: Breaking change:](release-notes.md#breaking) Load fundamental modules by default, 
  and remove  the related configurations `HaGatewayProviderModule`, 
  `ActiveClusterMonitor`, `ClusterStateListenerModule`, and 
  `ClusterStatsMonitorModule` from the configuration file. 
  ([#597](https://github.com/trinodb/trino-gateway/pull/597))
* [:warning: Breaking change:](release-notes.md#breaking) Remove support for composite rules and
  the use of easy-rules syntax.
  ([#540](https://github.com/trinodb/trino-gateway/pull/540))
* Improve performance of Trino cluster stats collection and add a timeout
  configuration. ([#583](https://github.com/trinodb/trino-gateway/pull/583))
* Fix visibility of chart legend text when changing the theme of the user
  interface. ([#585](https://github.com/trinodb/trino-gateway/issues/585))

More details and a list of all merged pull requests are [available in the
milestone 14 list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A14+is%3Aclosed).
