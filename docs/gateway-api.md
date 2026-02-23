# Gateway API

The REST API for Trino Gateway can be used to update routing configuration for
the Trino clusters. Note that the API calls do not perform actions on the
clusters themselves.

The example commands are for a Trino Gateway server running at
`http://localhost:8080`.

Send POST requests with `Content-Type: application/json`. Requests that declare
another content type are rejected with HTTP 415. This includes `curl -d` without
an explicit header, which sends `application/x-www-form-urlencoded`. The header
is optional for the activate and deactivate endpoints, which need no body.

If there are duplicate `proxyTo` URLs in the configuration, the `Name` in the
**Query History** page of the UI might not show correctly.

## Create a Trino cluster

```shell
curl -X POST http://localhost:8080/gateway/backend/modify/add \
 -H "Content-Type: application/json" \
 -d '{  "name": "trino-3",
        "proxyTo": "http://localhost:8083",
        "active": true,
        "routingGroup": "adhoc",
        "tags": ["env:prod"]
    }'
```

If the Trino cluster URL is different from the `proxyTo` URL, for example if
they are internal and external hostnames used, you can use the optional
`externalUrl` field to override the link in the **Active Backends** page.

```shell
curl -X POST http://localhost:8080/gateway/backend/modify/add \
 -H "Content-Type: application/json" \
 -d '{  "name": "trino-3",
        "proxyTo": "http://localhost:8083",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8084",
        "tags": ["env:prod"]
    }'
```

## Update a Trino cluster

```shell
curl -X POST http://localhost:8080/gateway/backend/modify/update \
 -H "Content-Type: application/json" \
 -d '{  "name": "trino-3",
        "proxyTo": "http://localhost:8083",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8084",
        "tags": ["env:prod"]
    }'
```

## List all Trino clusters

```shell
curl -X GET http://localhost:8080/gateway/backend/all
```

Returns a JSON array of Trino cluster:

```json
[
    {
        "name": "trino-1",
        "proxyTo": "http://localhost:8081",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8081",
        "tags": ["env:prod"]
    },
    {
        "name": "trino-2",
        "proxyTo": "http://localhost:8082",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8082",
        "tags": ["env:test", "size:XL"]
    },
    {
        "name": "trino-3",
        "proxyTo": "http://localhost:8083",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8084",
        "tags": []
    }
]
```

## Delete a Trino cluster

```shell
curl -X POST http://localhost:8080/gateway/backend/modify/delete \
 -H "Content-Type: application/json" \
 -d "trino3"
```

## Deactivate a Trino cluster

```shell
curl -X POST http://localhost:8080/gateway/backend/deactivate/trino-2 \
 -H "Content-Type: application/json"
```

## List all active Trino clusters

```shell
curl -X GET http://localhost:8080/gateway/backend/active
```

Returns a JSON array of active Trino clusters:

```json
[
    {
        "name": "trino-1",
        "proxyTo": "http://localhost:8081",
        "active": true,
        "routingGroup": "adhoc",
        "externalUrl": "http://localhost:8081",
        "tags": ["env:prod"]
    }
]
```

## Activate a Trino cluster

```shell
curl -X POST http://localhost:8080/gateway/backend/activate/trino-2 \
 -H "Content-Type: application/json"
```

## Manage routing rules

List the routing rules with the `API` or the `ADMIN` role. Each rule includes
whether it is applied, and the reason if it is not:

```shell
curl http://localhost:8080/gateway/routing-rules
```

Unlike `GET /webapp/getRoutingRules`, which returns an empty list when the
routing rules engine is not enabled and HTTP status 204 when the rules are
managed by an external service, this endpoint returns HTTP status 409 in both
cases.

Creating, updating, and deleting routing rules requires the `ADMIN` role, and
[routing rules stored in the database](routing-rules.md#store-routing-rules-in-the-database)
with `rulesType: DATABASE`. Use the web UI or edit the file to change rules
with `rulesType: FILE`.

Create a routing rule:

```shell
curl -X POST http://localhost:8080/gateway/routing-rules \
 -H 'Content-Type: application/json' \
 -d '{  "name": "trino-rule",
        "description": "rule description",
        "priority": 0,
        "actions": ["result.put(\"routingGroup\", \"etl\")"],
        "condition": "request.getHeader(\"X-Trino-Source\") == \"airflow\""
    }'
```

Update a routing rule. The name in the path must match the name in the body:

```shell
curl -X PUT http://localhost:8080/gateway/routing-rules/trino-rule \
 -H 'Content-Type: application/json' \
 -d '{  "name": "trino-rule",
        "description": "updated rule description",
        "priority": 1,
        "actions": ["result.put(\"routingGroup\", \"adhoc\")"],
        "condition": "request.getHeader(\"X-Trino-Source\") == \"airflow\""
    }'
```

Delete a routing rule:

```shell
curl -X DELETE http://localhost:8080/gateway/routing-rules/trino-rule
```

A successful change returns HTTP status 200 and all stored routing rules as a
JSON array. A failed request returns a JSON object with the reason in
`message`, and one of the following HTTP status codes:

* `202`: The change is saved, but the routing rules then failed to load, for
  example because another rule is not valid and `failOnInvalidRule` is `true`,
  or did not finish loading within 5 seconds. Routing keeps using the
  previously loaded rules until the rules load successfully.
* `400`: The rule is not valid, already exists, or does not exist.
* `403`: The user lacks the required role.
* `409`: The routing rules engine is not in use, the rules are managed by an
  external service, or a change is attempted without `rulesType: DATABASE`.
