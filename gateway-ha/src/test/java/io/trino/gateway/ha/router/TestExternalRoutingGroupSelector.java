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
import com.google.common.collect.Multimap;
import io.airlift.http.client.HeaderName;
import io.airlift.http.client.HttpClient;
import io.airlift.http.client.HttpClientConfig;
import io.airlift.http.client.JsonBodyGenerator;
import io.airlift.http.client.JsonResponseHandler;
import io.airlift.http.client.Request;
import io.airlift.http.client.jetty.JettyHttpClient;
import io.airlift.json.JsonCodec;
import io.trino.gateway.ha.config.RequestAnalyzerConfig;
import io.trino.gateway.ha.config.RulesExternalConfiguration;
import io.trino.gateway.ha.router.schema.ExternalRouterResponse;
import io.trino.gateway.ha.router.schema.RoutingGroupExternalBody;
import io.trino.gateway.ha.router.schema.RoutingSelectorResponse;
import io.trino.gateway.ha.util.QueryRequestMock;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.WebApplicationException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;

import static io.airlift.http.client.HeaderNames.CONTENT_TYPE;
import static io.airlift.http.client.JsonResponseHandler.createJsonResponseHandler;
import static io.airlift.http.client.Request.Builder.preparePost;
import static io.airlift.json.JsonCodec.jsonCodec;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_QUERY_PROPERTIES;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_REQUEST_USER;
import static io.trino.gateway.ha.router.RoutingGroupSelector.ROUTING_GROUP_HEADER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class TestExternalRoutingGroupSelector
{
    RequestAnalyzerConfig requestAnalyzerConfig = new RequestAnalyzerConfig();
    private HttpClient httpClient;
    private static final JsonResponseHandler<ExternalRouterResponse> ROUTING_GROUP_REST_API_JSON_RESPONSE_HANDLER =
            createJsonResponseHandler(jsonCodec(ExternalRouterResponse.class));

    @BeforeAll
    void initialize()
            throws Exception
    {
        requestAnalyzerConfig.setAnalyzeRequest(true);
        httpClient = Mockito.mock(HttpClient.class);
    }

    static RulesExternalConfiguration provideRoutingRuleExternalConfig()
    {
        RulesExternalConfiguration restConfig = new RulesExternalConfiguration();
        restConfig.setUrlPath("http://localhost:8080/api/public/gateway_rules");
        restConfig.setExcludeHeaders(List.of("Authorization"));
        return restConfig;
    }

    @Test
    void testByRoutingRulesExternalEngine()
            throws Exception
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        HttpServletRequest mockRequest = prepareMockRequest();

        // Create a mock response
        ExternalRouterResponse mockResponse = new ExternalRouterResponse("test-group", null, ImmutableMap.of());

        // Create ArgumentCaptor
        ArgumentCaptor<Request> requestCaptor = ArgumentCaptor.forClass(Request.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<JsonResponseHandler<ExternalRouterResponse>> handlerCaptor = ArgumentCaptor.forClass(JsonResponseHandler.class);

        // Mock the behavior of httpClient.execute
        when(httpClient.execute(requestCaptor.capture(), handlerCaptor.capture())).thenReturn(mockResponse);

        // Create a request body generator
        RoutingGroupExternalBody requestBody = createRequestBody(mockRequest);
        JsonBodyGenerator<RoutingGroupExternalBody> requestBodyGenerator = JsonBodyGenerator.jsonBodyGenerator(JsonCodec.jsonCodec(RoutingGroupExternalBody.class), requestBody);

        // Create a request
        Request request = preparePost()
                .addHeader(CONTENT_TYPE, "application/json; charset=utf-8")
                .setUri(new URI(rulesExternalConfiguration.getUrlPath()))  // Replace with actual URI
                .setBodyGenerator(requestBodyGenerator)
                .build();

        // Execute the request
        ExternalRouterResponse response = httpClient.execute(request, ROUTING_GROUP_REST_API_JSON_RESPONSE_HANDLER);

        // Verify the response
        assertThat(response.routingGroup())
                .isEqualTo("test-group");

        // Verify that the execute method was called with the correct parameters
        verify(httpClient, times(1)).execute(any(Request.class), eq(ROUTING_GROUP_REST_API_JSON_RESPONSE_HANDLER));

        // Verify the captured arguments if needed
        assertThat(request.getUri()).isEqualTo(requestCaptor.getValue().getUri());
        assertThat(ROUTING_GROUP_REST_API_JSON_RESPONSE_HANDLER).isEqualTo(handlerCaptor.getValue());
    }

    @Test
    void testFallbackToHeaderOnApiFailure()
            throws IOException
    {
        // Mock this specific test an HTTP request
        HttpClient httpClient = mock(HttpClient.class);

        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        RoutingGroupSelector routingGroupSelector =
                RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);
        when(mockRequest.getHeader(ROUTING_GROUP_HEADER)).thenReturn("default-group-api-failure");

        // Simulate failure
        when(httpClient.execute(any(), any())).thenThrow(new RuntimeException("Simulated failure"));

        // Mock the behavior of httpClient.execute
        String routingGroup = routingGroupSelector.findRoutingDestination(mockRequest).routingGroup();

        // Fallback expected
        assertThat(routingGroup).isEqualTo("default-group-api-failure");
    }

    @Test
    void testNullUri()
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setUrlPath(null);

        // Assert that a RuntimeException is thrown with message
        assertThatThrownBy(() -> RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Invalid URL provided, using routing group header as default.");
    }

    @Test
    void testExcludeHeader()
            throws IllegalAccessException, NoSuchMethodException, InvocationTargetException
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setExcludeHeaders(List.of("test-exclude-header"));

        RoutingGroupSelector routingGroupSelector =
                RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);

        // Mock headers to be read by mockRequest
        HttpServletRequest mockRequest = mock(HttpServletRequest.class);
        List<String> customHeaderNames = List.of("test-exclude-header", "not-excluded-header");
        List<String> customExcludeHeaderValues = List.of("test-excludeHeader-value");
        List<String> customValidHeaderValues = List.of("not-excludeHeader-value");
        Enumeration<String> headerNamesEnumeration = Collections.enumeration(customHeaderNames);
        when(mockRequest.getHeaderNames()).thenReturn(headerNamesEnumeration);
        when(mockRequest.getHeaders("test-exclude-header")).thenReturn(Collections.enumeration(customExcludeHeaderValues));
        when(mockRequest.getHeaders("not-excluded-header")).thenReturn(Collections.enumeration(customValidHeaderValues));

        // Use reflection to get valid headers after removing excludeHeaders headers
        Method getValidHeaders = ExternalRoutingGroupSelector.class.getDeclaredMethod("getValidHeaders", HttpServletRequest.class);
        getValidHeaders.setAccessible(true);

        @SuppressWarnings("unchecked")
        Multimap<String, String> validHeaders = (Multimap<String, String>) getValidHeaders.invoke(routingGroupSelector, mockRequest);
        assertThat(validHeaders.size()).isEqualTo(1);
    }

    @Test
    void testExcludeHeaderIgnoresCase()
            throws IllegalAccessException, NoSuchMethodException, InvocationTargetException
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setExcludeHeaders(List.of("Authorization"));

        RoutingGroupSelector routingGroupSelector =
                RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);

        // HTTP/2 clients send lowercase header names
        HttpServletRequest mockRequest = mock(HttpServletRequest.class);
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(List.of("authorization", "content-length", "x-trino-user")));
        when(mockRequest.getHeaders("authorization")).thenReturn(Collections.enumeration(List.of("secret-token")));
        when(mockRequest.getHeaders("content-length")).thenReturn(Collections.enumeration(List.of("42")));
        when(mockRequest.getHeaders("x-trino-user")).thenReturn(Collections.enumeration(List.of("test-user")));

        Method getValidHeaders = ExternalRoutingGroupSelector.class.getDeclaredMethod("getValidHeaders", HttpServletRequest.class);
        getValidHeaders.setAccessible(true);

        @SuppressWarnings("unchecked")
        Multimap<String, String> validHeaders = (Multimap<String, String>) getValidHeaders.invoke(routingGroupSelector, mockRequest);
        assertThat(validHeaders.values()).containsExactly("test-user");
    }

    @Test
    void testAdditionalHeaders()
            throws Exception
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setAdditionalHeaders(ImmutableMap.of("X-Routing-Token", "configured-token"));

        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);

        Request request = executeAndCaptureRequest(rulesExternalConfiguration, mockRequest);
        assertThat(request.getHeaders().get(HeaderName.of("X-Routing-Token"))).containsExactly("configured-token");
        assertThat(request.getHeaders().get(HeaderName.of("Accept-Encoding"))).containsExactly("gzip", "deflate", "br");
    }

    @Test
    void testAdditionalHeadersReplaceClientHeadersIgnoringCase()
            throws Exception
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setAdditionalHeaders(ImmutableMap.of("X-Routing-Token", "configured-token"));

        HttpServletRequest mockRequest = prepareMockRequest();
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(List.of("x-routing-token", "x-trino-user")));
        when(mockRequest.getHeaders("x-routing-token")).thenReturn(Collections.enumeration(List.of("client-token")));
        when(mockRequest.getHeaders("x-trino-user")).thenReturn(Collections.enumeration(List.of("test-user")));

        Request request = executeAndCaptureRequest(rulesExternalConfiguration, mockRequest);
        assertThat(request.getHeaders().get(HeaderName.of("X-Routing-Token"))).containsExactly("configured-token");
        assertThat(request.getHeaders().get(HeaderName.of("X-Trino-User"))).containsExactly("test-user");
    }

    @Test
    void testAdditionalHeadersOverlapWithExcludeHeaders()
            throws Exception
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setExcludeHeaders(List.of("Authorization"));
        rulesExternalConfiguration.setAdditionalHeaders(ImmutableMap.of("Authorization", "Bearer configured-token"));

        HttpServletRequest mockRequest = prepareMockRequest();
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(List.of("authorization")));
        when(mockRequest.getHeaders("authorization")).thenReturn(Collections.enumeration(List.of("Bearer client-token")));

        HttpClient client = mock(HttpClient.class);
        ArgumentCaptor<Request> requestCaptor = ArgumentCaptor.forClass(Request.class);
        when(client.execute(requestCaptor.capture(), any())).thenReturn(new ExternalRouterResponse(
                "test-group",
                ImmutableList.of(),
                ImmutableMap.of("Authorization", "Bearer returned-token", "X-Header", "returned-value")));

        RoutingSelectorResponse response = RoutingGroupSelector.byRoutingExternal(client, rulesExternalConfiguration, requestAnalyzerConfig)
                .findRoutingDestination(mockRequest);

        assertThat(requestCaptor.getValue().getHeaders().get(HeaderName.of("Authorization"))).containsExactly("Bearer configured-token");
        // excludeHeaders still applies to the headers returned by the external routing service
        assertThat(response.externalHeaders()).isEqualTo(ImmutableMap.of("X-Header", "returned-value"));
    }

    @Test
    void testAdditionalHeadersNotSet()
            throws Exception
    {
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setAdditionalHeaders(null);

        HttpServletRequest mockRequest = prepareMockRequest();
        when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(List.of("X-Routing-Token")));
        when(mockRequest.getHeaders("X-Routing-Token")).thenReturn(Collections.enumeration(List.of("client-token")));

        Request request = executeAndCaptureRequest(rulesExternalConfiguration, mockRequest);
        assertThat(request.getHeaders().get(HeaderName.of("X-Routing-Token"))).containsExactly("client-token");
    }

    @Test
    void testFindRoutingDestinationWithHeaderValues()
            throws Exception
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);
        String headerKey = "X-Header";
        String headerValue = "some-value";

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                ImmutableList.of(),
                ImmutableMap.of(headerKey, headerValue));

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingSelectorResponse routingSelectorResponse = selector.findRoutingDestination(mockRequest);

        // Verify
        assertThat(routingSelectorResponse.routingGroup()).isNotNull().isEqualTo("test-group");

        // Verify header was set correctly
        assertThat(routingSelectorResponse.externalHeaders().get(headerKey)).isNotNull().isEqualTo(headerValue);
    }

    @Test
    void testExcludedHeaders()
            throws Exception
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setExcludeHeaders(ImmutableList.of("X-Custom-Header"));
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);
        String allowedHeaderKey = "X-Header";
        String allowedHeaderValue = "should-be-set";
        String excludedHeaderKey = "X-Custom-Header";
        String excludedHeaderValue = "excluded-value";

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                ImmutableList.of(),
                ImmutableMap.of(
                        allowedHeaderKey, allowedHeaderValue,
                        excludedHeaderKey, excludedHeaderValue));

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingSelectorResponse routingSelectorResponse = selector.findRoutingDestination(mockRequest);

        // Verify
        assertThat(routingSelectorResponse.routingGroup()).isNotNull().isEqualTo("test-group");
        assertThat(routingSelectorResponse.externalHeaders().get(allowedHeaderKey)).isNotNull().isEqualTo(allowedHeaderValue);
        assertThat(routingSelectorResponse.externalHeaders().get(excludedHeaderKey)).isNull();
    }

    @Test
    void testHeaderModificationWithErrors()
            throws Exception
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);
        String headerKey = "X-Header";
        String headerValue = "should-be-null";

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group",
                ImmutableList.of("Error occurred"),
                ImmutableMap.of(headerKey, headerValue));

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingSelectorResponse routingSelectorResponse = selector.findRoutingDestination(mockRequest);

        // Verify
        assertThat(routingSelectorResponse.externalHeaders())
                .doesNotContainKey(ROUTING_GROUP_HEADER)
                .containsEntry(headerKey, "should-be-null");
    }

    @Test
    void testHeaderModificationWithNoExternalHeaders()
    {
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, provideRoutingRuleExternalConfig(), requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);

        ExternalRouterResponse mockResponse = new ExternalRouterResponse("test-group", ImmutableList.of(), null);

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        RoutingSelectorResponse routingSelectorResponse = selector.findRoutingDestination(mockRequest);

        assertThat(routingSelectorResponse.routingGroup()).isEqualTo("test-group");
        assertThat(routingSelectorResponse.externalHeaders()).isEmpty();
    }

    @Test
    void testHeaderModificationWithEmptyRoutingGroup()
            throws Exception
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);
        String headerKey = "X-Empty-Group-Header";
        String headerValue = "should-be-set";

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "",
                ImmutableList.of(),
                ImmutableMap.of(headerKey, headerValue));

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingSelectorResponse routingSelectorResponse = selector.findRoutingDestination(mockRequest);

        // Verify
        assertThat(routingSelectorResponse.routingGroup()).isEmpty();
        assertThat(routingSelectorResponse.externalHeaders().get(headerKey)).isNotNull().isEqualTo(headerValue);
    }

    @Test
    void testPropagateErrorsFalseResponseWithErrors()
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setPropagateErrors(false);
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);
        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group", List.of("some-error"), ImmutableMap.of());

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute
        RoutingSelectorResponse result = selector.findRoutingDestination(mockRequest);

        // Verify
        assertThat(result.routingGroup()).isEqualTo("test-group");
    }

    @Test
    void testPropagateErrorsTrueResponseWithErrors()
    {
        // Setup
        RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
        rulesExternalConfiguration.setPropagateErrors(true);
        RoutingGroupSelector selector = RoutingGroupSelector.byRoutingExternal(httpClient, rulesExternalConfiguration, requestAnalyzerConfig);

        HttpServletRequest mockRequest = prepareMockRequest();
        setMockHeaders(mockRequest);

        ExternalRouterResponse mockResponse = new ExternalRouterResponse(
                "test-group", List.of("some-error"), ImmutableMap.of());

        when(httpClient.execute(any(), any())).thenReturn(mockResponse);

        // Execute & Verify
        assertThatThrownBy(() -> selector.findRoutingDestination(mockRequest))
                .isInstanceOfSatisfying(WebApplicationException.class, e -> assertThat(e.getResponse().getStatus()).isEqualTo(400));
    }

    @Test
    void testDoesNotFollowRedirects()
            throws Exception
    {
        try (MockWebServer server = new MockWebServer();
                JettyHttpClient client = new JettyHttpClient(new HttpClientConfig())) {
            server.enqueue(new MockResponse()
                    .setResponseCode(307)
                    .setHeader("Location", server.url("/redirected").toString()));
            server.enqueue(new MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("{\"routingGroup\": \"redirected-group\"}"));

            RulesExternalConfiguration rulesExternalConfiguration = provideRoutingRuleExternalConfig();
            rulesExternalConfiguration.setUrlPath(server.url("/gateway-rules").toString());

            HttpServletRequest mockRequest = prepareMockRequest();
            when(mockRequest.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
            when(mockRequest.getHeader(ROUTING_GROUP_HEADER)).thenReturn("header-group");

            RoutingSelectorResponse response = RoutingGroupSelector.byRoutingExternal(client, rulesExternalConfiguration, requestAnalyzerConfig)
                    .findRoutingDestination(mockRequest);

            assertThat(response.routingGroup()).isEqualTo("header-group");
            assertThat(server.getRequestCount()).isEqualTo(1);
            assertThat(server.takeRequest().getPath()).isEqualTo("/gateway-rules");
        }
    }

    private Request executeAndCaptureRequest(RulesExternalConfiguration rulesExternalConfiguration, HttpServletRequest mockRequest)
            throws Exception
    {
        HttpClient client = mock(HttpClient.class);
        ArgumentCaptor<Request> requestCaptor = ArgumentCaptor.forClass(Request.class);
        when(client.execute(requestCaptor.capture(), any())).thenReturn(new ExternalRouterResponse("test-group", null, ImmutableMap.of()));

        RoutingGroupSelector.byRoutingExternal(client, rulesExternalConfiguration, requestAnalyzerConfig)
                .findRoutingDestination(mockRequest);
        return requestCaptor.getValue();
    }

    private HttpServletRequest prepareMockRequest()
    {
        return new QueryRequestMock()
                .requestAnalyzerConfig(requestAnalyzerConfig)
                .getHttpServletRequest();
    }

    private void setMockHeaders(HttpServletRequest mockRequest)
    {
        List<String> defaultHeaderNames = List.of("Accept-Encoding");
        List<String> defaultAcceptEncodingValues = List.of("gzip", "deflate", "br");
        Enumeration<String> headerNamesEnumeration = Collections.enumeration(defaultHeaderNames);

        when(mockRequest.getHeaderNames()).thenReturn(headerNamesEnumeration);
        for (String name : defaultHeaderNames) {
            when(mockRequest.getHeaders(name)).thenReturn(Collections.enumeration(defaultAcceptEncodingValues));
        }
    }

    private RoutingGroupExternalBody createRequestBody(HttpServletRequest request)
    {
        TrinoQueryProperties trinoQueryProperties = null;
        TrinoRequestUser trinoRequestUser = null;
        if (requestAnalyzerConfig.isAnalyzeRequest()) {
            trinoQueryProperties = (TrinoQueryProperties) request.getAttribute(TRINO_QUERY_PROPERTIES);
            trinoRequestUser = (TrinoRequestUser) request.getAttribute(TRINO_REQUEST_USER);
        }

        return new RoutingGroupExternalBody(
                Optional.ofNullable(trinoQueryProperties),
                Optional.ofNullable(trinoRequestUser),
                "application/json",
                request.getRemoteUser(),
                request.getMethod(),
                request.getRequestURI(),
                request.getQueryString(),
                request.getSession(false),
                request.getRemoteAddr(),
                request.getRemoteHost(),
                request.getParameterMap());
    }
}
