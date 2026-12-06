# Release notes

## 2026

### Trino Gateway 22 (20 Oct 2026) { id="22" }

Artifacts:

* [JAR file gateway-ha-22-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/22/gateway-ha-22-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:22`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/22.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/22.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.22.0`

Changes:

**General**

* Add support for
  [routing all requests of a Trino OAuth2 login](installation.md#configure-oauth2-token-exchange-routing)
  to the coordinator that started it with the `routing.oauth2RoutingEnabled`
  configuration property.
  ([#631](https://github.com/trinodb/trino-gateway/issues/631) and
  [#892](https://github.com/trinodb/trino-gateway/issues/892))
* Add support for attaching [tags to Trino clusters](backend-tags.md).
  ([#947](https://github.com/trinodb/trino-gateway/pull/947))
* Add support for
  [pooling database connections](installation.md#backend-database) with the
  `dataStore.maxPoolSize`, `dataStore.keepaliveTime`, and `dataStore.maxLifetime`
  configuration properties.
  ([#377](https://github.com/trinodb/trino-gateway/issues/377))
* Add support for
  [limiting the length of query text](installation.md#backend-database) stored
  in the query history with the
  `dataStore.queryHistoryMaxQueryTextLength` configuration property.
  ([#1311](https://github.com/trinodb/trino-gateway/issues/1311))
* Add support for `ALTER MATERIALIZED VIEW ... EXECUTE` statements in
  [routing rules based on query properties](routing-rules.md#trinoqueryproperties).
  ([#1340](https://github.com/trinodb/trino-gateway/pull/1340))
* Automatically manage all database schema changes and remove the
  `gateway-ha-persistence-mysql.sql` and `gateway-ha-persistence-postgres.sql`
  database initialization scripts from the JAR file. When [database migrations
  are deactivated](installation.md#backend-database) with `runMigrationsEnabled`
  set to `false`, create the database schema with the migration files instead.
  ([#1304](https://github.com/trinodb/trino-gateway/pull/1304))
* Fix routing to the default routing group instead of the group selected by
  routing rules for prepared statements longer than 2048 characters.
  ([#1289](https://github.com/trinodb/trino-gateway/pull/1289))

**Security**

* Add support for configuring multiple
  [authentication methods](security.md#authentication) as an ordered list with
  fallback in the `authentication.defaultType` configuration property.
  ([#1170](https://github.com/trinodb/trino-gateway/pull/1170))
* Add support for [JWT authentication](security.md#jwt-authentication) with
  bearer tokens in the `Authorization` header, including
  [user mapping](security.md#user-mapping) of the token principal.
  ([#449](https://github.com/trinodb/trino-gateway/issues/449))
* Add support for [granting default privileges](security.md#default-privileges)
  to all authenticated users with the `authorization.enableDefaultPrivilege` and
  `authorization.defaultPrivilege` configuration properties.
  ([#1170](https://github.com/trinodb/trino-gateway/pull/1170))
* Add support for suppressing subordinate referrals when
  [LDAP searches](security.md#authorization) start at the root of a Microsoft
  Active Directory domain with the `ldapAdDomainScopeControl` configuration
  property.
  ([#1173](https://github.com/trinodb/trino-gateway/issues/1173))

**UI**

* Add an [authentication method](security.md#authentication) selector to the
  login page. Show only the first method by setting the
  `authentication.showFirstTypeOnly` configuration property to `true`.
  ([#1170](https://github.com/trinodb/trino-gateway/pull/1170))
* Add support for viewing the tags of Trino clusters in the cluster list, and
  for editing them when adding or updating a cluster.
  ([#947](https://github.com/trinodb/trino-gateway/pull/947))
* Show the name of the cluster in the confirmation dialog for deleting a
  cluster.
  ([#1280](https://github.com/trinodb/trino-gateway/pull/1280))

More details and a list of all merged pull requests are [available in the milestone 22
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A22+is%3Aclosed)
and the [GitHub release section for version
22](https://github.com/trinodb/trino-gateway/releases/tag/22).

### Trino Gateway 21 (25 Aug 2026) { id="21" }

Artifacts:

* [JAR file gateway-ha-21-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/21/gateway-ha-21-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:21`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/21.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/21.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.21.0`

Changes:

**General**

* Fix parsing of SQL request bodies that omit the charset in the `Content-Type`
  header.
  ([#1164](https://github.com/trinodb/trino-gateway/issues/1164))
* Fix Trino spooling client protocol use by routing spooled-result download and
  acknowledgement requests to Trino coordinators.
  ([#1033](https://github.com/trinodb/trino-gateway/issues/1033))
* Prevent routing to stale or unverified backends by refreshing the backend
  health state after API requests modify the backend configuration.
  ([#1029](https://github.com/trinodb/trino-gateway/pull/1029))
* Fix content-based routing for additional SQL statements by extracting their
  table, catalog, and schema references.
  ([#1145](https://github.com/trinodb/trino-gateway/pull/1145))
* [:warning: Breaking change:](#breaking) Stop building, testing, and shipping
  container images for PowerPC (ppc64le) processors.
  ([#1198](https://github.com/trinodb/trino-gateway/pull/1198))
* [:warning: Breaking change:](#breaking) Fail startup when the
  `http-server.http.port` configuration property is set while
  `http-server.http.enabled` is `false`, since the port is no longer read when
  the HTTP listener is disabled. Remove the property from `serverConfig` in
  HTTPS-only deployments.
  ([#1162](https://github.com/trinodb/trino-gateway/pull/1162))

**Security**

* Support direct LDAP bind without a user search.
  ([#1205](https://github.com/trinodb/trino-gateway/pull/1205))
* Add support for client certificate authentication with a JWT bridge that
  forwards the mapped user identity to the backend clusters as a signed token.
  ([#1022](https://github.com/trinodb/trino-gateway/pull/1022))
* Add support for elliptic curve key pairs for JWT signing in addition to RSA
  key pairs.
  ([#1022](https://github.com/trinodb/trino-gateway/pull/1022))
* [:warning: Breaking change:](#breaking) Rename the `selfSignKeyPair`
  configuration properties `privateKeyRsa` and `publicKeyRsa` to `privateKey`
  and `publicKey`.
  ([#1022](https://github.com/trinodb/trino-gateway/pull/1022))

More details and a list of all merged pull requests are [available in the
milestone 21
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A21+is%3Aclosed)
and the [GitHub release section for version
21](https://github.com/trinodb/trino-gateway/releases/tag/21).

### Trino Gateway 20 (25 Jun 2026) { id="20" }

Artifacts:

* [JAR file gateway-ha-20-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/20/gateway-ha-20-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:20`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/20.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/20.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.20.0`

Changes:

**General**

* Fix runtime Jetty compression failures with the Docker image.
  ([#1094](https://github.com/trinodb/trino-gateway/pull/1094))
* Prevent silent routing mistakes for `SHOW BRANCHES`, `CREATE`/`DROP BRANCH`,
  `REFRESH VIEW`, and column `SET`/`DROP DEFAULT` statements.
  ([#1121](https://github.com/trinodb/trino-gateway/pull/1121))

**Security**

* Improve security of the `/webapp/findQueryHistory` endpoint.
  ([#991](https://github.com/trinodb/trino-gateway/issues/991))

More details and a list of all merged pull requests are [available in the
milestone 20
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A20+is%3Aclosed)
and the [GitHub release section for version
20](https://github.com/trinodb/trino-gateway/releases/tag/20).

### Trino Gateway 19 (11 May 2026) { id="19" }

Artifacts:

* [JAR file gateway-ha-19-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/19/gateway-ha-19-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:19`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/19.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/19.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.19.0`

Changes:

**General**

* [:warning: Breaking change:](#breaking) Remove all resource group management
  functionality. Existing resource group database tables are preserved and not
  dropped on upgrade to avoid accidental data loss from Trino Gateway update.
  New Trino Gateway deployments no longer create or manage these tables.
  Resource groups are a Trino feature and must be managed through Trino
  directly.
  ([#656](https://github.com/trinodb/trino-gateway/issues/656))
* [:warning: Breaking change:](#breaking) Rename routing configuration
  `addXForwardedHeaders` to `forwardedHeadersEnabled`.
  ([#1005](https://github.com/trinodb/trino-gateway/pull/1005))
* Fix HTTP header forwarding when `routing.forwardedHeadersEnabled` is set to
  `false` to properly drop both the modern RFC 7239 `Forwarded` and the legacy
  `X-Forwarded-*` HTTP headers.
  ([#1005](https://github.com/trinodb/trino-gateway/pull/1005))
* Fix issue with eager evaluation of fallback routing for queries. 
  ([#922](https://github.com/trinodb/trino-gateway/pull/922))
* Prevent SQL analysis failures due to missing character encoding.
  ([#1032](https://github.com/trinodb/trino-gateway/issues/1032))

**UI**

* Fix rendering of the query distribution chart.
  ([#942](https://github.com/trinodb/trino-gateway/pull/942))
* Improve application name display in header
  ([#1003](https://github.com/trinodb/trino-gateway/pull/1003))

More details and a list of all merged pull requests are [available in the
milestone 19
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A19+is%3Aclosed)
and the [GitHub release section for version
19](https://github.com/trinodb/trino-gateway/releases/tag/19).

### Trino Gateway 18 (4 Mar 2026) { id="18" }

Artifacts:

* [JAR file gateway-ha-18-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/18/gateway-ha-18-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:18`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/18.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/18.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.18.0`

Changes:

**General**

* Support in-memory caching of backend metadata retrieved from the Trino Gateway
  database with the `databaseCache` setting.
  ([#783](https://github.com/trinodb/trino-gateway/pull/783))
* Add `queryHistoryEnabled` configuration property to deactivate query history
  recording in the Trino Gateway database.
  ([#800](https://github.com/trinodb/trino-gateway/pull/800))
* Prevent failure of HTTP HEAD requests to `/v1/statement`.
  ([#937](https://github.com/trinodb/trino-gateway/pull/937))

**UI**

* Add a time zone selection dropdown for controlling the display time zone.
  ([#805](https://github.com/trinodb/trino-gateway/pull/805))

More details and a list of all merged pull requests are [available in the
milestone 18
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A18+is%3Aclosed)
and the [GitHub release section for version
18](https://github.com/trinodb/trino-gateway/releases/tag/18).

### Trino Gateway 17 (31 Jan 2026) { id="17" }

Artifacts:

* [JAR file gateway-ha-17-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/17/gateway-ha-17-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:17`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/17.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/17.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.17.0`

Changes:

**General**

* Use UBI10 micro as the base Docker image.
  ([#779](https://github.com/trinodb/trino-gateway/pull/779))
* Expose Trino cluster state via JMX.
  ([#782](https://github.com/trinodb/trino-gateway/pull/782))
* Check health status for all clusters regardless of activation status.
  ([#809](https://github.com/trinodb/trino-gateway/pull/809))
* [:warning: Breaking change:](#breaking) Require Java 25 to run Trino Gateway
  and use it in the container image.
  ([#802](https://github.com/trinodb/trino-gateway/pull/802))
* Remove defunct email notifier.
  ([#843](https://github.com/trinodb/trino-gateway/pull/843))
* Fix `partialCancel` statement path redirection.
  ([#776](https://github.com/trinodb/trino-gateway/pull/776))
* Fix issues with large HTTP headers by setting `max-request-header-size` and
  `max-response-header-size` parameters for HTTP client connections.
  ([#571](https://github.com/trinodb/trino-gateway/issues/571))

**UI**

* Display a truncated query text in the query history list.
  ([#806](https://github.com/trinodb/trino-gateway/pull/806))
* Use and require Node.js v24.
  ([#813](https://github.com/trinodb/trino-gateway/pull/813))
* Fix incorrect display of zero queries in the query distribution chart.
  ([#788](https://github.com/trinodb/trino-gateway/pull/788))

More details and a list of all merged pull requests are [available in the
milestone 17
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A17+is%3Aclosed)
and the [GitHub release section for version
17](https://github.com/trinodb/trino-gateway/releases/tag/17).

## Older releases

The release notes of older releases are on separate pages for each year.

**[2025](release-notes-2025.md)**

* [Trino Gateway 16](release-notes-2025.md#16){ id="16" .moved }, 17 Sep 2025
* [Trino Gateway 15](release-notes-2025.md#15){ id="15" .moved }, 12 Mar 2025
* [Trino Gateway 14](release-notes-2025.md#14){ id="14" .moved }, 14 Feb 2025

**[2024](release-notes-2024.md)**

* [Trino Gateway 13](release-notes-2024.md#13){ id="13" .moved }, 3 Dec 2024
* [Trino Gateway 12](release-notes-2024.md#12){ id="12" .moved }, 7 Nov 2024
* [Trino Gateway 11](release-notes-2024.md#11){ id="11" .moved }, 12 Sep 2024
* [Trino Gateway 10](release-notes-2024.md#10){ id="10" .moved }, 24 Jul 2024
* [Trino Gateway 9](release-notes-2024.md#9){ id="9" .moved }, 8 May 2024
* [Trino Gateway 8](release-notes-2024.md#8){ id="8" .moved }, 6 May 2024
* [Trino Gateway 7](release-notes-2024.md#7){ id="7" .moved }, 21 Mar 2024
* [Trino Gateway 6](release-notes-2024.md#6){ id="6" .moved }, 16 Feb 2024
* [Trino Gateway 5](release-notes-2024.md#5){ id="5" .moved }, 24 Jan 2024

**[2023](release-notes-2023.md)**

* [Trino Gateway 4](release-notes-2023.md#4){ id="4" .moved }, 30 Nov 2023
* [Trino Gateway 3](release-notes-2023.md#3){ id="3" .moved }, 26 Sep 2023

## Breaking changes <a name="breaking">

Starting with Trino Gateway 10, release note entries include a [:warning:
Breaking change:](#breaking) prefix to highlight any changes as potentially 
breaking changes. The following changes are considered and may require
adjustments:

* Removal or renaming of configuration properties that may prevent startup or 
  require configuration changes.
* Changes to default values for configuration properties that may significantly
  change the behavior of a system.
* Updates to the requirements for external systems or software used with 
  Trino Gateway.
* Non-backwards compatible changes which may require router modules to 
  be updated.
* Otherwise significant changes that requires specific attention from teams 
  managing a Trino Gateway deployment.
