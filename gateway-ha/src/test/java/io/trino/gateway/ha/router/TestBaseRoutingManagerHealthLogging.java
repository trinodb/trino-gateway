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
package io.trino.gateway.ha.router;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.trino.gateway.ha.clustermonitor.TrinoStatus;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.config.RoutingConfiguration;
import io.trino.gateway.ha.domain.TableData;
import io.trino.gateway.ha.domain.request.QueryHistoryRequest;
import io.trino.gateway.ha.domain.response.DistributionResponse;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;

final class TestBaseRoutingManagerHealthLogging
{
    @Test
    void testUpdateBackEndHealthLogsTransitionsAtInfoOrWarnAndSteadyStateAtDebug()
    {
        ProxyBackendConfiguration activeBackend = createBackend("cluster-a", true);
        ProxyBackendConfiguration inactiveBackend = createBackend("cluster-inactive", false);
        GatewayBackendManager backendManager = new StaticBackendManager(ImmutableMap.of(
                "cluster-a", activeBackend,
                "cluster-inactive", inactiveBackend));
        RoutingManager router = new StochasticRoutingManager(
                backendManager,
                new NoopQueryHistoryManager(),
                new RoutingConfiguration());

        Logger logger = Logger.getLogger(BaseRoutingManager.class.getName());
        Level previousLevel = logger.getLevel();
        boolean previousUseParentHandlers = logger.getUseParentHandlers();
        CapturingLogHandler handler = new CapturingLogHandler();
        logger.addHandler(handler);
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.FINE);
        try {
            router.updateBackEndHealth("cluster-a", TrinoStatus.HEALTHY);
            router.updateBackEndHealth("cluster-a", TrinoStatus.HEALTHY);
            router.updateBackEndHealth("cluster-a", TrinoStatus.PENDING);
            router.updateBackEndHealth("cluster-a", TrinoStatus.UNHEALTHY);
            router.updateBackEndHealth("cluster-a", TrinoStatus.UNHEALTHY);
            router.updateBackEndHealth("cluster-a", TrinoStatus.HEALTHY);
            router.updateBackEndHealth("cluster-unknown", TrinoStatus.UNHEALTHY);
            router.updateBackEndHealth("cluster-inactive", TrinoStatus.UNHEALTHY);
            router.updateBackEndHealth("cluster-inactive", TrinoStatus.UNKNOWN);
            router.updateBackEndHealth("cluster-inactive", TrinoStatus.HEALTHY);

            assertThat(handler.messages())
                    .containsExactly(
                            "INFO: Backend cluster-a initial health status: HEALTHY (active=true)",
                            "FINE: backend cluster-a isHealthy HEALTHY",
                            "INFO: Backend cluster-a health changed: HEALTHY -> PENDING (active=true)",
                            "WARNING: Backend cluster-a health degraded: PENDING -> UNHEALTHY (active=true)",
                            "FINE: backend cluster-a isHealthy UNHEALTHY",
                            "INFO: Backend cluster-a health recovered: UNHEALTHY -> HEALTHY (active=true)",
                            "WARNING: Backend cluster-unknown initial health status: UNHEALTHY (active=true)",
                            "INFO: Backend cluster-inactive initial health status: UNHEALTHY (active=false)",
                            "INFO: Backend cluster-inactive health changed: UNHEALTHY -> UNKNOWN (active=false)",
                            "INFO: Backend cluster-inactive health recovered: UNKNOWN -> HEALTHY (active=false)");
        }
        finally {
            logger.removeHandler(handler);
            logger.setUseParentHandlers(previousUseParentHandlers);
            logger.setLevel(previousLevel);
        }
    }

    private static ProxyBackendConfiguration createBackend(String name, boolean active)
    {
        ProxyBackendConfiguration backend = new ProxyBackendConfiguration();
        backend.setName(name);
        backend.setRoutingGroup("adhoc");
        backend.setActive(active);
        backend.setProxyTo("http://%s.example.com:8080".formatted(name));
        backend.setExternalUrl("https://%s.example.com".formatted(name));
        return backend;
    }

    private static final class CapturingLogHandler
            extends Handler
    {
        private final List<String> entries = new ArrayList<>();

        @Override
        public void publish(LogRecord record)
        {
            entries.add(record.getLevel() + ": " + record.getMessage());
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}

        List<String> messages()
        {
            return ImmutableList.copyOf(entries);
        }
    }

    private static final class StaticBackendManager
            implements GatewayBackendManager
    {
        private final Map<String, ProxyBackendConfiguration> backends;

        private StaticBackendManager(Map<String, ProxyBackendConfiguration> backends)
        {
            this.backends = backends;
        }

        @Override
        public List<ProxyBackendConfiguration> getAllBackends()
        {
            return ImmutableList.copyOf(backends.values());
        }

        @Override
        public List<ProxyBackendConfiguration> getAllActiveBackends()
        {
            return backends.values().stream()
                    .filter(ProxyBackendConfiguration::isActive)
                    .collect(toImmutableList());
        }

        @Override
        public List<ProxyBackendConfiguration> getActiveDefaultBackends()
        {
            return getAllActiveBackends();
        }

        @Override
        public List<ProxyBackendConfiguration> getActiveBackends(String routingGroup)
        {
            return getAllActiveBackends();
        }

        @Override
        public Optional<ProxyBackendConfiguration> getBackendByName(String name)
        {
            return Optional.ofNullable(backends.get(name));
        }

        @Override
        public ProxyBackendConfiguration addBackend(ProxyBackendConfiguration backend)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProxyBackendConfiguration updateBackend(ProxyBackendConfiguration backend)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deactivateBackend(String backendName)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void activateBackend(String backendName)
        {
            throw new UnsupportedOperationException();
        }
    }

    private static final class NoopQueryHistoryManager
            implements QueryHistoryManager
    {
        @Override
        public void submitQueryDetail(QueryDetail queryDetail) {}

        @Override
        public List<QueryDetail> fetchQueryHistory(Optional<String> user)
        {
            return ImmutableList.of();
        }

        @Override
        public String getBackendForQueryId(String queryId)
        {
            return null;
        }

        @Override
        public TableData<QueryDetail> findQueryHistory(QueryHistoryRequest query)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<DistributionResponse.LineChart> findDistribution(Long ts)
        {
            return ImmutableList.of();
        }
    }
}
