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
package io.trino.gateway.ha.resource;

import io.trino.gateway.ha.HaGatewayLauncher;
import io.trino.gateway.ha.HaGatewayTestUtils;
import io.trino.gateway.ha.clustermonitor.ClusterStats;
import io.trino.gateway.ha.clustermonitor.TrinoStatus;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.config.RoutingRulesConfiguration;
import io.trino.gateway.ha.config.RulesType;
import io.trino.gateway.ha.domain.Result;
import io.trino.gateway.ha.domain.RoutingRule;
import io.trino.gateway.ha.domain.request.QueryDistributionRequest;
import io.trino.gateway.ha.domain.response.DistributionResponse;
import io.trino.gateway.ha.router.BackendStateManager;
import io.trino.gateway.ha.router.GatewayBackendManager;
import io.trino.gateway.ha.router.QueryHistoryManager;
import io.trino.gateway.ha.router.RoutingRulesManager;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static io.trino.gateway.ha.util.TestcontainersUtils.createPostgreSqlContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
@TestInstance(Lifecycle.PER_CLASS)
final class TestGatewayWebAppResource
{
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Container
    private static final PostgreSQLContainer POSTGRESQL = createPostgreSqlContainer();

    private final OkHttpClient httpClient = new OkHttpClient();
    private final int routerPort = 28001 + (int) (Math.random() * 1000);

    @BeforeAll
    void setup()
            throws Exception
    {
        // This configuration has no routing rules section, so the rules engine is not in use
        File configFile = HaGatewayTestUtils.buildGatewayConfig(
                POSTGRESQL, routerPort, "test-config-no-monitor-template.yml");
        HaGatewayLauncher.main(new String[] {configFile.getAbsolutePath()});
    }

