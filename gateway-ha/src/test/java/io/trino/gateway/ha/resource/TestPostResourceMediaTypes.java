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

import io.trino.gateway.ha.HaGatewayTestUtils;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.File;
import java.io.IOException;
import java.util.stream.Stream;

import static io.trino.gateway.ha.util.TestcontainersUtils.createPostgreSqlContainer;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@TestInstance(Lifecycle.PER_CLASS)
final class TestPostResourceMediaTypes
{
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    @Container
    private static final PostgreSQLContainer POSTGRESQL = createPostgreSqlContainer();
    private final OkHttpClient httpClient = new OkHttpClient();
    private final int routerPort = 24001 + (int) (Math.random() * 1000);

    private AutoCloseable gateway;

    @BeforeAll
    void setup()
            throws Exception
    {
        File configFile = HaGatewayTestUtils.buildGatewayConfig(
                POSTGRESQL, routerPort, "test-config-no-monitor-template.yml");
        gateway = HaGatewayTestUtils.startGateway(configFile);
        for (String name : new String[] {"activate", "deactivate", "update", "delete", "entity"}) {
            assertPost("/gateway/backend/modify/add", backend(name, "initial", name.equals("deactivate")), JSON, 200);
        }
    }

    @ParameterizedTest
    @MethodSource("postRequests")
    void testOnlyJsonMediaTypeAccepted(String path, String body)
            throws IOException
    {
        String backends = getBackends();
        for (String contentType : new String[] {"text/plain", "application/x-www-form-urlencoded"}) {
            MediaType mediaType = MediaType.get(contentType);
            assertPost(path, body, mediaType, 415);
            assertThat(getBackends()).isEqualTo(backends);

            assertPost(path, "", mediaType, 415);
            assertThat(getBackends()).isEqualTo(backends);
        }

        assertPost(path, body, JSON, 200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"activate", "deactivate"})
    void testBodylessRequestWithoutContentType(String action)
            throws IOException
    {
        String name = "no-content-type-" + action;
        assertPost("/gateway/backend/modify/add", backend(name, "adhoc", action.equals("deactivate")), JSON, 200);
        assertPost("/gateway/backend/%s/%s".formatted(action, name), "", null, 200);
    }

    private static Stream<Arguments> postRequests()
    {
        return Stream.of(
                Arguments.of("/gateway/backend/activate/activate", "{}"),
                Arguments.of("/gateway/backend/deactivate/deactivate", "{}"),
                Arguments.of("/gateway/backend/modify/add", backend("add")),
                Arguments.of("/gateway/backend/modify/update", backend("update")),
                Arguments.of("/gateway/backend/modify/delete", "delete"),
                Arguments.of("/entity?entityType=GATEWAY_BACKEND", backend("entity")));
    }

    private static String backend(String name)
    {
        return backend(name, "adhoc", true);
    }

    private static String backend(String name, String routingGroup, boolean active)
    {
        return """
               {"name":"%s","proxyTo":"http://localhost:9999","externalUrl":"http://localhost:9999","routingGroup":"%s","active":%s}
               """.formatted(name, routingGroup, active);
    }

    private void assertPost(String path, String body, MediaType mediaType, int expectedStatus)
            throws IOException
    {
        Request request = new Request.Builder()
                .url("http://localhost:%s%s".formatted(routerPort, path))
                .post(RequestBody.create(body, mediaType))
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code())
                    .as("POST %s with Content-Type %s and body '%s'", path, mediaType, body)
                    .isEqualTo(expectedStatus);
        }
    }

    private String getBackends()
            throws IOException
    {
        Request request = new Request.Builder()
                .url("http://localhost:%s/gateway/backend/all".formatted(routerPort))
                .get()
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            return response.body().string();
        }
    }

    @AfterAll
    void stopGateway()
            throws Exception
    {
        if (gateway != null) {
            gateway.close();
        }
    }
}
