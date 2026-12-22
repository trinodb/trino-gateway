# Routing rules

Trino Gateway includes a routing rules engine.

By default, Trino Gateway reads the `X-Trino-Routing-Group` request header to
route requests. Use the `defaultRoutingGroup` setting to specify a fallback group, 
defaults to the `adhoc` group.


```yaml
routing:
    defaultRoutingGroup: "test-group"
```

Trino Gateway sends a request to the `defaultRoutingGroup` in two cases, each
controlled by its own setting:

* `unmatchedRequestFallbackEnabled`: a query submission matches no routing rule
  or routing group header. When set to `false`, such a query submission is
  rejected with HTTP 400, so every query submission must be explicitly routed.
  Other proxied requests, such as Web UI and OAuth2 requests, still go to the
  default routing group.
* `unavailableGroupFallbackEnabled`: the request's routing group has no healthy
  backend, including a group with no backends configured. When set to `false`,
  such a request is rejected with HTTP 503 instead of running on a backend
  outside the group it asked for.

Both default to `true`. For example, to keep sending unmatched requests to the
default group while never letting a request for a specific group spill over
into it:

```yaml
routing:
    unavailableGroupFallbackEnabled: false
```

The routing rules engine feature enables you to either write custom logic to
route requests based on the request info such as any of the [request
headers](https://trino.io/docs/current/develop/client-protocol.html#client-request-headers),
or set a URL address to make an HTTP POST request and route based on the
returned result.

Routing rules are defined in a configuration file, stored in the Trino Gateway
database, or implemented in separate, custom service application. The connection
to the separate service is configured as a URL. It can implement any dynamic
rule changes or other behavior.

### Enabling the routing rules engine

To enable the routing rules engine, find the following lines in
`config.yaml`:

* Set `rulesEngineEnabled` to `true`, then `rulesType` as `FILE`, `EXTERNAL`,
  or `DATABASE`.
* If you set `rulesType: FILE`, then set `rulesConfigPath` to the path to your
  rules config file.
* The rules file will be re-read every minute by default. You may change this by setting
  `rulesRefreshPeriod: Duration`, where duration is an airlift style Duration such as `30s`.
* If you set `rulesType: EXTERNAL`, set `rulesExternalConfiguration` to the URL
  of an external service for routing rules processing.
* If you set `rulesType: DATABASE`, rules are read from the `routing_rules`
  table in the database configured under `dataStore`. `rulesRefreshPeriod`
  applies the same way. See
  [Store routing rules in the database](#store-routing-rules-in-the-database).
* `rulesType` is by default `FILE` unless specified.

```yaml
routingRules:
    rulesEngineEnabled: true
    rulesType: FILE
    rulesConfigPath: "app/config/routing_rules.yml" # replace with actual path to your rules config file
    rulesExternalConfiguration:
        urlPath: https://router.example.com/gateway-rules # replace with your own API path
        excludeHeaders:
            - 'Authorization'
            - 'Accept-Encoding'
        propagateErrors: false
```

* Redirect URLs are not supported.
* Optionally, add headers to the `excludeHeaders` list to exclude requests with
  corresponding header values from being sent in the POST request.
* Check headers to exclude when making API requests, specifics depend on the
  network configuration.
* Set `propagateErrors` to `true` to forward routing service errors to  
  clients if present in the response.

`FILE` and `DATABASE` rules are loaded and checked the same way. A rule is not
valid if its condition is blank, it has no actions, an action is blank, or its
condition or an action fails to compile. Rules are evaluated by ascending
`priority`; rules with equal priority keep the order of the file, or are
ordered by name for `DATABASE` rules.

By default, `failOnInvalidRule` is `true`, and a load fails if any rule is not
valid. If the routing rules cannot be loaded when Trino Gateway starts, for
example because the rules file cannot be parsed, a rule is not valid, or the
database is unreachable, an error is logged and requests fail. Loading is
retried every `rulesRefreshPeriod`, and requests are routed by the rules as
soon as a load succeeds. If a later reload fails, a warning is logged and the
previously loaded rules stay in use until a reload succeeds.

Set `failOnInvalidRule` to `false` to skip the rules that are not valid
instead. Each skipped rule is logged and counted in the `SkippedRulesCount`
metric, and the remaining rules still apply. Until the first successful load,
requests are routed using the routing group header `X-Trino-Routing-Group`.
A skipped rule has no effect, so a rule meant to reject queries with
`rejectReason` that is not valid lets those queries through. Monitor
`SkippedRulesCount` when you use this setting.

```yaml
routingRules:
    rulesEngineEnabled: true
    rulesType: FILE
    rulesConfigPath: "app/config/routing_rules.yml"
    failOnInvalidRule: false
```

In both modes, the **Routing rules** page marks rules that are not valid as
**Not applied** and shows the reason. Disabled rules are not checked when the
rules are loaded, see [Disable a routing rule](#disable-a-routing-rule).

### Configuring API requests with HTTP client config

You can configure the HTTP client by adding the following configuration to
the `serverConfig:` section with the `router` prefix.

```yaml
serverConfig:
    router.http-client.request-timeout: 1s
```

Please refer to the [Trino HTTP client properties](
https://trino.io/docs/current/admin/properties-http-client.html)
documentation for more.

### Use an external service for routing rules

You can use an external service for processing your routing by setting the
`rulesType` to `EXTERNAL` and configuring the `rulesExternalConfiguration`.

Trino Gateway then sends all headers, other than those specified in
`excludeHeaders`, as a map in the body of a POST request to the external
service. If `requestAnalyzerConfig.analyzeRequest` is set to `true`,
`TrinoRequestUser` and `TrinoQueryProperties` are also included. Trino Gateway
trusts the external service with these headers, including credentials, as
described in [Trusted external routing service](security.md#trusted-external-routing-service).

Additionally, the following HTTP information is included:

- `remoteUser`
- `method`
- `requestURI`
- `queryString`
- `session`
- `remoteAddr`
- `remoteHost`
- `parameterMap`

The external service can process the information in any way desired and must
return a result with the following criteria:

* Response status code of OK (200)
* Message in JSON format
* Only one group can be returned
* If `errors` is not null, the query is routed to the configured default group

#### Request headers modification

The external routing service can optionally return an `externalHeaders` map in its response
to add or modify HTTP headers before the request is forwarded.

This enables dynamic customization of request behavior, such as injecting session properties
or setting client tags before the request reaches the Trino cluster.

```json
{
    "routingGroup": "test-group",
    "errors": [
        "Error1",
        "Error2",
        "Error3"
    ],
    "externalHeaders": {
        "x-trino-client-tags": "['etl']",
        "x-trino-session": "query_max_memory=50GB,optimize_metadata_queries=false"
    }
}
```

### Configure routing rules with a file

Rules consist of a name, description, condition, and list
of actions. If the condition of a particular rule evaluates to `true`, its
actions are fired. Rules are stored as a 
[multi-document](https://www.yaml.info/learn/document.html) YAML file. 

```yaml
---
name: "airflow"
description: "if query from airflow, route to etl group"
condition: 'request.getHeader("X-Trino-Source") == "airflow"'
actions:
  - 'result.put("routingGroup", "etl")'
---
name: "airflow special"
description: "if query from airflow with special label, route to etl-special group"
condition: 'request.getHeader("X-Trino-Source") == "airflow" && request.getHeader("X-Trino-Client-Tags") contains "label=special"'
actions:
  - 'result.put("routingGroup", "etl-special")'
```

Three objects are available by default. They are

* `request`, the incoming request as an [HttpServletRequest](https://docs.oracle.com/javaee/6/api/javax/servlet/http/HttpServletRequest.html)
* `state`, a `HashMap<String, Object>` that allows passing arbitrary state from one rule evaluation to the next
* `result`, a `HashMap<String, String>` that is used to return the result of rule evaluation to the engine

In addition to the default objects, rules may optionally utilize
[trinoRequestUser](#trinorequestuser) and
[trinoQueryProperties](#trinoqueryproperties)
, which provide information about the user and query respectively.
You must include an action of the form `result.put(\"routingGroup\", \"foo\")`
to trigger routing of a request that satisfies the condition to the specific
routing group. Without this action, the configured default group is used and the
whole routing rule is redundant.

The condition and actions are written in [MVEL](http://mvel.documentnode.com/),
an expression language with Java-like syntax. Classes from `java.util`, data-type 
classes from `java.lang` such as `Integer` and `String`, as well as `java.lang.Math`
and `java.lang.StrictMath` are available in rules. The engine rejects expressions
that use reflection, class loading, or process and runtime access, such as
`getClass`, `Class.forName`, `Runtime`, and `ProcessBuilder`. It also rejects
`import` statements and package-qualified names of other classes, such as
`java.io.File`. An expression that uses any of these constructs is not
accepted through the API and is not loaded from the file. This
check runs when a rule is submitted through the API or loaded from the file, not
when a request is routed, so it adds no per-request routing overhead.

MVEL expressions are functionally equivalent to Java, and MVEL does not provide a
sandbox. Rejecting reflection and runtime access is hardening that blocks the common
escape routes, not a guarantee of isolation. Treat the ability to author routing
rules as equivalent to running code inside the Trino Gateway process, and restrict
the `ADMIN` role and write access to the rules file accordingly.

In most cases, you can write
conditions and actions in Java syntax and expect it to work. One exception is 
parametrized types. Exclude type parameters, for example to add a `HashSet` to the
`state` variable, use an action such as:
```java
actions:
  - |
    state.put("triggeredRules",new HashSet())
```
This is equivalent to `new HashSet<Object>()`. 

There are some
MVEL-specific operators. For example, instead of doing a null-check before
accessing the `String.contains` method like this:

```yaml
condition: 'request.getHeader("X-Trino-Client-Tags") != null && request.getHeader("X-Trino-Client-Tags").contains("label=foo")'
```

You can use the `contains` operator

```yaml
condition: 'request.getHeader("X-Trino-Client-Tags") contains "label=foo"'
```

If no rules match, then the request is routed to the configured default routing group.

### Disable a routing rule

Each rule has an optional `enabled` property, which defaults to `true`. Set it
to `false` to stop a rule from applying without deleting it, for example to
pause a rule during an incident, or to stage a new rule before turning it on:

```yaml
---
name: "reject etl-bot"
description: "stop query submissions from etl-bot while its owner fixes it"
enabled: false
condition: 'trinoRequestUser.userExistsAndEquals("etl-bot")'
actions:
  - 'result.put("rejectReason", "Queries from etl-bot are paused, contact the administrators")'
```

A disabled rule is not evaluated, and it is not checked when the rules are
loaded, the same way an inactive backend is not health checked. A disabled rule
that is not valid therefore does not count toward `failOnInvalidRule` or
`SkippedRulesCount`, and cannot make a load fail. The **Routing rules** page
still checks every rule, so a disabled rule that is not valid is marked
**Not applied** with the reason before it is enabled. Disabled rules are marked
**Disabled**.

Users with the `ADMIN` role can enable or disable a rule with the switch on
its card on the **Routing rules** page, or by sending the rule with `enabled`
set to `true` or `false` to `POST /webapp/updateRoutingRules`. A rule sent to
the API without `enabled` is enabled. When a rule in a rules file is saved
through the API, `enabled` is written only for disabled rules.

Trino Gateway versions without this property cannot read a rules file that has
an `enabled` property, and they ignore the `enabled` column of the
`routing_rules` table, so a disabled rule runs again after a downgrade.

### Store routing rules in the database

With `rulesType: DATABASE`, rules live in the `routing_rules` table, which
Trino Gateway creates in its database (PostgreSQL, MySQL, or Oracle) through
its schema migrations. Rules keep the same semantics as file-based rules, and
every Trino Gateway replica reads the same rules, so changes do not require a
restart or redeployment.

```yaml
routingRules:
    rulesEngineEnabled: true
    rulesType: DATABASE
    rulesRefreshPeriod: 30s
```

| Column           | Description                                                     |
|------------------|-----------------------------------------------------------------|
| `name`           | Primary key. Unique rule name.                                  |
| `description`    | Optional description.                                           |
| `priority`       | Required integer. See [Rule priority](#rule-priority).          |
| `actions`        | JSON array of MVEL action strings.                              |
| `rule_condition` | MVEL condition. Named `rule_condition` because `CONDITION` is a reserved word in MySQL. |
| `enabled`        | Whether the rule is evaluated. Defaults to `true`. See [Disable a routing rule](#disable-a-routing-rule). |

Rules are evaluated in ascending `priority`. Rules with the same priority are
evaluated in ascending `name` order, compared case-sensitively and
independently of the database collation. Among equal-priority rules that set
`routingGroup`, the rule whose name sorts last wins.

The uniqueness of `name` follows the database collation. With the default
collation of MySQL, names are compared case-insensitively, so for example
`airflow` and `Airflow` cannot both exist. Use names that differ in more than
case to keep the rules portable between databases.

Users with the `ADMIN` role can add, edit, and delete rules on the
**Routing rules** page of the Trino Gateway UI, or with the following API
endpoints. These work for both `FILE` and `DATABASE` rules. Rules that are not
valid, as described above, are rejected with the same reason the
**Routing rules** page would show. This check does not run
the rule, so a rule that compiles but fails when evaluated, for example a
condition that does not return a boolean, is still saved. At routing time,
a rule that throws fails the request, as it always has, so a rule can throw
on purpose to reject a query. The first failure of each rule is logged as a
warning; later failures of the same rule are logged at debug level until the
rule changes. Until then, the **Routing rules** page marks the rule with
**Errors** and shows the first error. The rule stays active, because it still
applies to the requests it does not fail on. This reflects the requests
handled by the replica serving the page.

| Endpoint                          | Body                                  |
|-----------------------------------|---------------------------------------|
| `POST /webapp/createRoutingRule`  | A rule; fails if the name exists      |
| `POST /webapp/updateRoutingRules` | A rule; fails if the name is unknown  |
| `POST /webapp/deleteRoutingRule`  | `{"name": "..."}`                     |

Each endpoint returns the full list of rules on success. On failure, the
response body has a non-200 `code` and the reason in `msg`. If the change is
saved but the rule list cannot be read back afterwards, `code` is 200 and
`msg` says that the list could not be reloaded. If the change is saved but the
rules then fail to load, or do not finish loading within 5 seconds, `code` is
200 and `msg` warns that the rules are not applied. `GET /webapp/getRoutingRulesLoadError` returns the reason of the last
failed load in `data`, or `null` if the last load succeeded.

Rules can also be managed with SQL against the Trino Gateway database, for
example:

```sql
INSERT INTO routing_rules (name, description, priority, actions, rule_condition)
VALUES (
    'airflow',
    'if query from airflow, route to etl group',
    0,
    '["result.put(\"routingGroup\", \"etl\")"]',
    'request.getHeader("X-Trino-Source") == "airflow"');

DELETE FROM routing_rules WHERE name = 'airflow';
```

Rules written with SQL are not validated before they are saved. At the next
refresh, a row that is not valid fails the load, or, with
`failOnInvalidRule: false`, is logged and skipped while the remaining rules
stay active. If `actions` is not a JSON array of strings, the rule is read as
having no actions, so it is not valid and is shown as **Not applied** with the
reason "actions is not a JSON array of strings"; edit the rule to replace its
actions.
Rule conditions and actions run inside Trino Gateway, so restrict write access
to the `routing_rules` table to the operators who are allowed to change routing.

A rule change is applied right away on the replica that handled the API
request. Other replicas apply it at their next refresh, up to
`rulesRefreshPeriod` later. If the rules fail to load, for example because
another rule is not valid and `failOnInvalidRule` is `true`, the change is
saved but not applied, and the API response includes a warning. Routing keeps
using the previously loaded rules until a load succeeds.

#### Monitor routing rules

`FILE` and `DATABASE` rules export the following metrics on the `/metrics`
endpoint:

| Metric | Description |
|--------|-------------|
| `io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_RefreshFailures` | Number of failed rule loads since startup. |
| `io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_SecondsSinceLastSuccessfulRefresh` | Seconds since the rules were last loaded successfully, or `-1` if they have never loaded. |
| `io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_LoadedRulesCount` | Number of rules in use. Disabled rules are not included. |
| `io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_SkippedRulesCount` | Number of enabled stored rules skipped on the last load because they are not valid. |
| `io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_RuleEvaluationFailures` | Number of times a rule threw while routing a request, since startup. |

`RefreshFailures` and `RuleEvaluationFailures` only increase, but they are
exported as gauges. Alert on their increase over time, for example with
`increase()`, not on the raw value. Example Prometheus alerts:

```yaml
- alert: TrinoGatewayRoutingRulesRefreshFailing
  expr: increase(io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_RefreshFailures[5m]) > 0
  for: 5m
- alert: TrinoGatewayRoutingRulesNeverLoaded
  expr: io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_SecondsSinceLastSuccessfulRefresh == -1
  for: 5m
- alert: TrinoGatewayRoutingRulesStale
  expr: io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_SecondsSinceLastSuccessfulRefresh > 600
- alert: TrinoGatewayRoutingRulesSkipped
  expr: io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_SkippedRulesCount > 0
- alert: TrinoGatewayRoutingRuleEvaluationFailing
  expr: increase(io_trino_gateway_ha_router_name_RulesEngineRoutingGroupSelector_RuleEvaluationFailures[5m]) > 0
```

`RuleEvaluationFailures` also counts rules that throw on purpose to reject a
query, so with such a rule, `TrinoGatewayRoutingRuleEvaluationFailing` fires
every time a query is rejected. In that case, raise the threshold above the
number of rejections you expect in the window, for example `> 10` if a few
rejected queries every five minutes are normal.

### TrinoStatus

The `TrinoStatus` class attempts to track the current state of the configured
Trino clusters. The three possible states of these cluster are updated with
every healthcheck:

- `PENDING`: A Trino cluster shows this state when it is still starting up. It
  is treated as unhealthy by `RoutingManager`, and therefore requests are
  not be routed to these clusters.
- `HEALTHY`: A Trino cluster shows this state when healthchecks report
  the cluster as healthy and ready. `RoutingManager` only routes requests to
  healthy clusters.
- `UNHEALTHY`: A Trino cluster shows this state when healthchecks report the
  cluster as unhealthy. `RoutingManager`  does not route requests to unhealthy
  clusters.

### TrinoRequestUser

The  `TrinoRequestUser` class attempts to extract user information from a
request, in the following order:

1. Mapped identity of a client certificate, if the
   [client certificate JWT bridge](security.md#client-certificate-jwt-bridge) is
   configured.
2. `X-Trino-User` header.
3. `Authorization: Basic` header.
4. `Authorization: Bearer` header, as described in the following paragraph.
5. `Trino-UI-Token` or `__Secure-Trino-ID-Token` cookie. The Trino web UI sets
   `Trino-UI-Token` when a user logs in to it through Trino Gateway with a
   password, and `__Secure-Trino-ID-Token` when the user logs in with OAuth 2.0.
   The browser stores them for the Trino Gateway host, and sends them with the
   following requests to the Trino web UI under `/ui`. Trino Gateway reads the
   `tokenUserField` claim from them without verifying the token. If both
   cookies are present, only `Trino-UI-Token` is read. `Trino-UI-Token` has the
   user name only in the `sub` claim, so no user is extracted from it with the
   default `tokenUserField` of `email`.

Kerberos authentication is not supported. If the request contains the
`Authorization: Bearer` header, an attempt is made to treat the token as a JWT
and deserialize it. If this is successful, the value of the claim named in
`requestAnalyzerConfig.tokenUserField` is used as the username. By default,
this is the `email` claim. Trino Gateway does not verify the signature of the
JWT. If the token is a JWE issued by Trino,
and `requestAnalyzerConfig.oauthRefreshTokensSecretKey` is configured, then the
token is decrypted and the same claim is used. If no user is found this way,
and `requestAnalyzerConfig.oauthTokenInfoUrl` is configured, then the token is
exchanged with the Info URL, and the value of the claim named in
`requestAnalyzerConfig.oauthTokenInfoUserField` is used as the username. By
default, and when the response has no such claim, this is the `sub` claim.
Responses are cached until a token is unused for 10 minutes, to avoid
triggering rate limits.

You may call `trinoRequestUser.getUser()` and `trinoRequestUser.getUserInfo()`
in your routing rules. If user information was not successfully extracted,
`trinoRequestUser.getUser()` returns an empty `Optional`.
`trinoRequestUser.getUserInfo()` returns an `Optional<UserInfo>`, with an
[OpenID Connect UserInfo](https://www.javadoc.io/doc/com.nimbusds/oauth2-oidc-sdk/5.34/com/nimbusds/openid/connect/sdk/claims/UserInfo.html)
if a token is successfully exchanged with the `oauthTokenInfoUrl`, and an empty
`Optional` otherwise.

`trinoRequestUser.userExistsAndEquals("usernameToTest")` can be used to check a
username against the extracted user. It returns `false` if a user has not been
extracted.

User extraction is only available if enabled by configuring
`requestAnalyzerConfig.analyzeRequest = true`

### TrinoQueryProperties

The `TrinoQueryProperties` class attempts to parse the body of a request to
determine the SQL statement and other information. Note that only a
syntactic analysis is performed.

If a query references a view, then that view is not expanded, and tables
referenced by the view are not recognized. Views and materialized views are
treated as tables and added to the list of tables in all contexts, including
statements such as `CREATE VIEW`.

A routing rule can call the following methods on the `trinoQueryProperties`
object:

* `String errorMessage()`: the error message, only if there was any error while
  creating the `trinoQueryProperties` object.
* `boolean isNewQuerySubmission()`: boolean flag to indicate if the
  request is a POST to the `v1/statement` query endpoint.
* `String getQueryType()`: the class name of the `Statement`, e.g. `ShowCreate`.
  Note that these are not mapped to the `ResourceGroup` query types. For a full
  list of potential query types, see the classes in
  [STATEMENT_QUERY_TYPES](https://github.com/trinodb/trino/blob/2a882933937427e28ea0a3906ab13a60bcb4faad/core/trino-main/src/main/java/io/trino/util/StatementUtils.java#L170)
* `String getResourceGroupQueryType()`: the Resource Group query type, for
  example `SELECT`, `DATA_DEFINITION`. For a full list see [queryType in
  the Trino documentation](https://trino.io/docs/current/admin/resource-groups.html#selector-rules)
* `String getDefaultCatalog()`: the default catalog, if set. It may or may not
  be referenced in the actual SQL
* `String getDefaultSchema()`: the default schema, if set. It may or may not
  be referenced in the actual SQL
* `Set<String> getCatalogs()`: the set of catalogs used in the query. Includes
  the default catalog if used by a non-fully qualified table reference
* `Set<String> getSchemas()`: the set of schemas used in the query. Includes the
  default schema if used by a non-fully qualified table reference
* `Set<String> getCatalogSchemas()` the set of qualified schemas used in the
  query, in the form `catalog.schema`
* `boolean tablesContains(String testName)` returns true if the query contains a
  reference to the table `testName`.`testName` should be fully qualified, for
  example `testcat.testschema.testtable`
* `Set<QualifiedName> getTables()`: the set of tables used in the query. These
  are fully qualified. Trino Gateway qualifies a partially qualified table
  reference in the SQL with the default catalog and schema. References that
  cannot be qualified are listed in `getUnqualifiedNames()` instead.
* `Map<String, Set<String>> getUnqualifiedNames()`: names that cannot be
  qualified, because the request has no default catalog or schema for them.
  The map is keyed by the kind of reference: `catalog`, `schema`, `table`,
  `function`, or `procedure`. Each name keeps the parts written in the SQL, in
  the same form as `getTables()`, and is empty when the statement names
  nothing. For example:

    * `{"table": ["my_table", "my_schema.my_table"]}` for table references.
    * `{"function": ["system.query"]}` for a table function.
    * `{"schema": [""]}` for `SHOW TABLES`.

    Trino can still resolve these names with its server defaults, set in
    `sql.default-catalog` and `sql.default-schema`, so they do not cause query
    parsing to fail. They are not included in `getTables()`, `getCatalogs()`, or
    `getSchemas()`. An empty map means that every reference Trino Gateway
    extracts is qualified. A single-part table function name, such as
    `exclude_columns`, is neither listed here nor included in `getTables()`,
    because Trino resolves it through the SQL path, which Trino Gateway does not
    read.

* `String getBody()`: the raw request body. For `EXECUTE` and `EXECUTE
  IMMEDIATE`, the statement being executed, with its parameter markers
* `Optional<String> getBoundBody()`: for `EXECUTE` and `EXECUTE IMMEDIATE`,
  the statement in `getBody()` with the `USING` parameters bound in place of
  its parameter markers, for example `SELECT * FROM t WHERE a = ?` with
  `USING 'x'` becomes `SELECT * FROM t WHERE (a = 'x')`, spread over several
  lines. The statement is formatted with the Trino SQL formatter, so comments
  are dropped and the formatting differs from `getBody()`. An integer bound to
  an `ORDER BY` or `GROUP BY` marker is written as `CAST(2 AS bigint)`, because
  Trino reads a plain `2` there as an output column position. Empty for other
  statements, when the number of parameters does not match the markers, or when
  the bound statement cannot be written as SQL, for example `LIMIT ?` bound to
  `CAST(10 AS bigint)`

### Configuration

The `trinoQueryProperties` and the `trinoRequestUser` are configured under the
`requestAnalyzerConfig` configuration node.

`analyzeRequest`:

Set to `true` to make `trinoQueryProperties` and `trinoRequestUser` available.

`maxBodySize`:

By default, the max body size is 1,000,000 characters. This can be modified by
configuring `maxBodySize`. If the request body is greater or equal to this
limit, Trino Gateway does not process the query. A buffer of length
`maxBodySize` is allocated per query. Reduce this value if you observe
excessive garbage collection at runtime. `maxBodySize` cannot be set to values
larger than 2**31-1, the maximum size of a Java String.

Trino Gateway also does not process queries that nest parentheses, brackets,
or `CASE` expressions more than 1,000 levels deep. For these queries,
`isQueryParsingSuccessful()` returns `false`, and `errorMessage()` names the
nesting depth.

`isClientsUseV2Format`:

Some commercial extensions to Trino use the V2 Request Structure
[V2 style request structure](https://github.com/trinodb/trino/wiki/Trino-v2-client-protocol#submit-a-query).
Support for V2-style requests can be enabled by setting this property to `true`.
If you use a commercial version of Trino, ask your vendor how to set this
configuration.

`tokenUserField`:

When extracting the user from a JWT token, this field is used as the username.
By default, the `email` claim is used.

`oauthTokenInfoUrl`:

If configured, Trino Gateway attempts to retrieve the user info by exchanging
potential authorization tokens with this URL. Responses are cached for 10
minutes to avoid triggering rate limits.

`oauthRequestTimeout`:

Connect and read timeout of the request to `oauthTokenInfoUrl`. If the request
fails or times out, no user is extracted from the token. Defaults to `5s`.

`oauthTokenInfoUserField`:

When extracting the user from the response of `oauthTokenInfoUrl`, this claim is
used as the username. If the claim is missing, blank, or not a string, the `sub`
claim is used. Defaults to `sub`.

`oauthRefreshTokensSecretKey`:

If configured, Trino Gateway decrypts the tokens that Trino issues when OAuth2
refresh tokens are enabled, and uses the `tokenUserField` claim as the
username.

Use the same key as
`http-server.authentication.oauth2.refresh-tokens.secret-key` on the Trino
coordinators, a base64-encoded key with 128, 192, or 256 bits. All
coordinators must set this key to the same value. Set
`tokenUserField` to the same claim as
`http-server.authentication.oauth2.principal-field`. The key decrypts the
tokens of all users. Keep it secret, for example in an environment variable.

### Execution of rules

All rules whose conditions are satisfied fire. For example, in the "airflow"
and "airflow special" example rules from the following rule priority section, a
query with source `airflow` and label `special` satisfies both rules. The
`routingGroup` is set to `etl` and then to `etl-special` because of the order in
which the rules of defined. If you swap the order of the rules, then you get
`etl` instead.

You can avoid this ordering issue by writing atomic rules, so any query matches
exactly one rule. For example you can change the first rule to the following:

```yaml
---
name: "airflow"
description: "if query from airflow, route to etl group"
condition: 'request.getHeader("X-Trino-Source") == "airflow" && request.getHeader("X-Trino-Client-Tags") == null'
actions:
  - 'result.put("routingGroup", "etl")'
---
```

This can difficult to maintain with more rules. To have better control over the
execution of rules, we can use rule priorities. Overall,
priorities and other constructs that MVEL support allows
you to express your routing logic.

#### Rule priority

You can assign an integer value `priority` to a rule. The lower this integer is,
the earlier it fires. In a rules file, if the priority is not specified, the
priority defaults to `0`. In the `routing_rules` table, `priority` is required.
Following is an example with priorities:

```yaml
---
name: "airflow"
description: "if query from airflow, route to etl group"
priority: 0
condition: 'request.getHeader("X-Trino-Source") == "airflow"'
actions:
  - 'result.put("routingGroup", "etl")'
---
name: "airflow special"
description: "if query from airflow with special label, route to etl-special group"
priority: 1
condition: 'request.getHeader("X-Trino-Source") == "airflow" && request.getHeader("X-Trino-Client-Tags") contains "label=special"'
actions:
  - 'result.put("routingGroup", "etl-special")'
```

Note that both rules still fire. The difference is that you are guaranteed
that the first rule (priority 0) is fired before the second rule (priority 1).
Thus `routingGroup` is set to `etl` and then to `etl-special`, so the
`routingGroup` is always `etl-special` in the end.

More specific rules must be set to a higher priority so they are evaluated last
to set a `routingGroup`.

##### Passing State

The `state` object may be used to pass information from one rule evaluation to
the next. This allows an author to avoid duplicating logic in multiple rules.
Priority should be used to ensure that `state` is updated before being used 
in downstream rules. For example, the atomic rules may be re-implemented as

```yaml
---
name: "initialize state"
description: "Add a set to the state map to track rules that have evaluated to true"
priority: 0
condition: "true"
actions:
  - |
    state.put("triggeredRules",new HashSet())
  # MVEL does not support type parameters! HashSet<String>() would result in an error.
---
name: "airflow"
description: "if query from airflow, route to etl group"
priority: 1
condition: |
  request.getHeader("X-Trino-Source") == "airflow"
actions:
  - |
    result.put("routingGroup", "etl")
  - |
    state.get("triggeredRules").add("airflow")
---
name: "airflow special"
description: "if query from airflow with special label, route to etl-special group"
priority: 2
condition: |
  state.get("triggeredRules").contains("airflow") && request.getHeader("X-Trino-Client-Tags") contains "label=special"
actions:
  - |
    result.put("routingGroup", "etl-special")

```

##### If statements (MVEL Flow Control)

You can use MVEL support for `if` statements and other flow control. The following logic
in pseudocode:

```text
if source == "airflow":
  if clientTags["label"] == "foo":
    return "etl-foo"
  else if clientTags["label"] = "bar":
    return "etl-bar"
  else
    return "etl"
```

This logic Can be implemented with the following rules:

```yaml
---
name: "airflow rules"
description: "if query from airflow"
condition: "request.getHeader(\"X-Trino-Source\") == \"airflow\""
actions:
  - "if (request.getHeader(\"X-Trino-Client-Tags\") contains \"label=foo\") {
      result.put(\"routingGroup\", \"etl-foo\")
    }
    else if (request.getHeader(\"X-Trino-Client-Tags\") contains \"label=bar\") {
      result.put(\"routingGroup\", \"etl-bar\")
    }
    else {
      result.put(\"routingGroup\", \"etl\")
    }"
```

### Reject query submissions

A rule can reject query submissions instead of routing them, for example to
stop a runaway script or a misconfigured tool from using cluster resources.
Set the `rejectReason` key in `result` to the message the client receives:

```yaml
---
name: "reject etl-bot"
description: "stop query submissions from etl-bot while its owner fixes it"
priority: 100
condition: 'trinoRequestUser.userExistsAndEquals("etl-bot")'
actions:
  - 'result.put("rejectReason", "Queries from etl-bot are paused, contact the administrators")'
```

When `rejectReason` is set, Trino Gateway answers a query submission, a `POST`
to a statement path, with HTTP 400 and the message as plain text. A client
error is not retried, and the request never reaches a Trino cluster. The
rejection applies even if a rule also sets a `routingGroup`. Every other
request, such as polling or cancelling a running query, is routed as usual,
so queries already running are not affected.

`trinoRequestUser.userExistsAndEquals` matches the user that Trino Gateway
resolves from the request: the client certificate, then the `X-Trino-User`
header, then the `Authorization` header, then the UI cookie. It also covers
clients that only send credentials. It requires
`requestAnalyzerConfig.analyzeRequest = true`.

An external routing service rejects requests by returning `errors` with
`propagateErrors` set to `true`.

!!! warning "Not access control"
    Rules match the user, source, and other properties that the client claims in
    the request. Trino Gateway does not authenticate proxied requests, so a client
    can avoid a reject rule, for example by sending a different `X-Trino-User`
    header or by connecting to a Trino cluster directly. Use Trino access control
    to restrict what an authenticated user can do.