    @Test
    void testGetRoutingRulesWithoutRulesEngine()
            throws IOException
    {
        Request request = new Request.Builder()
                .url("http://localhost:%s/webapp/getRoutingRules".formatted(routerPort))
                .get()
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            JsonNode result = OBJECT_MAPPER.readTree(response.body().string());
            assertThat(result.path("code").asInt()).isEqualTo(200);
            assertThat(result.path("data").isArray()).isTrue();
            assertThat(result.path("data")).isEmpty();
        }
    }

    @Test
    void testUpdateRoutingRulesWithoutRulesEngine()
            throws IOException
    {
        RequestBody body = RequestBody.create(
                "{\"name\":\"airflow\",\"actions\":[\"result.put(\\\"routingGroup\\\", \\\"etl\\\")\"],\"condition\":\"true\"}",
                MediaType.get("application/json"));
        Request request = new Request.Builder()
                .url("http://localhost:%s/webapp/updateRoutingRules".formatted(routerPort))
                .post(body)
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(400);
            JsonNode result = OBJECT_MAPPER.readTree(response.body().string());
            assertThat(result.path("msg").asString()).isEqualTo("Routing rules engine is not enabled");
        }
    }

    @Test
    void testUpdateRoutingRulesWithExternalRules()
            throws IOException
    {
        RoutingRulesConfiguration routingRules = new RoutingRulesConfiguration();
        routingRules.setRulesEngineEnabled(true);
        routingRules.setRulesType(RulesType.EXTERNAL);
        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setRoutingRules(routingRules);
        GatewayWebAppResource resource = new GatewayWebAppResource(
                mock(GatewayBackendManager.class),
                mock(QueryHistoryManager.class),
                mock(BackendStateManager.class),
                mock(RoutingRulesManager.class),
                configuration);

        jakarta.ws.rs.core.Response response = resource.updateRoutingRules(
                new RoutingRule("airflow", null, null, List.of("result.put(\"routingGroup\", \"etl\")"), "true"));
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(((Result<?>) response.getEntity()).getMsg()).isEqualTo("Routing rules are managed by an external service");
    }

    @Test
    void testGetDistributionWithQueryHistoryOfUnknownBackend()
    {
        ProxyBackendConfiguration backend = new ProxyBackendConfiguration();
        backend.setName("trino-1");
        backend.setProxyTo("http://trino-1:8080");
        backend.setActive(true);
        GatewayBackendManager backendManager = mock(GatewayBackendManager.class);
        when(backendManager.getAllBackends()).thenReturn(List.of(backend));
        BackendStateManager backendStateManager = mock(BackendStateManager.class);
        when(backendStateManager.getBackendState(backend)).thenReturn(ClusterStats.builder("trino-1").trinoStatus(TrinoStatus.HEALTHY).build());
        // The second backend URL belongs to a backend that was removed, or whose URL changed
        QueryHistoryManager queryHistoryManager = mock(QueryHistoryManager.class);
        when(queryHistoryManager.findDistribution(anyLong())).thenReturn(List.of(
                lineChart("http://trino-1:8080", 3),
                lineChart("http://trino-old:8080", 2)));
        GatewayWebAppResource resource = new GatewayWebAppResource(
                backendManager,
                queryHistoryManager,
                backendStateManager,
                mock(RoutingRulesManager.class),
                new HaGatewayConfiguration());

        jakarta.ws.rs.core.Response response = resource.getDistribution(new QueryDistributionRequest(1));
        assertThat(response.getStatus()).isEqualTo(200);
        DistributionResponse distribution = (DistributionResponse) ((Result<?>) response.getEntity()).getData();
        assertThat(distribution.getLineChart()).containsOnlyKeys("trino-1", "http://trino-old:8080");
        assertThat(distribution.getDistributionChart())
                .extracting(DistributionResponse.DistributionChart::getName)
                .containsExactlyInAnyOrder("trino-1", "http://trino-old:8080");
        assertThat(distribution.getTotalQueryCount()).isEqualTo(5);
    }

    @Test
    void testGetDistributionUsesStoredNamesAndMatchesLegacyUrls()
    {
        ProxyBackendConfiguration trailingSlash = backend("slash", "http://slash:8080/");
        ProxyBackendConfiguration basePath = backend("path", "http://PATH:8080/trino");
        ProxyBackendConfiguration changed = backend("changed", "http://z-current:8080/trino");
        GatewayBackendManager backendManager = mock(GatewayBackendManager.class);
        when(backendManager.getAllBackends()).thenReturn(List.of(trailingSlash, basePath, changed));
        BackendStateManager backendStateManager = mock(BackendStateManager.class);
        when(backendStateManager.getBackendState(any())).thenReturn(ClusterStats.builder("backend").trinoStatus(TrinoStatus.HEALTHY).build());
        QueryHistoryManager queryHistoryManager = mock(QueryHistoryManager.class);
        when(queryHistoryManager.findDistribution(anyLong())).thenReturn(List.of(
                lineChart("http://slash:8080", null, 2),
                lineChart("http://path:8080", null, 3),
                lineChart("http://b-old:8080", "changed", 3, 120_000L),
                lineChart("http://a-old:8080", "changed", 5),
                lineChart("http://b-old:8080", "changed", 7),
                lineChart("http://a-old:8080", "changed", 4, 60_000L),
                lineChart("http://c-removed:8080", "removed", 23, 60_000L),
                lineChart("http://z-removed:8080", "removed", 11),
                lineChart("http://a-removed:8080", "removed", 17),
                lineChart("http://b-removed:8080", "removed", 19, 60_000L),
                lineChart("http://unknown:8080", null, 13),
                lineChart("http://path:8080", "stored", 29)));
        GatewayWebAppResource resource = new GatewayWebAppResource(
                backendManager,
                queryHistoryManager,
                backendStateManager,
                mock(RoutingRulesManager.class),
                new HaGatewayConfiguration());

        jakarta.ws.rs.core.Response response = resource.getDistribution(new QueryDistributionRequest(1));
        DistributionResponse distribution = (DistributionResponse) ((Result<?>) response.getEntity()).getData();
        assertThat(distribution.getLineChart()).containsOnlyKeys("slash", "path", "changed", "removed", "http://unknown:8080", "stored");
        assertThat(distribution.getLineChart().get("changed"))
                .extracting(DistributionResponse.LineChart::getEpochMillis).containsExactly(0L, 60_000L, 120_000L);
        assertThat(distribution.getLineChart().get("changed"))
                .extracting(DistributionResponse.LineChart::getQueryCount).containsExactly(12L, 4L, 3L);
        assertThat(distribution.getLineChart().get("changed"))
                .extracting(DistributionResponse.LineChart::getBackendUrl).containsOnly(changed.getProxyTo());
        assertThat(distribution.getLineChart().get("removed"))
                .extracting(DistributionResponse.LineChart::getEpochMillis).containsExactly(0L, 60_000L);
        assertThat(distribution.getLineChart().get("removed"))
                .extracting(DistributionResponse.LineChart::getQueryCount).containsExactly(28L, 42L);
        assertThat(distribution.getLineChart().get("removed"))
                .extracting(DistributionResponse.LineChart::getBackendUrl).containsExactly("http://a-removed:8080", "http://b-removed:8080");
        assertThat(distribution.getLineChart().get("stored"))
                .singleElement().satisfies(point -> {
                    assertThat(point.getName()).isEqualTo("stored");
                    assertThat(point.getQueryCount()).isEqualTo(29);
                });
        assertThat(distribution.getDistributionChart().stream().collect(java.util.stream.Collectors.toMap(
                DistributionResponse.DistributionChart::getName,
                DistributionResponse.DistributionChart::getBackendUrl)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "slash", trailingSlash.getProxyTo(),
                        "path", basePath.getProxyTo(),
                        "changed", changed.getProxyTo(),
                        "removed", "http://a-removed:8080",
                        "http://unknown:8080", "http://unknown:8080",
                        "stored", "http://path:8080"));
        assertThat(distribution.getDistributionChart().stream().collect(java.util.stream.Collectors.toMap(
                DistributionResponse.DistributionChart::getName,
                DistributionResponse.DistributionChart::getQueryCount)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "slash", 2L,
                        "path", 3L,
                        "changed", 19L,
                        "removed", 70L,
                        "http://unknown:8080", 13L,
                        "stored", 29L));
        assertThat(distribution.getTotalQueryCount()).isEqualTo(136);
    }

    @Test
    void testLegacyMatchingKeepsExactAndActivePrecedence()
    {
        ProxyBackendConfiguration exact = backend("exact", "http://shared:8080");
        exact.setActive(false);
        ProxyBackendConfiguration activePath = backend("active-path", "http://shared:8080/trino");
        ProxyBackendConfiguration inactivePath = backend("inactive-path", "http://other:8080/old");
        inactivePath.setActive(false);
        ProxyBackendConfiguration activeOtherPath = backend("active-other-path", "http://other:8080/new");
        ProxyBackendConfiguration malformed = backend("malformed", "BARE HOST");
        GatewayBackendManager backendManager = mock(GatewayBackendManager.class);
        when(backendManager.getAllBackends()).thenReturn(List.of(exact, activePath, inactivePath, activeOtherPath, malformed));
        BackendStateManager backendStateManager = mock(BackendStateManager.class);
        when(backendStateManager.getBackendState(any())).thenReturn(ClusterStats.builder("backend").trinoStatus(TrinoStatus.HEALTHY).build());
        QueryHistoryManager queryHistoryManager = mock(QueryHistoryManager.class);
        when(queryHistoryManager.findDistribution(anyLong())).thenReturn(List.of(
                lineChart("http://shared:8080", 1),
                lineChart("http://other:8080", 2),
                lineChart("bare host", 3)));
        GatewayWebAppResource resource = new GatewayWebAppResource(
                backendManager,
                queryHistoryManager,
                backendStateManager,
                mock(RoutingRulesManager.class),
                new HaGatewayConfiguration());

        DistributionResponse distribution = (DistributionResponse) ((Result<?>) resource.getDistribution(new QueryDistributionRequest(1)).getEntity()).getData();
        assertThat(distribution.getLineChart()).containsOnlyKeys("exact", "active-other-path", "malformed");
        assertThat(distribution.getTotalQueryCount()).isEqualTo(6);
    }

    private static ProxyBackendConfiguration backend(String name, String proxyTo)
    {
        ProxyBackendConfiguration backend = new ProxyBackendConfiguration();
        backend.setName(name);
        backend.setProxyTo(proxyTo);
        return backend;
    }

    private static DistributionResponse.LineChart lineChart(String backendUrl, long queryCount)
    {
        return lineChart(backendUrl, null, queryCount);
    }

    private static DistributionResponse.LineChart lineChart(String backendUrl, String name, long queryCount)
    {
        return lineChart(backendUrl, name, queryCount, 0L);
    }

    private static DistributionResponse.LineChart lineChart(String backendUrl, String name, long queryCount, long epochMillis)
    {
        DistributionResponse.LineChart lineChart = new DistributionResponse.LineChart();
        lineChart.setBackendUrl(backendUrl);
        lineChart.setName(name);
        lineChart.setQueryCount(queryCount);
        lineChart.setEpochMillis(epochMillis);
        return lineChart;
    }
}
