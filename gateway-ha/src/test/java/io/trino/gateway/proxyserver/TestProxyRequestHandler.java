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

import com.google.common.collect.ImmutableListMultimap;
import io.airlift.http.client.HttpClient;
import io.trino.gateway.ha.HaGatewayLauncher;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.handler.schema.RoutingDestination;
import io.trino.gateway.ha.router.OAuth2RoutingStore;
import io.trino.gateway.ha.router.QueryHistoryManager;
import io.trino.gateway.ha.router.RoutingManager;
import io.trino.gateway.proxyserver.ProxyResponseHandler.ProxyResponse;
import jakarta.ws.rs.WebApplicationException;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.File;
import java.net.URI;
import java.util.Optional;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;

import static com.google.common.net.HttpHeaders.ACCEPT_ENCODING;
import static com.google.common.net.HttpHeaders.CONNECTION;
import static com.google.common.net.HttpHeaders.CONTENT_ENCODING;
import static com.google.common.net.HttpHeaders.CONTENT_LENGTH;
import static com.google.common.net.HttpHeaders.CONTENT_TYPE;
import static com.google.common.net.HttpHeaders.KEEP_ALIVE;
import static com.google.common.net.HttpHeaders.TRANSFER_ENCODING;
import static com.google.common.net.MediaType.JSON_UTF_8;
import static io.airlift.http.client.Request.Builder.prepareGet;
import static io.airlift.http.client.Request.Builder.preparePost;
import static io.airlift.http.client.StaticBodyGenerator.createStaticBodyGenerator;
import static io.trino.gateway.ha.HaGatewayTestUtils.buildGatewayConfig;
import static io.trino.gateway.ha.HaGatewayTestUtils.gzip;
import static io.trino.gateway.ha.HaGatewayTestUtils.prepareMockBackend;
import static io.trino.gateway.ha.HaGatewayTestUtils.setUpBackend;
import static io.trino.gateway.ha.handler.HttpUtils.V1_STATEMENT_PATH;
import static io.trino.gateway.ha.handler.ProxyUtils.SOURCE_HEADER;
import static io.trino.gateway.ha.router.RoutingGroupSelector.ROUTING_GROUP_HEADER;
import static io.trino.gateway.ha.util.TestcontainersUtils.createPostgreSqlContainer;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
@TestInstance(PER_CLASS)
final class TestProxyRequestHandler
{
    private final OkHttpClient httpClient = new OkHttpClient();
    private final MockWebServer mockTrinoServer = new MockWebServer();
    @Container
    private static final PostgreSQLContainer POSTGRESQL = createPostgreSqlContainer();

    private final int routerPort = 21001 + (int) (Math.random() * 1000);
    private final int customBackendPort = 21000 + (int) (Math.random() * 1000);

