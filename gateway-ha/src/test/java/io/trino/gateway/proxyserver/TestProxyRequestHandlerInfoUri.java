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
package io.trino.gateway.proxyserver;

import io.trino.gateway.ha.HaGatewayLauncher;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.trino.TrinoContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.File;

import static io.trino.gateway.ha.HaGatewayTestUtils.buildGatewayConfig;
import static io.trino.gateway.ha.HaGatewayTestUtils.setUpBackend;
import static io.trino.gateway.ha.util.TestcontainersUtils.createPostgreSqlContainer;
import static io.trino.gateway.ha.util.TestcontainersUtils.createTrinoContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;
import static org.testcontainers.utility.MountableFile.forClasspathResource;

/// The query page link of a real Trino cluster, version 483 or later, carries the query ID in its
/// query string after passing through the gateway.
@Testcontainers
@TestInstance(PER_CLASS)
final class TestProxyRequestHandlerInfoUri
{
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Container
    private static final TrinoContainer TRINO = createTrinoContainer()
            .withCopyFileToContainer(forClasspathResource("trino-config.properties"), "/etc/trino/config.properties");

    @Container
    private static final PostgreSQLContainer POSTGRESQL = createPostgreSqlContainer();

    private final OkHttpClient httpClient = new OkHttpClient();
    private final int routerPort = 23001 + (int) (Math.random() * 1000);

    @BeforeAll
    void setup()
            throws Exception
    {
        File testConfigFile = buildGatewayConfig(POSTGRESQL, routerPort, "test-config-template.yml");
        HaGatewayLauncher.main(new String[] {testConfigFile.getAbsolutePath()});
        setUpBackend("trino", "http://localhost:" + TRINO.getMappedPort(8080), "externalUrl", true, "adhoc", routerPort);
    }

    @Test
    void testInfoUriCarriesTheQueryId()
            throws Exception
    {
        Request request = new Request.Builder()
                .url("http://localhost:" + routerPort + "/v1/statement")
                .header("X-Trino-User", "test-user")
                .post(RequestBody.create("SELECT 1", MediaType.parse("text/plain")))
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            JsonNode queryResults = OBJECT_MAPPER.readTree(response.body().string());
            String queryId = queryResults.path("id").asString();

            assertThat(queryResults.path("infoUri").asString())
                    .endsWith("/ui/?queryId=" + queryId + "#/queries/" + queryId);
        }
    }
}
