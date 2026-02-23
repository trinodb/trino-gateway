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

import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.RoutingRulesConfiguration;
import io.trino.gateway.ha.config.RulesType;
import io.trino.gateway.ha.router.RoutingRulesManager;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

final class TestRoutingRulesResource
{
    @Test
    void testGetRoutingRulesWithExternalRules()
    {
        Response response = resource(true, RulesType.EXTERNAL).getRoutingRules();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getEntity()).isEqualTo(Map.of("message", "Routing rules are managed by an external service"));
    }

    @Test
    void testGetRoutingRulesWithRulesEngineDisabled()
    {
        Response response = resource(false, RulesType.FILE).getRoutingRules();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getEntity()).isEqualTo(Map.of("message", "Routing rules engine is not enabled"));
    }

    private static RoutingRulesResource resource(boolean rulesEngineEnabled, RulesType rulesType)
    {
        RoutingRulesConfiguration routingRules = new RoutingRulesConfiguration();
        routingRules.setRulesEngineEnabled(rulesEngineEnabled);
        routingRules.setRulesType(rulesType);
        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setRoutingRules(routingRules);
        return new RoutingRulesResource(mock(RoutingRulesManager.class), configuration);
    }
}