    private static final String OK = "OK";
    private static final int NOT_FOUND = 404;
    private static final MediaType MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static final String HEAD_ENDPOINT = "/v1/query";
    private static final String COMPRESSION_ENDPOINT = "/v1/custom/compression";
    private static final String RECEIVED_ACCEPT_ENCODING = "X-Received-Accept-Encoding";
    private static final String COMPRESSIBLE_BODY = "{\"data\": \"%s\"}".formatted("trino".repeat(1000));
    private static final String HEAD_CONTENT_LENGTH = "1234";
    private static final String HOP_BY_HOP_OPTION = "X-Hop-By-Hop";
    // zstd frame magic followed by byte sequences that are not valid UTF-8
    private static final byte[] BINARY_BODY = {(byte) 0x28, (byte) 0xB5, (byte) 0x2F, (byte) 0xFD, (byte) 0x00, (byte) 0xFF, (byte) 0x80, (byte) 0xC3, (byte) 0x28};
    private static final String SPOOLED_SEGMENT_ENDPOINT = "/v1/spooled/download/segment-1";
    // Larger than the 16 MiB default max response content length of the airlift HTTP client
    private static final String SPOOLED_SEGMENT = randomAscii(17 * 1024 * 1024);
    private static final String GZIP_SPOOLED_SEGMENT_ENDPOINT = "/v1/spooled/download/segment-gzip";
    private static final String MISSING_SPOOLED_SEGMENT_ENDPOINT = "/v1/spooled/download/segment-missing";
    private static final String MISSING_SEGMENT_BODY = "Segment not found";
    // A second Trino cluster on the same mock server, with a base path in proxyTo
    private static final String BASE_PATH = "/trino";
    private static final String BASE_PATH_ROUTING_GROUP = "base-path";
    private static final String BASE_PATH_SPOOLED_SEGMENT_ENDPOINT = "/v1/spooled/download/segment-base-path";
    private static final String SPOOLED_QUERY_ID = "20260828_100000_00001_abcde";
    private static final String BASE_PATH_QUERY_ID = "20260828_100000_00002_abcde";
    private static final String SPOOLED_NEXT_URI_PATH = V1_STATEMENT_PATH + "/executing/" + SPOOLED_QUERY_ID + "/x/1";
    private static final String SPOOLED_NEXT_URI_BODY =
            """
            {
              "id": "%s",
              "nextUri": "http://localhost/v1/statement/executing/%s/x/2",
              "data": {
                "encoding": "json+zstd",
                "segments": [
                  {
                    "type": "spooled",
                    "uri": "http://localhost/v1/spooled/download/token1",
                    "ackUri": "http://localhost/v1/spooled/ack/token1",
                    "metadata": {"rowOffset": 0, "rowsCount": 1, "segmentSize": 10}
                  }
                ]
              }
            }
            """.formatted(SPOOLED_QUERY_ID, SPOOLED_QUERY_ID);

    private final String customPutEndpoint = "/v1/custom"; // this is enabled in test-config-template.yml
    private final String customBinaryEndpoint = "/v1/custom/binary";
    private final String healthCheckEndpoint = "/v1/info";

    @BeforeAll
    void setup()
            throws Exception
    {
        prepareMockBackend(mockTrinoServer, customBackendPort, "default custom response");
        mockTrinoServer.setDispatcher(new Dispatcher()
        {
            @Override
            public MockResponse dispatch(RecordedRequest request)
            {
                if (request.getPath().equals(healthCheckEndpoint) || request.getPath().equals(BASE_PATH + healthCheckEndpoint)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setBody("{\"starting\": false}");
                }

                if (request.getMethod().equals("PUT") && request.getPath().equals(customPutEndpoint)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setBody(OK);
                }

                if (request.getMethod().equals("POST") && request.getPath().equals(BASE_PATH + V1_STATEMENT_PATH)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setBody(SPOOLED_NEXT_URI_BODY.replace(SPOOLED_QUERY_ID, BASE_PATH_QUERY_ID));
                }

                if (request.getMethod().equals("GET") && request.getPath().equals(customBinaryEndpoint)) {
                    // MockWebServer sets Content-Length from the body
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, "application/octet-stream")
                            .setHeader(KEEP_ALIVE, "timeout=5")
                            .setHeader(CONNECTION, HOP_BY_HOP_OPTION)
                            .setHeader(HOP_BY_HOP_OPTION, "1")
                            .setBody(new Buffer().write(BINARY_BODY));
                }

                if (request.getMethod().equals("GET") && request.getPath().equals(SPOOLED_NEXT_URI_PATH)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setBody(SPOOLED_NEXT_URI_BODY);
                }

                if (request.getMethod().equals("HEAD") && request.getPath().equals(HEAD_ENDPOINT)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setHeader(CONTENT_LENGTH, HEAD_CONTENT_LENGTH);
                }

                if (request.getPath().equals(COMPRESSION_ENDPOINT)) {
                    String acceptEncoding = request.getHeader(ACCEPT_ENCODING);
                    MockResponse response = new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, JSON_UTF_8)
                            .setHeader(RECEIVED_ACCEPT_ENCODING, String.valueOf(acceptEncoding));
                    if (acceptEncoding != null && acceptEncoding.contains("gzip")) {
                        return response.setHeader(CONTENT_ENCODING, "gzip").setBody(gzip(COMPRESSIBLE_BODY));
                    }
                    return response.setBody(COMPRESSIBLE_BODY);
                }

                if (request.getMethod().equals("GET") && (request.getPath().equals(SPOOLED_SEGMENT_ENDPOINT) || request.getPath().equals(BASE_PATH + BASE_PATH_SPOOLED_SEGMENT_ENDPOINT))) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, "application/octet-stream")
                            .setHeader(KEEP_ALIVE, "timeout=5")
                            .setHeader(CONNECTION, HOP_BY_HOP_OPTION)
                            .setHeader(HOP_BY_HOP_OPTION, "1")
                            .setBody(SPOOLED_SEGMENT);
                }

