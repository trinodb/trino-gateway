# Release notes

## 2026

### Trino Gateway 23 (14 Dec 2026) { id="23" }

Artifacts:

* [JAR file gateway-ha-23-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/23/gateway-ha-23-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:23`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/23.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/23.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.23.0`

Changes:

**General**

* Add support for
  [rejecting requests instead of routing them to the default routing group](routing-rules.md)
  with the `routing.unmatchedRequestFallbackEnabled` and
  `routing.unavailableGroupFallbackEnabled` configuration properties.
  ([#1319](https://github.com/trinodb/trino-gateway/issues/1319))
* Add support for
  [rejecting query submissions](routing-rules.md#reject-query-submissions) in
  routing rules with the `rejectReason` result key.
  ([#761](https://github.com/trinodb/trino-gateway/issues/761))
* Add support for
  [preserving query history records](installation.md#query-history-write-buffer)
  while the database is unavailable, and writing them to the database when it
  is available again, with the `writeBuffer.enabled` configuration property.
  ([#794](https://github.com/trinodb/trino-gateway/pull/794))
* Add support for
  [routing requests for query IDs that are not in the query history](routing-logic.md#routing-based-on-query-identifier-default)
  to the Trino cluster that runs the query, with the default `INFO_API` health
  check and Trino 477 or later. Otherwise, these requests still go to the
  default routing group.
  ([#1460](https://github.com/trinodb/trino-gateway/issues/1460))
* Add support for identifying the user of clients that use Trino OAuth2
  refresh tokens, for [routing rules](routing-rules.md#trinorequestuser) and
  the query history, with the
  `requestAnalyzerConfig.oauthRefreshTokensSecretKey` configuration property.
  ([#1402](https://github.com/trinodb/trino-gateway/issues/1402))
* Add support for choosing the claim of the
  [user info response](routing-rules.md#trinorequestuser) that identifies the
  user for routing rules and the query history, instead of always using `sub`,
  with the `requestAnalyzerConfig.oauthTokenInfoUserField` configuration
  property.
  ([#1342](https://github.com/trinodb/trino-gateway/pull/1342))
* Add support for using the parameter values of `EXECUTE` and
  `EXECUTE IMMEDIATE` statements in
  [routing rules](routing-rules.md#trinoqueryproperties) with `getBoundBody()`,
  and in the external routing service.
  ([#1334](https://github.com/trinodb/trino-gateway/issues/1334))
* Add support for checking the
  [health of more than 20 Trino clusters](installation.md#health-checks-on-trino-clusters)
  at the same time with the `monitor.threadPoolSize` configuration property.
  ([#1405](https://github.com/trinodb/trino-gateway/pull/1405))
* Add support for
  [storing routing rules in the Trino Gateway database](routing-rules.md#store-routing-rules-in-the-database),
  shared by all Trino Gateway instances, by setting the `routingRules.rulesType`
  configuration property to `DATABASE`.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* Add support for creating and deleting routing rules with the
  [Trino Gateway API](routing-rules.md#store-routing-rules-in-the-database).
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* Add support for skipping
  [routing rules that are not valid](routing-rules.md#enabling-the-routing-rules-engine),
  instead of failing all requests, by setting the
  `routingRules.failOnInvalidRule` configuration property to `false`.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* Add [metrics for routing rules](routing-rules.md#monitor-routing-rules), such
  as the number of failed reloads and of rules that fail during routing.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* [:warning: Breaking change:](#breaking) Add the `unqualifiedNames` and
  `boundBody` fields to the query properties that Trino Gateway sends to an
  [external routing service](routing-rules.md#use-an-external-service-for-routing-rules).
  Update services that reject unknown fields.
  ([#1333](https://github.com/trinodb/trino-gateway/issues/1333))
  ([#1334](https://github.com/trinodb/trino-gateway/issues/1334))
* [:warning: Breaking change:](#breaking) Check the
  [health of Trino clusters](installation.md#health-checks-on-trino-clusters)
  only for active Trino clusters by default, and report deactivated Trino
  clusters with the `UNKNOWN` status. Set the `monitor.checkInactiveBackends`
  configuration property to `true` to also check deactivated Trino clusters.
  ([#1404](https://github.com/trinodb/trino-gateway/pull/1404))
* [:warning: Breaking change:](#breaking) Report Trino clusters with the
  `UNKNOWN` status in the
  [`UI_API` cluster monitor](installation.md#ui_api) when their web UI does not
  use form authentication, such as `web-ui.authentication.type=fixed`. Such
  clusters receive no queries. Use the `INFO_API` or `JDBC` cluster monitor for
  them.
  ([#1223](https://github.com/trinodb/trino-gateway/pull/1223))
* Return HTTP 503 instead of HTTP 502 when a request fails because its Trino
  cluster is deactivated, such as a cluster scaled down to zero.
  ([#1156](https://github.com/trinodb/trino-gateway/pull/1156))
* Deprecate `FileBasedRoutingGroupSelector` for custom modules. Use
  `RulesEngineRoutingGroupSelector` with `FileRoutingRulesStore` instead.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* Reduce network traffic between Trino Gateway and Trino clusters by
  requesting [compressed responses](installation.md#configure-http-compression)
  from the Trino clusters. This can be deactivated by setting the
  `proxy.http-client.gzip-compression.enabled` configuration property to
  `false`.
  ([#765](https://github.com/trinodb/trino-gateway/pull/765))
* Improve performance of the query history page when filtering by user.
  ([#1421](https://github.com/trinodb/trino-gateway/pull/1421))
* Prevent routing to Trino clusters whose
  [health check](installation.md#health-checks-on-trino-clusters) does not
  complete within the monitor `taskDelay`, and prevent a slow health check from
  delaying the status updates of other Trino clusters.
  ([#1405](https://github.com/trinodb/trino-gateway/pull/1405))
* Prevent requests from hanging when the
  [user info endpoint](routing-rules.md#trinorequestuser) in
  `requestAnalyzerConfig.oauthTokenInfoUrl` does not respond. Set the timeout
  with the `requestAnalyzerConfig.oauthRequestTimeout` configuration property,
  `5s` by default.
  ([#1330](https://github.com/trinodb/trino-gateway/pull/1330))
* Prevent request failures when the routing rules fail to reload, such as when
  the rules file cannot be parsed. Trino Gateway keeps using the previously
  loaded rules instead.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* Fix corruption of binary responses from Trino clusters, such as the segments
  of the spooling protocol.
  ([#1279](https://github.com/trinodb/trino-gateway/pull/1279))
* Fix failures to fetch results with the spooling protocol in the
  `COORDINATOR_PROXY` or `COORDINATOR_STORAGE_REDIRECT` retrieval mode when
  multiple Trino clusters use the spooling protocol, by
  [routing spooled segment requests](spooled-segment-routing.md) to the Trino
  cluster that produced the segment.
  ([#924](https://github.com/trinodb/trino-gateway/issues/924))
* Fix failures of large spooled segment downloads, such as segments larger than
  16MB with the default configuration, and query failures with
  `ABANDONED_QUERY` during long downloads of spooled segments.
  ([#1298](https://github.com/trinodb/trino-gateway/pull/1298))
* Fix query submission failures when the query history cannot be written to
  the database.
  ([#1418](https://github.com/trinodb/trino-gateway/pull/1418))
* Fix internal error when the default routing group has no healthy Trino
  cluster. The request fails with HTTP 503 instead.
  ([#1320](https://github.com/trinodb/trino-gateway/pull/1320))
* Fix routing of requests for an existing query to an unrelated Trino cluster
  when the Trino cluster of the query cannot be determined, such as when the
  default routing group has no active Trino cluster. The request fails with
  HTTP 404 instead.
  ([#1226](https://github.com/trinodb/trino-gateway/pull/1226))
* Fix internal error for `system.runtime.kill_query` calls when
  `requestAnalyzerConfig.analyzeRequest` is `false`.
  ([#1442](https://github.com/trinodb/trino-gateway/pull/1442))
* Fix truncated responses when a response from a Trino cluster is larger than
  the `proxyResponseConfiguration.responseSize` configuration property. The
  request fails with HTTP 502 instead.
  ([#1279](https://github.com/trinodb/trino-gateway/pull/1279))
* Fix the `METRICS` cluster monitor for Trino 477 and later, which renamed the
  metric for the number of active nodes.
  ([#1155](https://github.com/trinodb/trino-gateway/issues/1155))
* Fix the `UI_API` cluster monitor for Trino 483 and later, which changed the
  login of the Trino web UI.
  ([#1219](https://github.com/trinodb/trino-gateway/issues/1219))
* Fix routing of `ALTER TABLE`, `ALTER VIEW`, and `ALTER MATERIALIZED VIEW`
  statements that rename to a fully qualified name, or rename a materialized
  view without a catalog.
  ([#1389](https://github.com/trinodb/trino-gateway/pull/1389))
* Fix failures of query parsing for routing rules when a query uses names that
  cannot be qualified from the request headers. These names are available in
  [routing rules](routing-rules.md#trinoqueryproperties) with
  `getUnqualifiedNames()`, and in the external routing service.
  ([#1333](https://github.com/trinodb/trino-gateway/issues/1333))
* Fix incorrect tables in [routing rules](routing-rules.md#trinoqueryproperties)
  for queries that use single-part table function names, such as
  `exclude_columns`, which were qualified with the default catalog and schema,
  such as `hive.default.exclude_columns`. These names are no longer reported.
  ([#1333](https://github.com/trinodb/trino-gateway/issues/1333))
* Fix duplicated headers sent to Trino clusters when the external routing
  service returns a header with a different casing than the client request.
  ([#1419](https://github.com/trinodb/trino-gateway/pull/1419))

**Security**

* [:warning: Breaking change:](#breaking) Add a
  [session timeout for form authentication](security.md#formbasic-authentication),
  which ends sessions 30 minutes after login by default. Set the
  `sessionTimeout` configuration property to change the duration. Users must
  log in again after the upgrade.
  ([#717](https://github.com/trinodb/trino-gateway/issues/717))
  ([GHSA-6q26-x7jg-7f5v](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-6q26-x7jg-7f5v))
* Add support for EC keys in [JWT authentication](security.md#jwt-authentication)
  and in OIDC ID token verification.
  ([#1425](https://github.com/trinodb/trino-gateway/issues/1425))
* Add support for accepting the user names and passwords of
  [form authentication](security.md#formbasic-authentication) only through the
  login form of the web UI, and not with HTTP Basic authentication, by setting
  the `authentication.form.basicAuthEnabled` configuration property to `false`.
  ([#1483](https://github.com/trinodb/trino-gateway/issues/1483))
* [:warning: Breaking change:](#breaking) Reject requests with a body larger
  than 4MB, such as very long generated SQL statements, with HTTP status 413.
  Set the [maximum request size](installation.md#configure-the-maximum-request-size)
  with the `proxyRequestConfiguration.requestSize` configuration property to
  allow larger requests.
  ([#1441](https://github.com/trinodb/trino-gateway/pull/1441))
  ([GHSA-rh72-hm43-2hjw](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-rh72-hm43-2hjw))
* [:warning: Breaking change:](#breaking) Require a user with the `ADMIN` or
  `API` role for the [metrics and JMX endpoints](operation.md#monitoring) when
  authentication is configured. Add credentials to your monitoring clients. The
  ServiceMonitor of the Helm chart sends no credentials. Leave
  `serviceMonitor.enabled` set to `false`, and add a ServiceMonitor with
  credentials, for example with the `extraManifests` value. The same roles are
  required for resources outside the `io.trino.gateway` package and its
  subpackages, such as resources of custom modules, unless their class or
  method has a `@RolesAllowed` annotation. `@PermitAll` does not exempt them.
  ([#1450](https://github.com/trinodb/trino-gateway/pull/1450))
  ([GHSA-h9wx-w47w-c6fv](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-h9wx-w47w-c6fv))
* [:warning: Breaking change:](#breaking) Reject
  [routing rules](routing-rules.md#configure-routing-rules-with-a-file) that use
  reflection, class loading, `import` statements, or classes other than the
  documented ones. Query submissions fail while such a rule prevents the
  initial load of the rules, and a failed reload keeps the previously loaded
  rules. With the `routingRules.failOnInvalidRule` configuration property set
  to `false`, such rules are skipped instead, including rules that reject
  queries. Rewrite affected rules to use only the documented classes before
  upgrading.
  ([#1374](https://github.com/trinodb/trino-gateway/pull/1374))
* [:warning: Breaking change:](#breaking) Reject web UI logins with
  [OAuth authentication](security.md#oauthopenidconnect) when the ID token
  comes from a different issuer than the one set in the `issuer` configuration
  property, or is not issued for Trino Gateway. Without the `audiences`
  configuration property, the audience of the ID token must contain the
  `clientId`. Check that `issuer` matches the issuer of the identity provider
  exactly.
  ([#1449](https://github.com/trinodb/trino-gateway/pull/1449))
* [:warning: Breaking change:](#breaking) Mark a Trino cluster as unhealthy or
  unknown when it answers a
  [health check](installation.md#health-checks-on-trino-clusters) with a
  redirect, such as from HTTP to HTTPS, instead of checking the redirect target.
  Set `proxyTo` to a URL that serves Trino without a redirect.
  ([#1455](https://github.com/trinodb/trino-gateway/pull/1455))
* Update the Java runtime in the Docker image to Amazon Corretto 25.0.5.1.2.
  ([#1438](https://github.com/trinodb/trino-gateway/issues/1438))
  ([CVE-2026-114938](https://www.cve.org/CVERecord?id=CVE-2026-114938))
* Return HTTP 403 instead of HTTP 200 for failed logins to the web UI, and log
  them.
  ([#1453](https://github.com/trinodb/trino-gateway/pull/1453))
* Return HTTP 403 instead of HTTP 200 when a user lacks the role for a request
  to the web UI or the Trino Gateway API.
  ([#1484](https://github.com/trinodb/trino-gateway/issues/1484))
* Correct the [role authorization](security.md#authorization) examples, which
  also matched roles that only contain the name, such as `ADMINISTRATORS` for
  `ADMIN`. Check role configurations copied from the old examples.
  ([#1458](https://github.com/trinodb/trino-gateway/pull/1458))
* Reduce load on Trino clusters from requests for unknown queries.
  ([#1442](https://github.com/trinodb/trino-gateway/pull/1442))
* Prevent excessive memory usage from queries that are nested more than 1,000
  levels deep. Trino Gateway skips the
  [query analysis](routing-rules.md#configuration) of these queries.
  ([#1441](https://github.com/trinodb/trino-gateway/pull/1441))
  ([GHSA-rh72-hm43-2hjw](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-rh72-hm43-2hjw))
* Prevent other websites from using the web UI login session of a user to send
  requests to Trino Gateway.
  ([#1377](https://github.com/trinodb/trino-gateway/pull/1377))
  ([GHSA-8g9x-j7h6-q74h](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-8g9x-j7h6-q74h))
* Prevent the web UI login session cookie from overriding the credentials in
  the `Authorization` header of requests to the web UI and the Trino Gateway
  API.
  ([#1451](https://github.com/trinodb/trino-gateway/pull/1451))
  ([GHSA-8g9x-j7h6-q74h](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-8g9x-j7h6-q74h))
* Prevent sending headers listed in `excludeHeaders` to the
  [external routing service](routing-rules.md#use-an-external-service-for-routing-rules)
  when the client uses a different casing for the header name, such as
  `authorization`.
  ([#1419](https://github.com/trinodb/trino-gateway/pull/1419))
* Prevent logging the values of headers that the external routing service
  changes.
  ([#1419](https://github.com/trinodb/trino-gateway/pull/1419))
* Fix the web UI login session staying in the browser after a user logs out
  with [OAuth authentication](security.md#oauthopenidconnect).
  ([#1443](https://github.com/trinodb/trino-gateway/pull/1443))
  ([GHSA-6q26-x7jg-7f5v](https://github.com/trinodb/trino-gateway/security/advisories/GHSA-6q26-x7jg-7f5v))
* Fix request failures when the `requestAnalyzerConfig.tokenUserField` claim
  of a JWT bearer token is not a string, such as a number, and
  `requestAnalyzerConfig.analyzeRequest` is set to `true`.
  ([#1492](https://github.com/trinodb/trino-gateway/pull/1492))
* Fix request failures when the `Authorization` header has a malformed Basic
  scheme, such as one without credentials, and
  `requestAnalyzerConfig.analyzeRequest` is set to `true`.
  ([#1376](https://github.com/trinodb/trino-gateway/pull/1376))

**UI**

* Add support for creating and deleting routing rules on the routing rules
  page, and show rules that are not valid or that fail during routing.
  ([#1435](https://github.com/trinodb/trino-gateway/pull/1435))
* [:warning: Breaking change:](#breaking) Link queries in the query history to
  the [web UI of Trino 483 and later](installation.md#link-queries-to-the-trino-web-ui)
  by default. Set the `uiConfiguration.queryLinkType` configuration property to
  `QUERY_HTML` for Trino 482 and earlier.
  ([#1331](https://github.com/trinodb/trino-gateway/issues/1331))
  ([#1500](https://github.com/trinodb/trino-gateway/pull/1500))
* Update the dashboard charts with a new color palette and move the legend
  below the charts.
  ([#1326](https://github.com/trinodb/trino-gateway/pull/1326))
* Prevent the web UI from logging out users who lack the role for an action,
  such as changing a Trino cluster without the `ADMIN` role. The web UI shows a
  permission error instead.
  ([#662](https://github.com/trinodb/trino-gateway/issues/662))
* Fix the web UI showing a network error when a request fails in Trino
  Gateway. The web UI shows the error message or the HTTP status instead.
  ([#608](https://github.com/trinodb/trino-gateway/issues/608))
* Fix failure of the dashboard when the query history contains queries of a
  removed Trino cluster, or of a Trino cluster whose URL changed.
  ([#498](https://github.com/trinodb/trino-gateway/issues/498))
* Fix error on the routing rules page when the rules engine is not in use.
  ([#1328](https://github.com/trinodb/trino-gateway/issues/1328))

**Helm chart**

* Add support for routing traffic to Trino Gateway with an `HTTPRoute` of the
  Kubernetes Gateway API, instead of or together with the Ingress, with the
  [`httpRoute` values](https://github.com/trinodb/charts/tree/main/charts/gateway).
  ([#471](https://github.com/trinodb/charts/pull/471))
* Add support for using an existing Kubernetes Secret for the Trino Gateway
  configuration, such as a sealed or externally managed Secret, with the
  [`configSecret` value](https://github.com/trinodb/charts/tree/main/charts/gateway).
  ([#306](https://github.com/trinodb/charts/issues/306))
* [:warning: Breaking change:](#breaking) Fail the installation or upgrade when
  the HTTP and HTTPS listeners are both active, the Ingress or the `HTTPRoute`
  is activated, and the HTTP port is not in `service.ports`. The Ingress of such
  an installation pointed at a port that the Service does not expose. Add the
  HTTP port to `service.ports`.
  ([#486](https://github.com/trinodb/charts/pull/486))
* Fix invalid resources created from the `extraManifests` value.
  ([#472](https://github.com/trinodb/charts/pull/472))

More details and a list of all merged pull requests are [available in the milestone 23
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A23+is%3Aclosed)
and the [GitHub release section for version
23](https://github.com/trinodb/trino-gateway/releases/tag/23).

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
