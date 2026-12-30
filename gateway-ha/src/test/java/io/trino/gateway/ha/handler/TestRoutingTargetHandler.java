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
package io.trino.gateway.ha.handler;

import com.google.common.collect.ImmutableMap;
import io.airlift.http.client.HttpClient;
import io.airlift.units.Duration;
import io.trino.gateway.ha.config.GatewayCookieConfiguration;
import io.trino.gateway.ha.config.GatewayCookieConfigurationPropertiesProvider;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.config.RequestAnalyzerConfig;
import io.trino.gateway.ha.config.RulesExternalConfiguration;
import io.trino.gateway.ha.handler.schema.RoutingTargetResponse;
import io.trino.gateway.ha.router.GatewayCookie;
import io.trino.gateway.ha.router.NoHealthyBackendException;
import io.trino.gateway.ha.router.OAuth2RoutingStore;
import io.trino.gateway.ha.router.RoutingGroupSelector;
import io.trino.gateway.ha.router.RoutingManager;
import io.trino.gateway.ha.router.TrinoQueryProperties;
import io.trino.gateway.ha.router.schema.ExternalRouterResponse;
import io.trino.gateway.ha.router.schema.RoutingSelectorResponse;
import io.trino.gateway.proxyserver.MultiReadHttpServletRequest;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.trino.gateway.ha.handler.HttpUtils.TRINO_QUERY_PROPERTIES;
import static io.trino.gateway.ha.handler.HttpUtils.USER_HEADER;
import static io.trino.gateway.ha.handler.HttpUtils.V1_STATEMENT_PATH;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MINUTES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TestRoutingTargetHandler
{
    private RoutingManager routingManager;
    private HttpClient httpClient;
    private HttpServletRequest request;

    private RoutingTargetHandler handler;
    private HaGatewayConfiguration config;

    static HaGatewayConfiguration provideGatewayConfiguration()
    {
        HaGatewayConfiguration config = new HaGatewayConfiguration();
        config.setRequestAnalyzerConfig(new RequestAnalyzerConfig());

        config.getRouting().setDefaultRoutingGroup("default-group");

        // Configure excluded headers
        RulesExternalConfiguration rulesExternalConfig = new RulesExternalConfiguration();
        rulesExternalConfig.setExcludeHeaders(List.of("Authorization", "Cookie"));
        rulesExternalConfig.setUrlPath("http://localhost:8080/api/routing");
        config.getRoutingRules().setRulesExternalConfiguration(rulesExternalConfig);

        // Initialize cookie configuration
        GatewayCookieConfiguration cookieConfig = new GatewayCookieConfiguration();
        cookieConfig.setEnabled(false); // Disable cookies for testing
        GatewayCookieConfigurationPropertiesProvider.getInstance().initialize(cookieConfig);

        return config;
    }

    private HttpServletRequest prepareMockRequest()
    {
        HttpServletRequest mockRequest = Mockito.mock(HttpServletRequest.class);
        when(mockRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(mockRequest.getHeader(USER_HEADER)).thenReturn("test-user");

        // Set up header names enumeration
        List<String> headerNames = List.of(
                USER_HEADER,
                "Authorization",
                "Cookie");
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(headerNames));

        // Set up individual header values
        when(mockRequest.getHeader("Authorization")).thenReturn("secret-token");
        when(mockRequest.getHeader("Cookie")).thenReturn("session-id");

        // Set up header values enumeration for each header
        when(mockRequest.getHeaders(USER_HEADER)).thenReturn(Collections.enumeration(List.of("test-user")));
        when(mockRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(List.of("secret-token")));
        when(mockRequest.getHeaders("Cookie")).thenReturn(Collections.enumeration(List.of("session-id")));

        return mockRequest;
    }

    private static HttpServletRequest prepareCaseInsensitiveMockRequest(Map<String, String> headers)
    {
        // Servlet containers keep the header name casing sent by the client but look up headers case-insensitively
        HttpServletRequest mockRequest = Mockito.mock(HttpServletRequest.class);
        when(mockRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(mockRequest.getHeaderNames()).thenAnswer(_ -> Collections.enumeration(headers.keySet()));
        when(mockRequest.getHeader(anyString())).thenAnswer(invocation -> {
            List<String> values = headerValues(headers, invocation.getArgument(0));
            return values.isEmpty() ? null : values.getFirst();
        });
        when(mockRequest.getHeaders(anyString())).thenAnswer(invocation -> Collections.enumeration(headerValues(headers, invocation.getArgument(0))));
        return mockRequest;
    }

    private static List<String> headerValues(Map<String, String> headers, String name)
    {
        return headers.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .toList();
    }

    // Collects the values that would be forwarded to the backend, the same way ProxyRequestHandler copies headers
    private static List<String> forwardedHeaderValues(HttpServletRequest request, String name)
    {
        return Collections.list(request.getHeaderNames()).stream()
                .filter(headerName -> headerName.equalsIgnoreCase(name))
                .flatMap(headerName -> Collections.list(request.getHeaders(headerName)).stream())
                .toList();
    }

    @BeforeAll
    void setUp()
    {
        config = provideGatewayConfiguration();
        httpClient = Mockito.mock(HttpClient.class);
        routingManager = Mockito.mock(RoutingManager.class);
        request = prepareMockRequest();

        // Initialize the handler with the configuration
        handler = new RoutingTargetHandler(
                routingManager,
                Mockito.mock(OAuth2RoutingStore.class),
                RoutingGroupSelector.byRoutingExternal(httpClient, config.getRoutingRules().getRulesExternalConfiguration(), config.getRequestAnalyzerConfig()),
                config);
    }

    @BeforeEach
    void resetMocks()
    {
        Mockito.reset(routingManager);
        when(routingManager.provideBackendConfiguration(any(), any())).thenReturn(new ProxyBackendConfiguration());
        config.getRoutingRules().getRulesExternalConfiguration().setPropagateErrors(false);
    }

    @Test
    void testSpooledRequestRoutedByBackendParameterWithoutQueryHistory()
    {
        String backendUrl = "https://trino-b.example.com";
        ProxyBackendConfiguration backend = new ProxyBackendConfiguration();
        backend.setName("trino-b");
        backend.setProxyTo(backendUrl);
        when(routingManager.findBackendByName("trino-b")).thenReturn(Optional.of(backend));

        HttpServletRequest spooledRequest = prepareSpooledMockRequest(
                "queryId=20260828_100000_00001_abcde&spooledBackend=trino-b");

        RoutingTargetResponse response = handler.resolveRouting(spooledRequest);
        assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
        // Routing must not read the query history, where the query can be missing or expired
        verify(routingManager, never()).findBackendForQueryId(any());
        verify(routingManager, never()).findBackendConfiguration(any());
    }

    @Test
    void testSpooledBackendParameterMustMatchConfiguredBackend()
    {
        when(routingManager.findBackendByName("unknown")).thenReturn(Optional.empty());
        String queryId = "20260828_100000_00001_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn("https://trino-a.example.com");

        HttpServletRequest spooledRequest = prepareSpooledMockRequest(
                "queryId=" + queryId + "&spooledBackend=unknown");

        // unknown backend parameter is ignored and routing falls back to the queryId lookup
        RoutingTargetResponse response = handler.resolveRouting(spooledRequest);
        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-a.example.com");
    }

    @Test
    void testSpooledBackendParameterReadOnlyFromQueryString()
    {
        String queryId = "20260828_100000_00001_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn("https://trino-a.example.com");

        // getParameter also returns parameters of a form-encoded body, which must not select the Trino cluster
        HttpServletRequest spooledRequest = prepareSpooledMockRequest("queryId=" + queryId);
        when(spooledRequest.getParameter("spooledBackend")).thenReturn("trino-b");

        RoutingTargetResponse response = handler.resolveRouting(spooledRequest);
        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-a.example.com");
        verify(routingManager, never()).findBackendByName(any());
    }

    @Test
    void testSpooledBackendLookupFailureFallsBackToQueryId()
    {
        when(routingManager.findBackendByName("trino-b")).thenThrow(new RuntimeException("Failed to load backends from database to cache"));
        String queryId = "20260828_100000_00001_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn("https://trino-a.example.com");

        HttpServletRequest spooledRequest = prepareSpooledMockRequest(
                "queryId=" + queryId + "&spooledBackend=trino-b");

        // A database failure must not fail the request, since the query ID still routes it
        RoutingTargetResponse response = handler.resolveRouting(spooledRequest);
        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-a.example.com");
    }

    private static HttpServletRequest prepareSpooledMockRequest(String queryString)
    {
        HttpServletRequest mockRequest = Mockito.mock(HttpServletRequest.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        when(mockRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(mockRequest.getRequestURI()).thenReturn("/v1/spooled/download/token1");
        when(mockRequest.getQueryString()).thenReturn(queryString);
        return mockRequest;
    }

    @Test
    void testBasicHeaderModification()
            throws Exception
    {
        // Setup routing group selector response
        Map<String, String> modifiedHeaders = ImmutableMap.of(
                "X-Original-Header", "new-value",
                "X-New-Header", "new-value");
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                modifiedHeaders);
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingTargetResponse response = handler.resolveRouting(request);

        // Verify
        assertThat(response.modifiedRequest().getHeader("X-Original-Header"))
                .isEqualTo("new-value");
        assertThat(response.modifiedRequest().getHeader("X-New-Header"))
                .isEqualTo("new-value");
    }

    @Test
    void testExcludedHeaders()
            throws Exception
    {
        // Setup routing group selector response
        Map<String, String> modifiedHeaders = ImmutableMap.of(
                "Authorization", "new-token",
                "Cookie", "new-session");
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                modifiedHeaders);
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingTargetResponse response = handler.resolveRouting(request);

        // Verify sensitive headers are not modified
        assertThat(response.modifiedRequest().getHeader("Authorization"))
                .isEqualTo("secret-token");
        assertThat(response.modifiedRequest().getHeader("Cookie"))
                .isEqualTo("session-id");
    }

    @Test
    void testHeaderModificationIgnoresCase()
            throws Exception
    {
        assertHeaderReplaced("X-Trino-Source", "x-trino-source");
        assertHeaderReplaced("x-trino-source", "X-Trino-Source");
    }

    private void assertHeaderReplaced(String clientHeaderName, String routerHeaderName)
            throws Exception
    {
        HttpServletRequest caseInsensitiveRequest = prepareCaseInsensitiveMockRequest(ImmutableMap.of(
                USER_HEADER, "test-user",
                clientHeaderName, "client-value"));
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                ImmutableMap.of(routerHeaderName, "router-value"));
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse response = handler.resolveRouting(caseInsensitiveRequest);

        assertThat(response.modifiedRequest().getHeader("X-Trino-Source"))
                .isEqualTo("router-value");
        assertThat(forwardedHeaderValues(response.modifiedRequest(), "X-Trino-Source"))
                .containsExactly("router-value");
    }

    @Test
    void testExcludedHeadersIgnoreCase()
            throws Exception
    {
        HttpServletRequest caseInsensitiveRequest = prepareCaseInsensitiveMockRequest(ImmutableMap.of(
                USER_HEADER, "test-user",
                "Authorization", "secret-token"));
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                ImmutableMap.of(
                        "authorization", "new-token",
                        "X-New-Header", "new-value"));
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse response = handler.resolveRouting(caseInsensitiveRequest);

        assertThat(forwardedHeaderValues(response.modifiedRequest(), "Authorization"))
                .containsExactly("secret-token");
        assertThat(response.modifiedRequest().getHeader("X-New-Header"))
                .isEqualTo("new-value");
    }

    @Test
    void testNoHeaderModification()
            throws Exception
    {
        // Setup routing group selector response with no header modifications
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingTargetResponse response = handler.resolveRouting(request);

        // Verify original headers are preserved
        assertThat(response.modifiedRequest().getHeader("X-Original-Header"))
                .isNull();
    }

    @Test
    void testEmptyHeader()
            throws Exception
    {
        // Setup routing group selector response
        Map<String, String> modifiedHeaders = ImmutableMap.of(
                "X-Empty-Header", "",
                "X-New-Header", "new-value");
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                List.of(),
                modifiedHeaders);
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingTargetResponse response = handler.resolveRouting(request);

        // Verify
        assertThat(response.modifiedRequest().getHeader("X-Empty-Header"))
                .isEmpty();
        assertThat(response.modifiedRequest().getHeader("X-New-Header"))
                .isEqualTo("new-value");
    }

    @Test
    void testEmptyRoutingGroup()
            throws Exception
    {
        // Setup routing group selector response with empty routing group
        Map<String, String> modifiedHeaders = ImmutableMap.of(
                "X-Empty-Group-Header", "should-be-set");
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "",
                List.of(),
                modifiedHeaders);
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingTargetResponse response = handler.resolveRouting(request);

        // Verify that when no routing group header is set, we default to "adhoc"
        assertThat(response.routingDestination().routingGroup()).isEqualTo("default-group");
        assertThat(response.modifiedRequest().getHeader("X-Empty-Group-Header"))
                .isEqualTo("should-be-set");
    }

    @Test
    void testResponsePropertiesNull()
    {
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(null, null, ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("default-group");
    }

    @Test
    void testResponseGroupSetResponseErrorsNull()
    {
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group", null, ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("test-group");
    }

    @Test
    void testPropagateErrorsFalseResponseGroupNullResponseErrorsSet()
    {
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(null, List.of("some-error"), ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("default-group");
    }

    @Test
    void testPropagateErrorsFalseResponseGroupAndErrorsSet()
    {
        ExternalRouterResponse mockResponse = new ExternalRouterResponse("test-group", List.of("some-error"), ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("test-group");
    }

    @Test
    void testPropagateErrorsTrueResponseGroupNullResponseErrorsSet()
    {
        RoutingTargetHandler handler = createHandlerWithPropagateErrorsTrue();

        config.getRoutingRules().getRulesExternalConfiguration().setPropagateErrors(true);
        ExternalRouterResponse mockResponse = new ExternalRouterResponse(null, List.of("some-error"), ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        assertThatThrownBy(() -> handler.resolveRouting(request))
                .isInstanceOf(WebApplicationException.class);
    }

    @Test
    void testPropagateErrorsTrueResponseGroupAndErrorsSet()
    {
        RoutingTargetHandler handler = createHandlerWithPropagateErrorsTrue();

        ExternalRouterResponse response = new ExternalRouterResponse("test-group", List.of("some-error"), ImmutableMap.of());
        when(httpClient.execute(any(), any())).thenReturn(response);

        assertThatThrownBy(() -> handler.resolveRouting(request))
                .isInstanceOf(WebApplicationException.class);
    }

    @Test // regression test for https://github.com/trinodb/trino-gateway/issues/920
    void testResolveRoutingWithKnownQueryIdAndFailingFallback()
    {
        // Simulate a request to /ui/query.html?queryId where the query ID is known
        // but the fallback routing (getRoutingTargetResponse) would fail because
        // there are no backends for the resolved routing group.
        // This tests that the eagerly-evaluated fallback does not throw when
        // previousCluster is present.
        String queryId = "20240101_000000_00001_aaaaa";
        String backendUrl = "https://trino-backend.example.com";

        HttpServletRequest uiRequest = Mockito.mock(HttpServletRequest.class);
        when(uiRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(uiRequest.getRequestURI()).thenReturn("/ui/query.html");
        when(uiRequest.getQueryString()).thenReturn(queryId);

        // Query ID is known — cache returns the backend
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(backendUrl);

        // Fallback routing would throw (no backends for the routing group)
        when(routingManager.provideBackendConfiguration(any(), any()))
                .thenThrow(new IllegalStateException("Number of active backends found zero"));

        RoutingTargetResponse response = handler.resolveRouting(uiRequest);
        assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
    }

    @Test
    void testKillQueryUsesClusterConfiguration()
            throws IOException
    {
        String queryId = "20240101_000000_00001_aaaaa";
        String backendUrl = "http://trino-etl.internal:8080";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(backendUrl);
        when(routingManager.findBackendConfiguration(backendUrl)).thenReturn(Optional.of(clusterConfiguration(backendUrl)));

        RoutingTargetResponse response = handler.resolveRouting(killQueryRequest(queryId));
        assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
        assertThat(response.routingDestination().routingGroup()).isEqualTo("etl");
        assertThat(response.routingDestination().externalUrl()).isEqualTo("https://trino-etl.example.com");
    }

    @Test
    void testKillQueryForRemovedCluster()
            throws IOException
    {
        String queryId = "20240101_000000_00001_aaaaa";
        String backendUrl = "http://trino-removed.internal:8080";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(backendUrl);

        RoutingTargetResponse response = handler.resolveRouting(killQueryRequest(queryId));
        assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
        assertThat(response.routingDestination().routingGroup()).isEqualTo("default-group");
        assertThat(response.routingDestination().externalUrl()).isEqualTo(backendUrl);
    }

    @Test
    void testKnownQueryIdWithoutStatementSubmissionSkipsClusterConfiguration()
    {
        String queryId = "20240101_000000_00001_aaaaa";
        String backendUrl = "http://trino-etl.internal:8080";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(backendUrl);

        RoutingTargetResponse response = handler.resolveRouting(queryIdRequest(queryId));
        assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
        verify(routingManager, never()).findBackendConfiguration(anyString());
    }

    @Test
    void testCookieStatementSubmissionUsesClusterConfiguration()
            throws IOException
    {
        String backendUrl = "http://trino-etl.internal:8080";
        when(routingManager.findBackendConfiguration(backendUrl)).thenReturn(Optional.of(clusterConfiguration(backendUrl)));
        GatewayCookieConfiguration cookieConfig = new GatewayCookieConfiguration();
        cookieConfig.setEnabled(true);
        cookieConfig.setCookieSigningSecret("test-secret");
        GatewayCookieConfigurationPropertiesProvider.getInstance().initialize(cookieConfig);
        try {
            RoutingTargetHandler cookieHandler = new RoutingTargetHandler(routingManager, Mockito.mock(OAuth2RoutingStore.class), Mockito.mock(RoutingGroupSelector.class), config);
            Cookie cookie = new GatewayCookie("test", "payload", backendUrl, List.of(V1_STATEMENT_PATH), List.of(), new Duration(1, MINUTES), 1).toCookie();
            HttpServletRequest statementRequest = statementRequest("SELECT 1");
            when(statementRequest.getCookies()).thenReturn(new Cookie[] {cookie});

            RoutingTargetResponse response = cookieHandler.resolveRouting(statementRequest);
            assertThat(response.routingDestination().clusterHost()).isEqualTo(backendUrl);
            assertThat(response.routingDestination().routingGroup()).isEqualTo("etl");
            assertThat(response.routingDestination().externalUrl()).isEqualTo("https://trino-etl.example.com");
        }
        finally {
            GatewayCookieConfigurationPropertiesProvider.getInstance().initialize(new GatewayCookieConfiguration());
        }
    }

    private static ProxyBackendConfiguration clusterConfiguration(String proxyTo)
    {
        ProxyBackendConfiguration configuration = new ProxyBackendConfiguration();
        configuration.setProxyTo(proxyTo);
        configuration.setRoutingGroup("etl");
        configuration.setExternalUrl("https://trino-etl.example.com");
        return configuration;
    }

    private static HttpServletRequest killQueryRequest(String queryId)
            throws IOException
    {
        HttpServletRequest request = statementRequest("CALL system.runtime.kill_query(query_id => '%s')".formatted(queryId));
        TrinoQueryProperties properties = Mockito.mock(TrinoQueryProperties.class);
        when(properties.getQueryId()).thenReturn(Optional.of(queryId));
        when(request.getAttribute(TRINO_QUERY_PROPERTIES)).thenReturn(properties);
        return request;
    }

    private static HttpServletRequest statementRequest(String query)
            throws IOException
    {
        ByteArrayInputStream body = new ByteArrayInputStream(query.getBytes(UTF_8));
        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(HttpMethod.POST);
        when(request.getRequestURI()).thenReturn(V1_STATEMENT_PATH);
        when(request.getInputStream()).thenReturn(new ServletInputStream()
        {
            @Override
            public boolean isFinished()
            {
                return body.available() == 0;
            }

            @Override
            public boolean isReady()
            {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {}

            @Override
            public int read()
            {
                return body.read();
            }
        });
        return request;
    }

    private static HttpServletRequest queryIdRequest(String queryId)
    {
        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(HttpMethod.GET);
        when(request.getRequestURI()).thenReturn("/v1/query/" + queryId);
        return request;
    }

    @Test
    void testUnmatchedRequestRejectedWhenUnmatchedFallbackDisabled()
    {
        HaGatewayConfiguration gatewayConfig = provideGatewayConfiguration();
        gatewayConfig.getRouting().setUnmatchedRequestFallbackEnabled(false);
        RoutingTargetHandler handler = createHandler(gatewayConfig);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        assertThatThrownBy(() -> handler.resolveRouting(prepareStatementSubmission()))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> assertThat(e.getResponse().getStatus()).isEqualTo(400));
        verify(routingManager, never()).provideBackendConfiguration(any(), any());
    }

    @Test
    void testUnmatchedNonQueryRequestRoutedWhenUnmatchedFallbackDisabled()
    {
        HaGatewayConfiguration gatewayConfig = provideGatewayConfiguration();
        gatewayConfig.getRouting().setUnmatchedRequestFallbackEnabled(false);
        RoutingTargetHandler handler = createHandler(gatewayConfig);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        for (String path : List.of("/ui/", "/oauth2/callback", "/v1/info")) {
            HttpServletRequest nonQueryRequest = Mockito.mock(HttpServletRequest.class);
            when(nonQueryRequest.getMethod()).thenReturn(HttpMethod.GET);
            when(nonQueryRequest.getRequestURI()).thenReturn(path);

            RoutingTargetResponse result = handler.resolveRouting(nonQueryRequest);

            assertThat(result.routingDestination().routingGroup()).as(path).isEqualTo("default-group");
        }
    }

    @Test
    void testMatchedRequestRoutedWhenUnmatchedFallbackDisabled()
    {
        HaGatewayConfiguration gatewayConfig = provideGatewayConfiguration();
        gatewayConfig.getRouting().setUnmatchedRequestFallbackEnabled(false);
        RoutingTargetHandler handler = createHandler(gatewayConfig);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse("test-group", List.of(), ImmutableMap.of()));

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("test-group");
    }

    @Test
    void testUnmatchedRequestUsesDefaultGroupWhenOnlyUnavailableGroupFallbackDisabled()
    {
        HaGatewayConfiguration gatewayConfig = provideGatewayConfiguration();
        gatewayConfig.getRouting().setUnavailableGroupFallbackEnabled(false);
        RoutingTargetHandler handler = createHandler(gatewayConfig);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        RoutingTargetResponse result = handler.resolveRouting(request);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("default-group");
    }

    @Test
    void testNoHealthyBackendReturnsServiceUnavailable()
    {
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse("test-group", List.of(), ImmutableMap.of()));
        when(routingManager.provideBackendConfiguration(any(), any())).thenThrow(new NoHealthyBackendException("No healthy backend"));

        assertThatThrownBy(() -> handler.resolveRouting(request))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> assertThat(e.getResponse().getStatus()).isEqualTo(503));
    }

    @Test
    void testRejectReasonRejectsStatementSubmissionEvenWithRoutingGroup()
    {
        RoutingTargetHandler handler = createHandler(_ -> new RoutingSelectorResponse("test-group", ImmutableMap.of(), "Queries from etl-bot are paused"));

        assertThatThrownBy(() -> handler.resolveRouting(prepareStatementSubmission()))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> {
                    assertThat(e.getResponse().getStatus()).isEqualTo(400);
                    assertThat(e.getResponse().getEntity()).isEqualTo("Queries from etl-bot are paused");
                });
        verify(routingManager, never()).provideBackendConfiguration(any(), any());
    }

    @Test
    void testRejectReasonIgnoredForNonSubmissionRequest()
    {
        RoutingTargetHandler handler = createHandler(_ -> new RoutingSelectorResponse("test-group", ImmutableMap.of(), "Queries from etl-bot are paused"));

        HttpServletRequest infoRequest = Mockito.mock(HttpServletRequest.class);
        when(infoRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(infoRequest.getRequestURI()).thenReturn("/v1/info");

        RoutingTargetResponse result = handler.resolveRouting(infoRequest);

        assertThat(result.routingDestination().routingGroup()).isEqualTo("test-group");
    }

    private static HttpServletRequest prepareStatementSubmission()
    {
        HttpServletRequest mockRequest = Mockito.mock(HttpServletRequest.class);
        when(mockRequest.getMethod()).thenReturn(HttpMethod.POST);
        when(mockRequest.getRequestURI()).thenReturn("/v1/statement");
        return new MultiReadHttpServletRequest(mockRequest, "SELECT 1");
    }

    private RoutingTargetHandler createHandler(HaGatewayConfiguration gatewayConfig)
    {
        return new RoutingTargetHandler(
                routingManager,
                Mockito.mock(OAuth2RoutingStore.class),
                RoutingGroupSelector.byRoutingExternal(httpClient, gatewayConfig.getRoutingRules().getRulesExternalConfiguration(), gatewayConfig.getRequestAnalyzerConfig()),
                gatewayConfig);
    }

    private RoutingTargetHandler createHandler(RoutingGroupSelector routingGroupSelector)
    {
        return new RoutingTargetHandler(routingManager, Mockito.mock(OAuth2RoutingStore.class), routingGroupSelector, config);
    }

    @Test // regression test for https://github.com/trinodb/trino-gateway/issues/943
    void testResolveRoutingForExistingQueryWithNoActiveBackendsReturnsNotFound()
    {
        // A request that polls an already-submitted query (query id present) whose owning cluster
        // has been deactivated for graceful shutdown, and whose sticky lookup can no longer locate
        // the backend. This must not fall through to the new-query active-backend selection; it
        // should resolve to a clean 404 Not Found instead.
        String queryId = "20240101_000000_00002_bbbbb";

        HttpServletRequest uiRequest = Mockito.mock(HttpServletRequest.class);
        when(uiRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(uiRequest.getRequestURI()).thenReturn("/ui/query.html");
        when(uiRequest.getQueryString()).thenReturn(queryId);

        // Sticky lookup cannot locate the backend for the query id.
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(null);

        assertThatThrownBy(() -> handler.resolveRouting(uiRequest))
                .isInstanceOf(WebApplicationException.class)
                .satisfies(thrown -> assertThat(((WebApplicationException) thrown).getResponse().getStatus())
                        .isEqualTo(Response.Status.NOT_FOUND.getStatusCode()));
    }

    @Test // regression test for https://github.com/trinodb/trino-gateway/issues/943
    void testPollForExistingQueryWithNoActiveBackendsReturnsNotFound()
    {
        String queryId = "20240101_000000_00012_lllll";

        HttpServletRequest pollRequest = Mockito.mock(HttpServletRequest.class);
        when(pollRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(pollRequest.getRequestURI()).thenReturn("/v1/statement/executing/" + queryId + "/y0123456789/1");

        when(routingManager.findBackendForQueryId(queryId)).thenReturn(null);

        assertThatThrownBy(() -> handler.resolveRouting(pollRequest))
                .isInstanceOf(WebApplicationException.class)
                .satisfies(thrown -> assertThat(((WebApplicationException) thrown).getResponse().getStatus())
                        .isEqualTo(Response.Status.NOT_FOUND.getStatusCode()));
    }

    @Test
    void testKillQueryForUnknownQueryIdIsRoutedAsNewStatement()
    {
        String queryId = "20240101_000000_00009_iiiii";
        HttpServletRequest mockRequest = Mockito.mock(HttpServletRequest.class);
        when(mockRequest.getMethod()).thenReturn(HttpMethod.POST);
        when(mockRequest.getRequestURI()).thenReturn("/v1/statement");
        TrinoQueryProperties queryProperties = Mockito.mock(TrinoQueryProperties.class);
        when(queryProperties.getQueryId()).thenReturn(Optional.of(queryId));
        when(mockRequest.getAttribute(TRINO_QUERY_PROPERTIES)).thenReturn(queryProperties);
        HttpServletRequest killRequest = new MultiReadHttpServletRequest(
                mockRequest, "CALL system.runtime.kill_query(query_id => '" + queryId + "')");

        when(routingManager.findBackendForQueryId(queryId)).thenReturn(null);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        handler.resolveRouting(killRequest);

        verify(routingManager).provideBackendConfiguration(any(), any());
    }

    @Test
    void testUiRequestFollowsTheQueryIdOfItsPage()
    {
        String queryId = "20261210_232744_00012_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn("https://trino-a.example.com");

        RoutingTargetResponse response = handler.resolveRouting(uiRequest("/ui/api/cluster", "https://gateway.example.com/ui/?queryId=" + queryId, null));

        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-a.example.com");
        assertThat(response.routingDestination().clusterUri()).hasToString("https://trino-a.example.com/ui/api/cluster");
    }

    @Test
    void testUiPageWithQueryIdParameterIsRoutedToTheQuery()
    {
        // The rewritten query page link of Trino 483 and later
        String queryId = "20261210_232744_00012_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn("https://trino-a.example.com");

        RoutingTargetResponse response = handler.resolveRouting(uiRequest("/ui/", null, "queryId=" + queryId));

        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-a.example.com");
    }

    @Test
    void testQueryIdInUrlTakesPrecedenceOverPageQueryId()
    {
        String pageQueryId = "20261210_232744_00012_abcde";
        String urlQueryId = "20261210_232800_00013_fghij";
        when(routingManager.findBackendForQueryId(urlQueryId)).thenReturn("https://trino-b.example.com");

        RoutingTargetResponse response = handler.resolveRouting(uiRequest("/ui/api/query/" + urlQueryId, "https://gateway.example.com/ui/?queryId=" + pageQueryId, null));

        assertThat(response.routingDestination().clusterHost()).isEqualTo("https://trino-b.example.com");
        verify(routingManager, never()).findBackendForQueryId(pageQueryId);
    }

    @Test
    void testPageQueryIdWithoutTrinoClusterRoutesAsBefore()
    {
        // Unlike a query ID in the URL, a query ID from the page does not lead to 404 Not Found
        String queryId = "20261210_232744_00012_abcde";
        when(routingManager.findBackendForQueryId(queryId)).thenReturn(null);
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        RoutingTargetResponse response = handler.resolveRouting(uiRequest("/ui/api/cluster", "https://gateway.example.com/ui/?queryId=" + queryId, null));

        assertThat(response.routingDestination().routingGroup()).isEqualTo("default-group");
    }

    @Test
    void testPageQueryIdIsIgnoredOutsideWebUi()
    {
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        handler.resolveRouting(uiRequest("/v1/info", "https://gateway.example.com/ui/?queryId=20261210_232744_00012_abcde", null));

        verify(routingManager, never()).findBackendForQueryId(any());
    }

    @Test
    void testUiRequestWithoutPageQueryIdRoutesAsBefore()
    {
        when(httpClient.execute(any(), any())).thenReturn(new ExternalRouterResponse(null, List.of(), ImmutableMap.of()));

        RoutingTargetResponse response = handler.resolveRouting(uiRequest("/ui/api/cluster", "https://gateway.example.com/ui/", null));

        assertThat(response.routingDestination().routingGroup()).isEqualTo("default-group");
        verify(routingManager, never()).findBackendForQueryId(any());
    }

    private static HttpServletRequest uiRequest(String path, String referer, String queryString)
    {
        HttpServletRequest uiRequest = Mockito.mock(HttpServletRequest.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        when(uiRequest.getMethod()).thenReturn(HttpMethod.GET);
        when(uiRequest.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(uiRequest.getRequestURI()).thenReturn(path);
        when(uiRequest.getQueryString()).thenReturn(queryString);
        when(uiRequest.getHeader("Referer")).thenReturn(referer);
        return uiRequest;
    }

    private RoutingTargetHandler createHandlerWithPropagateErrorsTrue()
    {
        config.getRoutingRules().getRulesExternalConfiguration().setPropagateErrors(true);
        return new RoutingTargetHandler(
                routingManager,
                Mockito.mock(OAuth2RoutingStore.class),
                RoutingGroupSelector.byRoutingExternal(httpClient, config.getRoutingRules().getRulesExternalConfiguration(), config.getRequestAnalyzerConfig()),
                config);
    }
}
