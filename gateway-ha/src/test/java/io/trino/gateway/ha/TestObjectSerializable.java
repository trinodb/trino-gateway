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
package io.trino.gateway.ha;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.airlift.json.JsonMapperProvider;
import io.trino.gateway.ha.clustermonitor.ServerInfo;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.domain.Result;
import io.trino.gateway.ha.domain.TableData;
import io.trino.gateway.ha.domain.request.QueryDistributionRequest;
import io.trino.gateway.ha.domain.request.QueryHistoryRequest;
import io.trino.gateway.ha.domain.request.RestLoginRequest;
import io.trino.gateway.ha.domain.response.BackendResponse;
import io.trino.gateway.ha.domain.response.DistributionResponse;
import io.trino.gateway.ha.resource.EntityEditorResource;
import io.trino.gateway.ha.router.QueryHistoryManager;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class TestObjectSerializable
{
    private final JsonMapper jsonMapper = new JsonMapperProvider().get();

    @Test
    void testQueryDetailBackendNameIsInternal()
    {
        QueryHistoryManager.QueryDetail detail = new QueryHistoryManager.QueryDetail();
        detail.setBackendUrl("http://trino:8080");
        detail.setBackendName("trino");
        assertThat(jsonMapper.writeValueAsString(detail)).doesNotContain("backendName");
    }

    @Test
    void testServerInfo()
    {
        assertThat(jsonMapper.writeValueAsString(new ServerInfo(true, "krphu")))
                .contains("starting", "coordinatorId");
    }

    @Test
    void testProxyBackendConfiguration()
    {
        ProxyBackendConfiguration proxyBackendConfiguration = new ProxyBackendConfiguration();
        proxyBackendConfiguration.setExternalUrl("http://localhost:8080");
        proxyBackendConfiguration.setActive(false);
        proxyBackendConfiguration.setRoutingGroup("batch-1");
        assertThat(jsonMapper.writeValueAsString(proxyBackendConfiguration))
                .contains(ImmutableList.of("externalUrl", "active", "routingGroup"));
    }

    @Test
    void testProxyBackendConfigurationWithNullActive()
    {
        // The REST endpoints read with the Airlift mapper, and the entity editor with its own mapper
        String json = "{\"name\": \"trino-1\", \"active\": null}";
        assertThat(jsonMapper.readValue(json, ProxyBackendConfiguration.class).isActive()).isFalse();
        assertThat(EntityEditorResource.OBJECT_MAPPER.readValue(json, ProxyBackendConfiguration.class).isActive()).isFalse();

        assertThat(jsonMapper.readValue("{\"name\": \"trino-1\"}", ProxyBackendConfiguration.class).isActive()).isTrue();
    }

    @Test
    void testResult()
    {
        assertThat(jsonMapper.writeValueAsString(Result.ok()))
                .contains(ImmutableList.of("code", "msg"));
        assertThat(jsonMapper.writeValueAsString(Result.ok("some_msg")))
                .contains(ImmutableList.of("code", "msg"));
        assertThat(jsonMapper.writeValueAsString(Result.ok(123)))
                .contains(ImmutableList.of("code", "msg", "data"));
    }

    @Test
    void testTableData()
    {
        TableData<String> tableData = new TableData<>(ImmutableList.of("t1", "t2"), 2);
        assertThat(jsonMapper.writeValueAsString(tableData))
                .contains(ImmutableList.of("total", "rows"));
    }

    @Test
    void testQueryDistributionRequest()
    {
        assertThat(jsonMapper.writeValueAsString(new QueryDistributionRequest(null)))
                .contains("\"latestHour\":1");
        assertThat(jsonMapper.writeValueAsString(new QueryDistributionRequest(3)))
                .contains("\"latestHour\":3");
    }

    @Test
    void testQueryHistoryRequest()
    {
        assertThat(jsonMapper.writeValueAsString(new QueryHistoryRequest(null, null, "user1", "url1", "query_id", "source")))
                .contains(ImmutableList.of("\"page\":1", "\"size\":10", "user", "externalUrl", "queryId", "source"));
        assertThat(jsonMapper.writeValueAsString(new QueryHistoryRequest(5, 6, "user1", "url1", "query_id", "source")))
                .contains(ImmutableList.of("\"page\":5", "\"size\":6", "user", "externalUrl", "queryId", "source"));
    }

    @Test
    void testRestLoginRequest()
    {
        assertThat(jsonMapper.writeValueAsString(new RestLoginRequest("user", "pass")))
                .contains(ImmutableList.of("username", "password"));
    }

    @Test
    void testBackendResponse()
    {
        BackendResponse backendResponse = new BackendResponse();
        backendResponse.setQueued(4);
        backendResponse.setRunning(5);
        backendResponse.setName("foo");
        backendResponse.setProxyTo("example.com");
        backendResponse.setActive(false);
        backendResponse.setRoutingGroup("batch-1");
        backendResponse.setExternalUrl("example.com");
        backendResponse.setStatus("HEALTHY");
        assertThat(jsonMapper.writeValueAsString(backendResponse))
                .contains(ImmutableList.of("queued", "running", "active", "routingGroup", "externalUrl", "name", "proxyTo", "status"));
    }

    @Test
    void testDistributionResponse()
    {
        DistributionResponse.LineChart lineChart = new DistributionResponse.LineChart();
        lineChart.setEpochMillis(1711974896630L);
        lineChart.setBackendUrl("example.com");
        lineChart.setName("name1");
        lineChart.setQueryCount(6L);
        DistributionResponse.DistributionChart distributionChart = new DistributionResponse.DistributionChart();
        distributionChart.setName("name2");
        distributionChart.setBackendUrl("example.com");
        distributionChart.setQueryCount(1L);
        DistributionResponse distributionResponse = new DistributionResponse();
        distributionResponse.setTotalBackendCount(5);
        distributionResponse.setOfflineBackendCount(3);
        distributionResponse.setOnlineBackendCount(2);
        distributionResponse.setLineChart(ImmutableMap.of("k1", ImmutableList.of(lineChart)));
        distributionResponse.setDistributionChart(List.of(distributionChart));
        distributionResponse.setTotalQueryCount(123L);
        distributionResponse.setAverageQueryCountSecond(5.0);
        distributionResponse.setAverageQueryCountMinute(10.0);
        distributionResponse.setStartTime("2024-04-01 12:34:56");
        assertThat(jsonMapper.writeValueAsString(distributionResponse))
                .contains(ImmutableList.of(
                        "totalBackendCount",    // DistributionResponse
                        "offlineBackendCount",
                        "onlineBackendCount",
                        "totalQueryCount",
                        "averageQueryCountMinute",
                        "averageQueryCountSecond",
                        "distributionChart",
                        "lineChart",
                        "startTime",
                        "epochMillis",       // LineChart
                        "backendUrl",
                        "queryCount",
                        "\"name\":\"name1\"",
                        "\"name\":\"name2\"",   // DistributionChart
                        "backendUrl",
                        "queryCount"));
    }
}
