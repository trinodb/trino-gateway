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

## Update routing rules

This endpoint is part of the `/webapp` endpoint family and requires the
`ADMIN` role.

The API can be used to programmatically update the routing rules. Rule are
updated based on the rule name. Storage of the rules must use a writeable file
and the configuration 'rulesType: FILE'.

For this feature to work with multiple replicas of the Trino Gateway, you must
provide a shared storage that supports file locking for the routing rules file.
If multiple replicas are used with local storage, then rules get out of
sync when updated.

```shell
curl -X POST http://localhost:8080/webapp/updateRoutingRules \
 -H 'Content-Type: application/json' \
 -d '{  "name": "trino-rule",
        "description": "updated rule description",
        "priority": 0,
        "actions": ["updated action"],
        "condition": "updated condition"
    }'
```

If the change is saved, but the routing rules then fail to load, for example
because another rule is not valid and `failOnInvalidRule` is `true`, or do not
finish loading within 5 seconds, the response has HTTP status 200 and a warning
in `msg`. Routing keeps using the
previously loaded rules until the rules load successfully. To check whether the
routing rules loaded, call `GET /webapp/getRoutingRulesLoadError`. It returns
the reason of the last failed load in `data`, or `null` if the last load
succeeded.
