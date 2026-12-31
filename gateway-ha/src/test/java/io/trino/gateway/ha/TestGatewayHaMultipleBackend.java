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

import com.google.common.collect.ImmutableMap;
import io.airlift.json.JsonCodec;
import io.trino.client.QueryResults;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.router.GatewayCookie;
import io.trino.gateway.ha.router.OAuth2GatewayCookie;
import okhttp3.Cookie;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.trino.TrinoContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static com.google.common.collect.MoreCollectors.onlyElement;
import static com.google.common.net.HttpHeaders.CONTENT_TYPE;
import static com.google.common.net.MediaType.JSON_UTF_8;
import static com.google.common.util.concurrent.Uninterruptibles.sleepUninterruptibly;
import static io.trino.gateway.ha.util.TestcontainersUtils.createPostgreSqlContainer;
import static io.trino.gateway.ha.util.TestcontainersUtils.createTrinoContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.utility.MountableFile.forClasspathResource;

@Testcontainers
@TestInstance(Lifecycle.PER_CLASS)
final class TestGatewayHaMultipleBackend
{
    public static final String CUSTOM_RESPONSE = "123";
    public static final String CUSTOM_PATH = "/v1/custom/extra";

    public static final String CUSTOM_LOGOUT = "/custom/logout"; // defined in src/test/resources/test-config-template.yml

    private static final MediaType MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    @Container
    private static final TrinoContainer ADHOC_TRINO = createTrinoContainer()
            .withCopyFileToContainer(forClasspathResource("trino-config.properties"), "/etc/trino/config.properties");

    @Container
    private static final TrinoContainer SCHEDULED_TRINO = createTrinoContainer()
            .withCopyFileToContainer(forClasspathResource("trino-config.properties"), "/etc/trino/config.properties");

    @Container
    private static final PostgreSQLContainer POSTGRESQL = createPostgreSqlContainer();

    public static String oauthInitiatePath = OAuth2GatewayCookie.OAUTH2_PATH;
    public static String oauthCallbackPath = oauthInitiatePath + "/callback";
    public static String oauthInitialResponse = "abc";
    public static String oauthCallbackResponse = "xyz";

    final int routerPort = 20000 + (int) (Math.random() * 1000);
    final int customBackendPort = 21000 + (int) (Math.random() * 1000);

    private final MockWebServer customBackend = new MockWebServer();

    private final OkHttpClient httpClient = new OkHttpClient();

    private AutoCloseable gateway;

    @BeforeAll
    void setup()
            throws Exception
    {
        int backend1Port = ADHOC_TRINO.getMappedPort(8080);
        int backend2Port = SCHEDULED_TRINO.getMappedPort(8080);

        HaGatewayTestUtils.prepareMockBackend(customBackend, customBackendPort, "default custom response");
        customBackend.setDispatcher(new Dispatcher()
        {
            @Override
            public MockResponse dispatch(RecordedRequest request)
            {
                Map<String, String> pathResponse = ImmutableMap.of(
                        oauthInitiatePath, oauthInitialResponse,
                        oauthCallbackPath, oauthCallbackResponse,
                        CUSTOM_PATH, CUSTOM_RESPONSE,
                        CUSTOM_LOGOUT, "");
                if (pathResponse.containsKey(request.getPath())) {
                    return new MockResponse().setResponseCode(200).setBody(pathResponse.get(request.getPath()));
                }
                if (request.getPath().equals("/v1/info")) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setBody("{\"starting\": false}");
                }
                return new MockResponse().setResponseCode(404);
            }
        });

        File testConfigFile =
                HaGatewayTestUtils.buildGatewayConfig(POSTGRESQL, routerPort, "test-config-template.yml");

