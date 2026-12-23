# Operation

The following aspects apply to managing Trino Gateway and the connected Trino
clusters.

## Query History UI - check query plans etc.

Trino Gateway records history of recent queries and displays links to check query
details page in respective trino cluster.
![trino.gateway.io](./assets/trinogateway_query_history.png)

The user shown for each query is the user that Trino Gateway extracts from the
client request. It takes the mapped identity of a client certificate if the
client certificate JWT bridge is configured, the `X-Trino-User` header, the user
name of Basic authentication or the configured claim of a JWT or a Trino OAuth2
refresh token in the `Authorization` header, the subject that
`oauthTokenInfoUrl` returns for other bearer tokens, or the Trino UI token
cookie, in that order. Trino Gateway does not verify the
password or the signature of a JWT. Trino Gateway only authenticates queries
itself with the optional [client certificate JWT
bridge](security.md#client-certificate-jwt-bridge). If authentication is
configured, the Trino cluster authenticates the request before it returns a
query ID, but checks whether the authenticated user can run queries as the user
in `X-Trino-User` only when the query runs. A query that fails that check still
appears in the query history under the user it named. With a client certificate,
the query history shows the certificate identity even when the cluster runs the
query as a different user, unless `overrideTrinoUser` is set to `true`. See
[Impersonation](security.md#impersonation).

Use the query history as an overview of the queries that Trino Gateway routed,
not as an audit log. The query details and event listeners of the Trino cluster
record the user that the cluster accepted.

## Cluster UI - add and modify cluster information

The cluster page is used to configure Trino Gateway for multiple Trino clusters.
Existing cluster information can also be modified using the edit button. Both the
Cluster and Dashboard pages provide an **Auto-reload** selector (`Off`, `1s`,
`5s`, `30s`, `1m`, `5m`) and a manual refresh button to periodically refresh
cluster status, running and queued query counts, and query distribution metrics.

![trino.gateway.io/entity](./assets/trinogateway_cluster_page.png)

## Cluster configuration and health status

Trino Gateway tracks cluster state at two separate layers, each serving a
different purpose.

### Database: source of truth for configuration

All cluster configuration is stored persistently in a database. This includes
each cluster's name, routing group, proxy URL, external URL, and whether it is
marked active or inactive.

Any change made through the API or the admin UI — adding, updating, activating,
deactivating, or deleting a cluster — is written to the database immediately.
The database represents **what you have configured**: the intended state of the
system. It persists across restarts.

### Health check cache: source of truth for routing

In addition to the database, Trino Gateway maintains an in-memory record of
each cluster's current health. This cache is separate from the database and is
used to make all query routing decisions.

Each cluster in the cache has one of four health statuses:

| Status | Meaning |
|--------|---------|
| `HEALTHY` | The cluster is reachable and accepting queries |
| `UNHEALTHY` | The cluster failed its most recent health check |
| `PENDING` | The cluster was recently added or changed and has not yet been health-checked |
| `UNKNOWN` | Health status could not be determined |

Only clusters with a `HEALTHY` status receive query traffic, regardless of
whether the database marks them as active. A cluster in `PENDING` state does not
receive traffic — it transitions to `HEALTHY` or `UNHEALTHY` once the next
background health check evaluates it.

The cache is updated by a background health check that runs at a configurable
interval (default: every 1 minute, set via `monitor.taskDelay`). The health
check mechanism itself is also configurable — by default it calls the `/v1/info`
endpoint on each cluster, but JDBC, JMX, and Prometheus metrics are also
supported.

### How the two layers interact

The database and health cache serve complementary roles:

- **Database** — "what you configured"
- **Health cache** — "what is actually reachable right now"

When you make a change via the API or admin UI, both layers are updated
immediately:

| Action | Database | Health cache |
|--------|----------|-------------|
| Add a cluster | Written immediately | Set to `PENDING` if active, `UNKNOWN` if inactive |
| Update a cluster | Written immediately | Reset to `PENDING` if active, `UNKNOWN` if inactive |
| Activate a cluster | Written immediately | Set to `PENDING` |
| Deactivate a cluster | Written immediately | Set to `UNKNOWN`; excluded from routing immediately |
| Delete a cluster | Removed immediately | Removed from cache and JMX; excluded from routing immediately |

Because the database and health cache are not updated atomically, a failure
during the in-memory update could leave the two layers out of sync. To prevent
this, each operation uses a compensation pattern: before applying any change,
the current state is saved (previous health status and backend configuration).
If the in-memory update fails after the database write succeeds, the database
change is reverted using the saved state:

| Action | Compensation on failure |
|--------|------------------------|
| Add a cluster | Delete the new entry from DB, remove health |
| Update a cluster | Restore old config in DB, revert health |
| Activate a cluster | Deactivate in DB, revert health |
| Deactivate a cluster | Re-activate in DB, revert health |
| Delete a cluster | Re-add old config to DB, revert health |

For update and delete, compensation is skipped if the old backend configuration
was not found before the operation, to avoid reverting to an unknown state. If
the compensation itself fails, the compensation exception is attached to the
original exception as a suppressed exception — the original is always the one
thrown to the caller.

A cluster that crashes or becomes unreachable after the last health check will
remain active in the database but will be marked `UNHEALTHY` in the cache
within one polling interval. During that window, in-flight queries already
routed to that cluster may fail, but no new queries will be sent to it once the
cache is updated.

The health cache is not persisted — it is rebuilt from the database and
repopulated by health checks each time Trino Gateway starts.

## Graceful shutdown

Trino Gateway supports graceful shutdown of Trino clusters. Even when a cluster
is deactivated, any submitted query states can still be retrieved based on the
Query ID.

To graceful shutdown a trino cluster without query losses, the steps are:

1. Deactivate the cluster by turning off the 'Active' switch. This ensures that no 
   new incoming queries are routed to the cluster.
2. Poll the Trino cluster coordinator URL until the queued query count and the
   running query count are both zero.
3. Terminate the Trino coordinator and worker Java processes.

To gracefully shutdown a single worker process, refer to the [Trino 
documentation](https://trino.io/docs/current/admin/graceful-shutdown.html) for
more details.

## Query routing options

- The default router selects the cluster randomly to route the queries. 
- If you want to route the queries to the least loaded cluster for a user
  so the cluster with the fewest running or queued queries,
use `QueryCountBasedRouter`. You can enable it by adding the module name 
to the `modules` section of the config file:

```yaml
modules:
  - io.trino.gateway.ha.module.QueryCountBasedRouterProvider
```
- The router operates based on the stats it receives from the clusters, such as 
the number of queued and running queries. These values are retrieved at regular 
intervals. This interval can be configured by setting `taskDelay` under
`monitor` section in the config file. The default interval is 1 minute
```yaml
monitor:
  taskDelay: 1m
```

## Monitoring <a name="monitoring"></a>

Trino Gateway provides a metrics endpoint that uses the OpenMetrics format at 
`/metrics`. Use it to monitor Trino Gateway instances with Prometheus and 
other compatible systems with the following Prometheus configuration:

```yaml
scrape_configs:
- job_name: trino_gateway
  static_configs:
    - targets:
        - gateway1.example.com:8080
```

With [authentication](security.md) configured, the metrics endpoint requires a
user with the `ADMIN` or `API` role, as do the JMX endpoints under `/v1/jmx`.
This follows Trino, which requires authentication for its metrics endpoint.
Add the credentials of such a user to the Prometheus configuration. For
example, with form authentication, a preset user with the `API` role:

```yaml
authorization:
  api: (.*_)?API(_.*)?
presetUsers:
  prometheus:
    password: <password>
    privileges: API
```

And the matching Prometheus configuration:

```yaml
scrape_configs:
- job_name: trino_gateway
  basic_auth:
    username: prometheus
    password: <password>
  static_configs:
    - targets:
        - gateway1.example.com:8080
```

With JWT authentication, use the `authorization` section of the Prometheus
configuration to send a bearer token instead. With only OAuth authentication,
Prometheus needs a token from the identity provider, such as a token from the
client credentials flow, with a claim that maps to the `API` role.

## Trino Gateway health endpoints

Trino Gateway provides two API endpoints to indicate the current status of the server:

* `/trino-gateway/livez` always returns status code 200, indicating the server is
alive. However, it might not respond if the Trino Gateway is too busy, stuck, or
taking a long time for garbage collection.
* `/trino-gateway/readyz` returns status code 200, indicating the server has
completed initialization and is ready to serve requests. This means the initial
connection to the database and the first round of health check on Trino clusters
are completed. Otherwise, status code 503 is returned.

## Database cache configuration

Trino Gateway can cache database queries to improve performance and reduce load
on the backend database. This also allow gateway to continue routing queries
when the database is temporarily unavailable. Currently only the list of backend
Trino clusters used for query routing are being cached.
The cache can be configured using the `databaseCache` section in the config file.

```yaml
databaseCache:
  enabled: true
  expireAfterWrite: 1h
  refreshAfterWrite: 5s
```

Configuration options:

* `enabled` - Enable or disable the database cache. Default is `false`.
* `expireAfterWrite` - The maximum time a cached entry is kept since it was last
  loaded or refreshed. This ensures stale data is eventually removed.
  If cache is not refreshed before expiration, requests will fail once the entry
  expires (i.e. cache miss will attempt to reload data, but if the database is unavailable,
  the request fails because there is no stale value to fall back to after
  expiration). Default value is `1h`.
* `refreshAfterWrite` - Duration after which cache entries are eligible for
  asynchronous refresh. When a refresh is triggered, the existing cached value
  continues to be served while the refresh happens in the background.
  This helps keep data fresh while serving slightly stale data to avoid blocking requests.
  Default value is `5s`.

`expireAfterWrite` and `refreshAfterWrite` can be set to `null` to disable expiration
or refresh respectively.
