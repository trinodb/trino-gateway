/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.gateway.ha.clustermonitor;

import io.airlift.http.client.HttpClient;
import io.airlift.http.client.JsonResponseHandler;
import io.airlift.http.client.Request;
import io.airlift.http.client.UnexpectedResponseException;
import io.airlift.log.Logger;
import io.trino.gateway.ha.config.MonitorConfiguration;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;

import java.net.URI;
import java.util.Optional;

import static io.airlift.http.client.HttpUriBuilder.uriBuilderFrom;
import static io.airlift.http.client.JsonResponseHandler.createJsonResponseHandler;
import static io.airlift.http.client.Request.Builder.prepareGet;
import static io.airlift.json.JsonCodec.jsonCodec;
import static io.trino.gateway.ha.clustermonitor.MonitorUtils.logHealthCheckError;
import static io.trino.gateway.ha.clustermonitor.MonitorUtils.logHealthCheckWarning;
import static io.trino.gateway.ha.clustermonitor.MonitorUtils.shouldRetry;
import static java.util.Objects.requireNonNull;

public class ClusterStatsInfoApiMonitor
        implements ClusterStatsMonitor
{
    private static final Logger log = Logger.get(ClusterStatsInfoApiMonitor.class);
    private static final JsonResponseHandler<ServerInfo> SERVER_INFO_JSON_RESPONSE_HANDLER = createJsonResponseHandler(jsonCodec(ServerInfo.class));
    private final HttpClient client;
    int retries;

    public ClusterStatsInfoApiMonitor(HttpClient client, MonitorConfiguration monitorConfiguration)
    {
        this.client = requireNonNull(client, "client is null");
        retries = monitorConfiguration.getRetries();
    }

    @Override
    public ClusterStats monitor(ProxyBackendConfiguration backend)
    {
        Optional<ServerInfo> serverInfo = checkStatus(backend);
        return ClusterStats.builder(backend.getName())
                .trinoStatus(serverInfo.map(info -> info.starting() ? TrinoStatus.PENDING : TrinoStatus.HEALTHY).orElse(TrinoStatus.UNHEALTHY))
                .coordinatorId(serverInfo.map(ServerInfo::coordinatorId).orElse(null))
                .proxyTo(backend.getProxyTo())
                .externalUrl(backend.getExternalUrl())
                .routingGroup(backend.getRoutingGroup()).build();
    }

    private Optional<ServerInfo> checkStatus(ProxyBackendConfiguration backend)
    {
        return checkStatus(backend, retries);
    }

    private Optional<ServerInfo> checkStatus(ProxyBackendConfiguration backend, int retriesRemaining)
    {
        Request request = prepareGet()
                .setUri(uriBuilderFrom(URI.create(backend.getProxyTo())).appendPath("/v1/info").build())
                .setFollowRedirects(false)
                .build();
        try {
            return Optional.of(client.execute(request, SERVER_INFO_JSON_RESPONSE_HANDLER));
        }
        catch (UnexpectedResponseException e) {
            if (shouldRetry(e.getStatusCode())) {
                if (retriesRemaining > 0) {
                    logHealthCheckWarning(log, backend, "Retrying health check on error: %s, ".formatted(e.toString()));
                    return checkStatus(backend, retriesRemaining - 1);
                }
                else {
                    logHealthCheckError(log, backend, "Encountered error %s, no retries remaining".formatted(e.toString()));
                }
            }
            else {
                logHealthCheckError(log, backend, e, "Health check failed with non-retryable response. %s".formatted(e.toString()));
            }
        }
        catch (Exception e) {
            logHealthCheckError(log, backend, e, "Exception checking %s for health".formatted(request.getUri()));
        }
        return Optional.empty();
    }
}