        // Start Gateway
        gateway = HaGatewayTestUtils.startGateway(testConfigFile);
        // Now populate the backend
        HaGatewayTestUtils.setUpBackend(
                "trino1", "http://localhost:" + backend1Port, "externalUrl", true, "adhoc", routerPort);
        HaGatewayTestUtils.setUpBackend(
                "trino2",
                "http://localhost:" + backend2Port,
                "externalUrl",
                true,
                "scheduled",
                routerPort);
        HaGatewayTestUtils.setUpBackend(
                "custom",
                "http://localhost:" + customBackendPort,
                "externalUrl",
                true,
                "custom",
                routerPort);
    }

    @Test
    void testCustomPath()
            throws Exception
    {
        RequestBody requestBody = RequestBody.create("abc", MEDIA_TYPE);
        Request request1 =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + CUSTOM_PATH)
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "custom")
                        .build();
        Response response1 = httpClient.newCall(request1).execute();
        assertThat(response1.body().string()).isEqualTo(CUSTOM_RESPONSE);

        Request request2 =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/invalid")
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "custom")
                        .build();
        assertThat(statusCode(httpClient, request2)).isEqualTo(404);
    }

    @Test
    void testQueryDeliveryToMultipleRoutingGroups()
            throws Exception
    {
        // Default request should be routed to adhoc backend
        RequestBody requestBody = RequestBody.create("SELECT 1", MEDIA_TYPE);
        Request request1 =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/v1/statement")
                        .addHeader("X-Trino-User", "test")
                        .post(requestBody)
                        .build();
        Response response1 = httpClient.newCall(request1).execute();
        assertThat(response1.body().string()).contains("http://localhost:" + routerPort);
        // When X-Trino-Routing-Group is set in header, query should be routed to cluster under the
        // routing group
        Request request4 =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/v1/statement")
                        .addHeader("X-Trino-User", "test")
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "scheduled")
                        .build();
        Response response4 = httpClient.newCall(request4).execute();
        assertThat(response4.body().string()).contains("http://localhost:" + routerPort);
    }

    @Test
    void testTrinoClusterHostCookie()
            throws Exception
    {
        RequestBody requestBody = RequestBody.create("SELECT 1", MEDIA_TYPE);

        // When X-Trino-Routing-Group is set in header, query should be routed to cluster under the routing group
        Request requestWithoutCookie =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/v1/statement")
                        .addHeader("X-Trino-User", "test")
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "scheduled")
                        .build();
        Response responseWithoutCookie = httpClient.newCall(requestWithoutCookie).execute();
        assertThat(responseWithoutCookie.body().string()).contains("http://localhost:" + routerPort);
        List<Cookie> cookies = Cookie.parseAll(responseWithoutCookie.request().url(), responseWithoutCookie.headers());
        Cookie clusterHostCookie = cookies.stream().filter(c -> c.name().equals("trinoClusterHost")).collect(onlyElement());
        assertThat(clusterHostCookie.value()).isEqualTo("localhost");

        // test with sending the request which includes trinoClusterHost in the cookie
        // when X-Trino-Routing-Group is set in header, query should be routed to cluster under the routing group
        Request requestWithCookie =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/v1/statement")
                        .addHeader("X-Trino-User", "test")
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "scheduled")
                        .addHeader("Cookie", "trinoClientHost=foo.example.com")
                        .build();
        Response responseWithCookie = httpClient.newCall(requestWithCookie).execute();
        assertThat(responseWithCookie.body().string()).contains("http://localhost:" + routerPort);
        List<Cookie> overridenCookies = Cookie.parseAll(responseWithCookie.request().url(), responseWithCookie.headers());
        Cookie overridenClusterHostCookie = overridenCookies.stream().filter(c -> c.name().equals("trinoClusterHost")).collect(onlyElement());
        assertThat(overridenClusterHostCookie.value()).isEqualTo("localhost");
    }

    @Test
    void testDeleteQueryId()
            throws IOException
    {
        RequestBody requestBody = RequestBody.create("SELECT 1", MEDIA_TYPE);
        Request request =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + "/v1/statement")
                        .addHeader("X-Trino-User", "test")
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "scheduled")
                        .build();
        Response response = httpClient.newCall(request).execute();
        JsonCodec<QueryResults> responseCodec = JsonCodec.jsonCodec(QueryResults.class);
        QueryResults queryResults = responseCodec.fromJson(response.body().string());

        Request deleteRequest = new Request.Builder()
                .url(queryResults.getNextUri().toURL())
                .delete()
                .build();
        assertThat(statusCode(httpClient, deleteRequest)).isBetween(200, 204);
    }

    @Test
    void testBackendConfiguration()
            throws Exception
    {
        Request request = new Request.Builder()
                .url("http://localhost:" + routerPort + "/entity/GATEWAY_BACKEND")
                .method("GET", null)
                .build();
        Response response = httpClient.newCall(request).execute();

        final ObjectMapper objectMapper = new ObjectMapper();
        ProxyBackendConfiguration[] backendConfiguration =
                objectMapper.readValue(response.body().string(), ProxyBackendConfiguration[].class);

        assertThat(backendConfiguration).isNotNull();
        assertThat(backendConfiguration).hasSize(3);
        assertThat(backendConfiguration[0].isActive()).isTrue();
        assertThat(backendConfiguration[1].isActive()).isTrue();
        assertThat(backendConfiguration[2].isActive()).isTrue();
        // Backends are returned ordered by name, so custom, then trino1, then trino2
        assertThat(backendConfiguration[0].getRoutingGroup()).isEqualTo("custom");
        assertThat(backendConfiguration[1].getRoutingGroup()).isEqualTo("adhoc");
        assertThat(backendConfiguration[2].getRoutingGroup()).isEqualTo("scheduled");
        assertThat(backendConfiguration[0].getExternalUrl()).isEqualTo("externalUrl");
        assertThat(backendConfiguration[1].getExternalUrl()).isEqualTo("externalUrl");
        assertThat(backendConfiguration[2].getExternalUrl()).isEqualTo("externalUrl");
    }

    @Test
    void testCookieBasedRouting()
            throws IOException
    {
        // This simulates the Trino oauth handshake
        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
        String oauthInitiateBody = "anything";
        RequestBody requestBody = RequestBody.create(oauthInitiateBody, MEDIA_TYPE);

        Request initiateRequest =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + oauthInitiatePath)
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "custom")
                        .build();
        String setCookie;
        try (Response initiateResponse = httpClient.newCall(initiateRequest).execute()) {
            setCookie = initiateResponse.header("set-cookie");
        }
        assertThat(setCookie).isNotEmpty();

        Request callbackRequest =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + oauthCallbackPath)
                        .post(requestBody)
                        .addHeader("Cookie", setCookie)
                        .build();
        Response callbackResponse = httpClient.newCall(callbackRequest).execute();
        assertThat(callbackResponse.body().string()).isEqualTo(oauthCallbackResponse);

        Request logoutRequest =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + CUSTOM_LOGOUT)
                        .post(requestBody)
                        .addHeader("Cookie", setCookie)
                        .build();
        List<Cookie> cookies = executeForCookies(httpClient, logoutRequest);
        Optional<Cookie> cookie = cookies.stream().filter(c -> c.name().equals(OAuth2GatewayCookie.NAME)).findAny();
        assertThat(cookie).isNotEmpty();
        assertThat(cookie.orElseThrow().value()).isEqualTo("delete");
        // expires-at has been deprecated in favor of max-age. However, okhttp3 does not expose a max-age property,
        // but instead sets expires-at to Long.MIN_VALUE when max-age is set to 0
        // https://github.com/square/okhttp/blob/577d621585f7525d3e98a9161bc26d2965686538/okhttp/src/main/kotlin/okhttp3/Cookie.kt#L673
        assertThat(cookie.orElseThrow().expiresAt()).isEqualTo(Long.MIN_VALUE);
    }

    @Test
    void testCookieSigning()
            throws IOException
    {
        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
        String oauthInitiateBody = "anything";
        RequestBody requestBody = RequestBody.create(oauthInitiateBody, MEDIA_TYPE);

        Request initiateRequest =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + oauthInitiatePath)
                        .post(requestBody)
                        .addHeader("X-Trino-Routing-Group", "custom")
                        .build();
        List<Cookie> cookies = executeForCookies(httpClient, initiateRequest);
        Optional<Cookie> cookie = cookies.stream().filter(c -> c.name().equals(OAuth2GatewayCookie.NAME)).findAny();
        assertThat(cookie).isNotEmpty();

        GatewayCookie gatewayCookie = GatewayCookie.CODEC.fromJson(Base64.getUrlDecoder().decode(cookie.orElseThrow().value()));
        assertThat(gatewayCookie.getSignature()).isNotEmpty();

        // Tamper with values. This will cause the cookie to be ignored because its values will not match the signature,
        // causing the request will be routed to the adhoc backend
        gatewayCookie.setTs(gatewayCookie.getTs() + 1000);
        jakarta.servlet.http.Cookie tamperedCookie = gatewayCookie.toCookie();
        Request callbackRequest =
                new Request.Builder()
                        .url("http://localhost:" + routerPort + oauthCallbackPath)
                        .post(requestBody)
                        .addHeader("Cookie", "%s=%s".formatted(tamperedCookie.getName(), tamperedCookie.getValue()))
                        .build();
        assertThat(statusCode(httpClient, callbackRequest)).isEqualTo(500);
    }

    @Test
    void testHealthCheckEndpoints()
            throws IOException
    {
        Request livenessCheck = new Request.Builder()
                        .url("http://localhost:" + routerPort + "/trino-gateway/livez")
                        .build();
        assertThat(statusCode(httpClient, livenessCheck)).isEqualTo(200);

        Request readinessCheck = new Request.Builder()
                .url("http://localhost:" + routerPort + "/trino-gateway/readyz")
                .build();
        for (int i = 0; i < 100; i++) {
            if (statusCode(httpClient, readinessCheck) == 200) {
                return;
            }
            sleepUninterruptibly(100, TimeUnit.MILLISECONDS);
        }
        throw new IllegalStateException("Trino Gateway health check failed");
    }

    @Test
    void testClusterStatsJMX()
            throws Exception
    {
        Request request = new Request.Builder()
                .url("http://localhost:" + routerPort + "/metrics")
                .get()
                .build();
        Response response = httpClient.newCall(request).execute();
        String body = response.body().string();
        assertThat(body).contains("trino1_TrinoStatusHealthy");
        assertThat(body).contains("trino2_TrinoStatusHealthy");
    }

    private static int statusCode(OkHttpClient client, Request request)
            throws IOException
    {
        try (Response response = client.newCall(request).execute()) {
            return response.code();
        }
    }

    private static List<Cookie> executeForCookies(OkHttpClient client, Request request)
            throws IOException
    {
        try (Response response = client.newCall(request).execute()) {
            return Cookie.parseAll(response.request().url(), response.headers());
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