                if (request.getMethod().equals("HEAD") && request.getPath().equals(SPOOLED_SEGMENT_ENDPOINT)) {
                    return new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, "application/octet-stream")
                            .setHeader(CONTENT_LENGTH, SPOOLED_SEGMENT.length());
                }

                if (request.getPath().equals(GZIP_SPOOLED_SEGMENT_ENDPOINT)) {
                    String acceptEncoding = request.getHeader(ACCEPT_ENCODING);
                    MockResponse response = new MockResponse().setResponseCode(200)
                            .setHeader(CONTENT_TYPE, "application/octet-stream")
                            .setHeader(RECEIVED_ACCEPT_ENCODING, String.valueOf(acceptEncoding));
                    if (acceptEncoding != null && acceptEncoding.contains("gzip")) {
                        return response.setHeader(CONTENT_ENCODING, "gzip").setBody(gzip(COMPRESSIBLE_BODY));
                    }
                    return response.setBody(COMPRESSIBLE_BODY);
                }

                if (request.getPath().equals(MISSING_SPOOLED_SEGMENT_ENDPOINT)) {
                    return new MockResponse().setResponseCode(NOT_FOUND)
                            .setHeader(CONTENT_TYPE, "text/plain")
                            .setBody(MISSING_SEGMENT_BODY);
                }

                return new MockResponse().setResponseCode(NOT_FOUND);
            }
        });

        File testConfigFile = buildGatewayConfig(POSTGRESQL, routerPort, "test-config-template.yml");

        String[] args = {testConfigFile.getAbsolutePath()};
        HaGatewayLauncher.main(args);

        setUpBackend("custom", "http://localhost:" + customBackendPort, "externalUrl", true, "adhoc", routerPort);
        setUpBackend("custom-base-path", "http://localhost:" + customBackendPort + BASE_PATH, "externalUrl", true, BASE_PATH_ROUTING_GROUP, routerPort);
    }

    @AfterAll
    void cleanup()
            throws Exception
    {
        mockTrinoServer.shutdown();
    }

    @Test
    void testPutRequestHandler()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + customPutEndpoint;
        RequestBody requestBody = RequestBody.create("SELECT 1", MEDIA_TYPE);

        Request putRequest = new Request.Builder().url(url).put(requestBody).build();
        try (Response response = httpClient.newCall(putRequest).execute()) {
            assertThat(response.body()).isNotNull();
            assertThat(response.body().string()).isEqualTo(OK);
        }

        Request postRequest = new Request.Builder().url(url).post(requestBody).build();
        try (Response response = httpClient.newCall(postRequest).execute()) {
            assertThat(response.code()).isEqualTo(NOT_FOUND);
        }
    }

    @Test
    void testHeadRequestHandler()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + HEAD_ENDPOINT;

        Request headRequest = new Request.Builder().url(url).head().build();
        try (Response response = httpClient.newCall(headRequest).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Content-Type")).isEqualTo("application/json;charset=utf-8");
            // HEAD has no body, so the backend's Content-Length is the only size information
            assertThat(response.header(CONTENT_LENGTH)).isEqualTo(HEAD_CONTENT_LENGTH);
        }

        Request getRequest = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(getRequest).execute()) {
            assertThat(response.code()).isEqualTo(NOT_FOUND);
        }
    }

    @Test
    void testBackendResponseCompression()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + COMPRESSION_ENDPOINT;

        // The client asks for an uncompressed response, but Trino Gateway still requests gzip from the backend
        Request request = new Request.Builder().url(url).get().header(ACCEPT_ENCODING, "identity").build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header(RECEIVED_ACCEPT_ENCODING)).contains("gzip");
            assertThat(response.header(CONTENT_ENCODING)).isNull();
            assertThat(response.body()).isNotNull();
            assertThat(response.body().string()).isEqualTo(COMPRESSIBLE_BODY);
        }
    }

    @Test
    void testSpooledSegmentDownloadIsStreamedIntact()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + SPOOLED_SEGMENT_ENDPOINT;

        // Without an explicit Accept-Encoding, OkHttp asks for gzip and removes Content-Length after it decodes the body
        Request getRequest = new Request.Builder().url(url).get().header(ACCEPT_ENCODING, "identity").build();
        try (Response response = httpClient.newCall(getRequest).execute()) {
            assertThat(response.code()).isEqualTo(200);
            // The backend's Content-Length is kept, so the client can detect a short body
            assertThat(response.header(CONTENT_LENGTH)).isEqualTo(String.valueOf(SPOOLED_SEGMENT.length()));
            // Hop-by-hop headers of the backend connection, including those named in Connection, must not be forwarded
            assertThat(response.header(KEEP_ALIVE)).isNull();
            assertThat(response.header(HOP_BY_HOP_OPTION)).isNull();
            assertThat(response.body()).isNotNull();
            byte[] body = response.body().bytes();
            assertThat(body).hasSize(SPOOLED_SEGMENT.length());
            assertThat(crc32(body)).isEqualTo(crc32(SPOOLED_SEGMENT.getBytes(UTF_8)));
        }
    }

    @Test
    void testSpooledSegmentDownloadIsStreamedForBackendWithBasePath()
            throws Exception
    {
        // The backend URI is /trino/v1/spooled/..., so only a check on the client request path selects the streaming path.
        // The buffering path cannot return a segment larger than 16 MiB, and it drops Content-Length.
        String url = "http://localhost:" + routerPort + BASE_PATH_SPOOLED_SEGMENT_ENDPOINT;

        Request getRequest = new Request.Builder().url(url).get()
                .header(ACCEPT_ENCODING, "identity")
                .header(ROUTING_GROUP_HEADER, BASE_PATH_ROUTING_GROUP)
                .build();
        try (Response response = httpClient.newCall(getRequest).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header(CONTENT_LENGTH)).isEqualTo(String.valueOf(SPOOLED_SEGMENT.length()));
            assertThat(response.body()).isNotNull();
            byte[] body = response.body().bytes();
            assertThat(body).hasSize(SPOOLED_SEGMENT.length());
            assertThat(crc32(body)).isEqualTo(crc32(SPOOLED_SEGMENT.getBytes(UTF_8)));
        }
    }

    @Test
    void testClientResponseCompression()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + COMPRESSION_ENDPOINT;

        // Setting Accept-Encoding explicitly disables the transparent decompression of OkHttp
        Request request = new Request.Builder().url(url).get().header(ACCEPT_ENCODING, "gzip").build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header(CONTENT_ENCODING)).isEqualTo("gzip");
            assertThat(response.body()).isNotNull();
            try (GZIPInputStream inputStream = new GZIPInputStream(response.body().byteStream())) {
                assertThat(new String(inputStream.readAllBytes(), UTF_8)).isEqualTo(COMPRESSIBLE_BODY);
            }
        }
    }

    @Test
    void testBinaryBodyIsForwardedUnchanged()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + customBinaryEndpoint;

        Request getRequest = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(getRequest).execute()) {
            assertThat(response.code()).isEqualTo(200);
            // The gateway re-frames the body and sends it chunked, so the backend's Content-Length must not be forwarded
            assertThat(response.header(TRANSFER_ENCODING)).isEqualTo("chunked");
            assertThat(response.header(CONTENT_LENGTH)).isNull();
            // Hop-by-hop headers of the backend connection, including those named in Connection, must not be forwarded
            assertThat(response.header(KEEP_ALIVE)).isNull();
            assertThat(response.header(HOP_BY_HOP_OPTION)).isNull();
            assertThat(response.body()).isNotNull();
            assertThat(response.body().bytes()).isEqualTo(BINARY_BODY);
        }
    }

    @Test
    void testSpooledSegmentHeadKeepsContentLength()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + SPOOLED_SEGMENT_ENDPOINT;

        Request headRequest = new Request.Builder().url(url).head().build();
        try (Response response = httpClient.newCall(headRequest).execute()) {
            assertThat(response.code()).isEqualTo(200);
            // HEAD has no body, so the backend's Content-Length is the only size information
            assertThat(response.header(CONTENT_LENGTH)).isEqualTo(String.valueOf(SPOOLED_SEGMENT.length()));
        }
    }

    @Test
    void testSpooledSegmentClientCompression()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + SPOOLED_SEGMENT_ENDPOINT;

        // Setting Accept-Encoding explicitly disables the transparent decompression of OkHttp
        Request request = new Request.Builder().url(url).get().header(ACCEPT_ENCODING, "gzip").build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body()).isNotNull();
            // The gateway compresses the response again, so the backend's Content-Length must not be sent
            assertThat(response.header(CONTENT_ENCODING)).isEqualTo("gzip");
            assertThat(response.header(CONTENT_LENGTH)).isNull();
            byte[] body;
            try (GZIPInputStream inputStream = new GZIPInputStream(response.body().byteStream())) {
                body = inputStream.readAllBytes();
            }
            assertThat(body).hasSize(SPOOLED_SEGMENT.length());
            assertThat(crc32(body)).isEqualTo(crc32(SPOOLED_SEGMENT.getBytes(UTF_8)));
        }
    }

    @Test
    void testGzipSpooledSegmentIsDecoded()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + GZIP_SPOOLED_SEGMENT_ENDPOINT;

        // The backend sends a gzip body, which the proxy HTTP client decodes, so the backend's length does not apply
        Request request = new Request.Builder().url(url).get().header(ACCEPT_ENCODING, "identity").build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header(RECEIVED_ACCEPT_ENCODING)).contains("gzip");
            assertThat(response.header(CONTENT_ENCODING)).isNull();
            assertThat(response.body()).isNotNull();
            assertThat(response.body().string()).isEqualTo(COMPRESSIBLE_BODY);
        }
    }

    @Test
    void testSpooledSegmentErrorIsPassedThrough()
            throws Exception
    {
        String url = "http://localhost:" + routerPort + MISSING_SPOOLED_SEGMENT_ENDPOINT;

        Request request = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(NOT_FOUND);
            assertThat(response.body()).isNotNull();
            assertThat(response.body().string()).isEqualTo(MISSING_SEGMENT_BODY);
        }
    }

    @Test
    void testSpooledSegmentUrisRewrittenOnNextUriResponse()
            throws Exception
    {
        // Segments mostly appear on the responses to the GET nextUri requests, not on the response to the initial POST.
        // The query ID is unknown to the gateway, so the request is routed to the first active Trino cluster of the
        // default routing group, which is the "custom" Trino cluster.
        String url = "http://localhost:" + routerPort + SPOOLED_NEXT_URI_PATH;
        Request request = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body()).isNotNull();
            String body = response.body().string();
            String parameters = "?queryId=" + SPOOLED_QUERY_ID + "&spooledBackend=custom\"";
            assertThat(body).contains("http://localhost/v1/spooled/download/token1" + parameters);
            assertThat(body).contains("http://localhost/v1/spooled/ack/token1" + parameters);
            assertThat(body).contains("http://localhost/v1/statement/executing/" + SPOOLED_QUERY_ID + "/x/2\"");
        }
    }

    @Test
    void testBasePathStatementRecordsHistoryAndRewritesResponse()
            throws Exception
    {
        Request request = new Request.Builder()
                .url("http://localhost:" + routerPort + V1_STATEMENT_PATH)
                .header(ROUTING_GROUP_HEADER, BASE_PATH_ROUTING_GROUP)
                .post(RequestBody.create("SELECT 1", MEDIA_TYPE))
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.headers("Set-Cookie"))
                    .anySatisfy(cookie -> assertThat(cookie).contains("trinoClusterHost=localhost"));
            assertThat(response.body()).isNotNull();
            assertThat(response.body().string())
                    .contains("?queryId=" + BASE_PATH_QUERY_ID + "&spooledBackend=custom-base-path");
        }
        Jdbi jdbi = Jdbi.create(POSTGRESQL.getJdbcUrl(), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        var historyRow = jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT backend_url, backend_name FROM query_history WHERE query_id = :queryId")
                .bind("queryId", BASE_PATH_QUERY_ID)
                .mapToMap()
                .one());
        assertThat(historyRow)
                .containsEntry("backend_url", "http://localhost:" + customBackendPort)
                .containsEntry("backend_name", "custom-base-path");
    }

    @Test
    void testGetQueryDetailsFromRequest()
    {
        // A sample query longer than 200 characters to test against truncation.
        String longQuery =
                """
                SELECT
                    c.customer_name,
                    c.customer_region,
                    COUNT(o.order_id) AS total_orders,
                    SUM(o.order_value) AS total_revenue
                FROM
                    hive.sales_data.customers AS c
                JOIN
                    hive.sales_data.orders AS o
                        ON c.customer_id = o.customer_id
                WHERE
                o.order_date >= date '2023-01-01'""";

        io.airlift.http.client.Request request = preparePost()
                .setUri(URI.create("http://localhost:" + routerPort + V1_STATEMENT_PATH))
                .addHeader(SOURCE_HEADER, "trino-cli")
                .setBodyGenerator(createStaticBodyGenerator(longQuery, UTF_8))
                .build();

        Optional<String> username = Optional.of("test_user");

        QueryHistoryManager.QueryDetail queryDetail = ProxyRequestHandler.getQueryDetailsFromRequest(request, username);

        assertThat(queryDetail.getQueryText()).isEqualTo(longQuery).hasSizeGreaterThan(200);
        assertThat(queryDetail.getUser()).isEqualTo(username.get());
        assertThat(queryDetail.getSource()).isEqualTo("trino-cli");
        assertThat(queryDetail.getBackendUrl()).isEqualTo("http://localhost:" + routerPort);
    }

    @Test
    void testRedactUriForLog()
    {
        // The backend URI has the proxyTo base path before the OAuth2 path
        assertThat(ProxyRequestHandler.redactUriForLog(URI.create("https://coord-a:8443/trino/oauth2/token/11111111-2222-3333-4444-555555555555")))
                .isEqualTo("https://coord-a:8443/trino/oauth2/token/<redacted>");
        assertThat(ProxyRequestHandler.redactUriForLog(URI.create("https://coord-a:8443/v1/statement")))
                .isEqualTo("https://coord-a:8443/v1/statement");
    }

    @Test
    void testProxyFailureReturns503ForInactiveUnhealthyBackend()
    {
        RoutingDestination destination = destination();
        RoutingManager routingManager = mock(RoutingManager.class);
        when(routingManager.findInactiveUnhealthyBackendName("http://trino-a:8080")).thenReturn(Optional.of("trino-a"));

        assertThatThrownBy(() -> handler(routingManager)
                .handleProxyException(proxyRequest(destination), new ProxyException("connection refused"), destination))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> {
                    assertThat(e.getResponse().getStatus()).isEqualTo(503);
                    assertThat((String) e.getResponse().getEntity()).isEqualTo("Backend cluster trino-a is inactive and unreachable");
                });
    }

    @Test
    void testProxyFailureReturns502WhenNoInactiveBackend()
    {
        RoutingDestination destination = destination();
        RoutingManager routingManager = mock(RoutingManager.class);
        when(routingManager.findInactiveUnhealthyBackendName("http://trino-a:8080")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler(routingManager)
                .handleProxyException(proxyRequest(destination), new ProxyException("connection refused"), destination))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> {
                    assertThat(e.getResponse().getStatus()).isEqualTo(502);
                    assertThat((String) e.getResponse().getEntity()).isEqualTo("connection refused");
                });
    }

    @Test
    void testProxyFailureReturns502WhenBackendLookupFails()
    {
        RoutingDestination destination = destination();
        RoutingManager routingManager = mock(RoutingManager.class);
        when(routingManager.findInactiveUnhealthyBackendName("http://trino-a:8080")).thenThrow(new IllegalStateException("cache load failed"));

        assertThatThrownBy(() -> handler(routingManager)
                .handleProxyException(proxyRequest(destination), new ProxyException("connection refused"), destination))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> assertThat(e.getResponse().getStatus()).isEqualTo(502));
    }

    @Test
    void testQueryHistoryFailureDoesNotFailQuerySubmission()
    {
        RoutingDestination destination = destination();
        RoutingManager routingManager = mock(RoutingManager.class);
        QueryHistoryManager queryHistoryManager = mock(QueryHistoryManager.class);
        doThrow(new IllegalStateException("database unavailable")).when(queryHistoryManager).submitQueryDetail(any());

        io.airlift.http.client.Request request = preparePost()
                .setUri(destination.clusterUri())
                .setBodyGenerator(createStaticBodyGenerator("SELECT 1", UTF_8))
                .build();
        ProxyResponse response = new ProxyResponse(200, ImmutableListMultimap.of(), "{\"id\":\"20260101_000000_00000_abcde\"}".getBytes(UTF_8));

        ProxyResponse result = handler(routingManager, queryHistoryManager)
                .recordBackendForQueryId(request, response, Optional.of("test-user"), destination);

        assertThat(result).isSameAs(response);
        verify(queryHistoryManager).submitQueryDetail(any());
        verify(routingManager).setBackendForQueryId("20260101_000000_00000_abcde", "http://trino-a:8080");
    }

    private static RoutingDestination destination()
    {
        return new RoutingDestination("adhoc", "http://trino-a:8080", URI.create("http://trino-a:8080/v1/statement"), "http://trino-a:8080", "trino-a");
    }

    private static io.airlift.http.client.Request proxyRequest(RoutingDestination destination)
    {
        return prepareGet().setUri(destination.clusterUri()).build();
    }

    private static ProxyRequestHandler handler(RoutingManager routingManager)
    {
        return handler(routingManager, mock(QueryHistoryManager.class));
    }

    private static ProxyRequestHandler handler(RoutingManager routingManager, QueryHistoryManager queryHistoryManager)
    {
        return new ProxyRequestHandler(
                mock(HttpClient.class),
                routingManager,
                queryHistoryManager,
                mock(OAuth2RoutingStore.class),
                new HaGatewayConfiguration());
    }

    private static String randomAscii(int size)
    {
        Random random = new Random(42);
        StringBuilder builder = new StringBuilder(size);
        for (int i = 0; i < size; i++) {
            builder.append((char) ('a' + random.nextInt(26)));
        }
        return builder.toString();
    }

    private static long crc32(byte[] bytes)
    {
        CRC32 crc32 = new CRC32();
        crc32.update(bytes);
        return crc32.getValue();
    }
}
