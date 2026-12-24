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

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.inject.Inject;
import io.airlift.http.client.HeaderName;
import io.airlift.http.client.HttpClient;
import io.airlift.http.client.Request;
import io.airlift.http.client.StaticBodyGenerator;
import io.airlift.http.client.StreamingResponse;
import io.airlift.log.Logger;
import io.airlift.units.Duration;
import io.trino.gateway.ha.config.GatewayCookieConfigurationPropertiesProvider;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.config.ProxyResponseConfiguration;
import io.trino.gateway.ha.handler.schema.RoutingDestination;
import io.trino.gateway.ha.router.GatewayCookie;
import io.trino.gateway.ha.router.OAuth2GatewayCookie;
import io.trino.gateway.ha.router.OAuth2RoutingStore;
import io.trino.gateway.ha.router.OAuth2RoutingUtils;
import io.trino.gateway.ha.router.QueryHistoryManager;
import io.trino.gateway.ha.router.RoutingManager;
import io.trino.gateway.ha.router.TrinoRequestUser;
import io.trino.gateway.proxyserver.ProxyResponseHandler.ProxyResponse;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.container.AsyncResponse;
import jakarta.ws.rs.container.CompletionCallback;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.net.HttpHeaders.CONNECTION;
import static com.google.common.net.HttpHeaders.CONTENT_LENGTH;
import static com.google.common.net.HttpHeaders.WWW_AUTHENTICATE;
import static io.airlift.concurrent.Threads.daemonThreadsNamed;
import static io.airlift.http.client.HeaderNames.VIA;
import static io.airlift.http.client.HeaderNames.X_FORWARDED_FOR;
import static io.airlift.http.client.HeaderNames.X_FORWARDED_HOST;
import static io.airlift.http.client.HeaderNames.X_FORWARDED_PORT;
import static io.airlift.http.client.HeaderNames.X_FORWARDED_PROTO;
import static io.airlift.http.client.Request.Builder.prepareDelete;
import static io.airlift.http.client.Request.Builder.prepareGet;
import static io.airlift.http.client.Request.Builder.prepareHead;
import static io.airlift.http.client.Request.Builder.preparePost;
import static io.airlift.http.client.Request.Builder.preparePut;
import static io.airlift.http.client.StaticBodyGenerator.createStaticBodyGenerator;
import static io.airlift.jaxrs.AsyncResponseHandler.bindAsyncResponse;
import static io.trino.gateway.ha.handler.HttpUtils.SPOOLED_BACKEND_PARAMETER;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_REQUEST_USER;
import static io.trino.gateway.ha.handler.HttpUtils.V1_SPOOLED_PATH;
import static io.trino.gateway.ha.handler.ProxyUtils.SOURCE_HEADER;
import static jakarta.ws.rs.core.MediaType.TEXT_PLAIN_TYPE;
import static jakarta.ws.rs.core.Response.Status.BAD_GATEWAY;
import static jakarta.ws.rs.core.Response.Status.OK;
import static jakarta.ws.rs.core.Response.Status.SERVICE_UNAVAILABLE;
import static jakarta.ws.rs.core.Response.Status.UNAUTHORIZED;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Collections.list;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.Executors.newCachedThreadPool;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

public class ProxyRequestHandler
{
    private static final Logger log = Logger.get(ProxyRequestHandler.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final List<String> PRESERVED_HEADERS_TO_SKIP = List.of(
            "Accept-Encoding",
            "Host");
    // Hop-by-hop headers apply only to a single connection and must not be forwarded by a proxy (RFC 9110 section 7.6.1)
    private static final Set<String> HOP_BY_HOP_HEADERS = ImmutableSet.of(
            "connection",
            "keep-alive",
            "proxy-connection",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade");

    private final Duration asyncTimeout;
    private final ExecutorService executor = newCachedThreadPool(daemonThreadsNamed("proxy-%s"));
    private final HttpClient httpClient;
    private final RoutingManager routingManager;
    private final QueryHistoryManager queryHistoryManager;
    private final OAuth2RoutingStore oauth2RoutingStore;
    private final boolean cookiesEnabled;
    private final boolean oauth2RoutingEnabled;
    private final boolean forwardedHeadersEnabled;
    private final List<String> statementPaths;
    private final boolean includeClusterInfoInResponse;
    private final ProxyResponseConfiguration proxyResponseConfiguration;

    @Inject
    public ProxyRequestHandler(
            @ForProxy HttpClient httpClient,
            RoutingManager routingManager,
            QueryHistoryManager queryHistoryManager,
            OAuth2RoutingStore oauth2RoutingStore,
            HaGatewayConfiguration haGatewayConfiguration)
    {
        this.httpClient = requireNonNull(httpClient, "httpClient is null");
        this.routingManager = requireNonNull(routingManager, "routingManager is null");
        this.queryHistoryManager = requireNonNull(queryHistoryManager, "queryHistoryManager is null");
        this.oauth2RoutingStore = requireNonNull(oauth2RoutingStore, "oauth2RoutingStore is null");
        cookiesEnabled = GatewayCookieConfigurationPropertiesProvider.getInstance().isEnabled();
        oauth2RoutingEnabled = haGatewayConfiguration.getRouting().isOauth2RoutingEnabled();
        asyncTimeout = haGatewayConfiguration.getRouting().getAsyncTimeout();
        forwardedHeadersEnabled = haGatewayConfiguration.getRouting().isForwardedHeadersEnabled();
        statementPaths = haGatewayConfiguration.getStatementPaths();
        this.includeClusterInfoInResponse = haGatewayConfiguration.isIncludeClusterHostInResponse();
        proxyResponseConfiguration = haGatewayConfiguration.getProxyResponseConfiguration();
    }

    @PreDestroy
    public void shutdown()
    {
        executor.shutdownNow();
    }

    public void deleteRequest(
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            RoutingDestination routingDestination)
    {
        Request.Builder request = prepareDelete();
        performRequest(routingDestination, servletRequest, asyncResponse, request);
    }

    public void getRequest(
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            RoutingDestination routingDestination)
    {
        Request.Builder request = prepareGet();
        performRequest(routingDestination, servletRequest, asyncResponse, request);
    }

    public void postRequest(
            String statement,
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            RoutingDestination routingDestination)
    {
        Request.Builder request = preparePost()
                .setBodyGenerator(createStaticBodyGenerator(statement, UTF_8));
        performRequest(routingDestination, servletRequest, asyncResponse, request);
    }

    public void putRequest(
            String statement,
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            RoutingDestination routingDestination)
    {
        Request.Builder request = preparePut()
                .setBodyGenerator(createStaticBodyGenerator(statement, UTF_8));
        performRequest(routingDestination, servletRequest, asyncResponse, request);
    }

    public void headRequest(
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            RoutingDestination routingDestination)
    {
        Request.Builder request = prepareHead();
        performRequest(routingDestination, servletRequest, asyncResponse, request);
    }

    private void performRequest(
            RoutingDestination routingDestination,
            HttpServletRequest servletRequest,
            AsyncResponse asyncResponse,
            Request.Builder requestBuilder)
    {
        URI remoteUri = routingDestination.clusterUri();
        requestBuilder.setUri(remoteUri);

        setupRequestHeaders(servletRequest, requestBuilder);

        Request request = requestBuilder
                .setFollowRedirects(false)
                .build();

        // Gateway cookies are not used for spooled segments, so do not parse or verify them.
        // The client request path is checked, because the backend URI starts with any base path of proxyTo.
        if (servletRequest.getRequestURI().startsWith(V1_SPOOLED_PATH + "/")) {
            streamSpooledResponse(request, asyncResponse);
            return;
        }

        ImmutableList.Builder<NewCookie> cookieBuilder = ImmutableList.builder();
        cookieBuilder.addAll(getOAuth2GatewayCookie(remoteUri, servletRequest));

        FluentFuture<ProxyResponse> future = executeHttp(request);

        if (oauth2RoutingEnabled) {
            future = future.transform(response -> recordOAuth2Challenge(remoteUri, response), executor);
        }

        if (statementPaths.stream().anyMatch(request.getUri().getPath()::startsWith)) {
            if (request.getMethod().equals(HttpMethod.POST)) {
                Optional<String> username = ((TrinoRequestUser) servletRequest.getAttribute(TRINO_REQUEST_USER)).getUser();
                future = future.transform(response -> recordBackendForQueryId(request, response, username, routingDestination), executor);
                if (includeClusterInfoInResponse) {
                    cookieBuilder.add(new NewCookie.Builder("trinoClusterHost").value(remoteUri.getHost()).build());
                }
            }
            // Spooled segments appear in any statement response, not only the one to the initial POST
            future = future.transform(response -> rewriteSpooledSegmentUris(response, routingDestination.clusterHost()), executor);
            // The query page link appears in every statement response
            future = future.transform(ProxyRequestHandler::addQueryIdToInfoUri, executor);
        }

        setupAsyncResponse(
                asyncResponse,
                future.transform(response -> buildResponse(response, cookieBuilder.build(), request.getMethod().equals(HttpMethod.HEAD)), executor)
                        .catching(ProxyException.class, e -> handleProxyException(request, e, routingDestination), executor));
    }

    /// Streams a spooled segment from the backend to the client instead of buffering it.
    /// [HttpClient#executeStreaming] is used rather than [HttpClient#executeAsync]
    /// because it is not subject to the HTTP client's max content length, and because the
    /// returned response stays open until it is closed by the caller. Segments can be larger
    /// than the buffering limits, and buffering one blocks the client for the whole download,
    /// during which it cannot poll the statement endpoint that keeps the query alive.
    private void streamSpooledResponse(Request request, AsyncResponse asyncResponse)
    {
        // The timeout only applies while the response is suspended, that is until the
        // backend response headers arrive; it never interrupts a transfer in progress.
        asyncResponse.setTimeoutHandler(response -> response.resume(timeoutResponse()));
        asyncResponse.setTimeout(asyncTimeout.toMillis(), MILLISECONDS);

        executor.execute(() -> {
            StreamingResponse streamingResponse = null;
            try {
                streamingResponse = httpClient.executeStreaming(request);
                // Jersey may write the entity after resume() returns, on another thread, so
                // the backend response must only be closed once writing has completed or failed
                StreamingResponse backendResponse = streamingResponse;
                asyncResponse.register((CompletionCallback) _ -> backendResponse.close());

                Response.ResponseBuilder builder = Response.status(backendResponse.getStatusCode())
                        .entity((StreamingOutput) output -> backendResponse.getInputStream().transferTo(output));
                // Content-Length is kept, because the bytes are copied unchanged:
                // when the HTTP client decodes a gzip body, it removes Content-Length itself.
                copyEndToEndHeaders(backendResponse.getHeaders(), builder, true);
                if (!asyncResponse.resume(builder.build())) {
                    // Already resumed by the timeout handler, so the completion callback may never fire
                    backendResponse.close();
                }
            }
            catch (RuntimeException e) {
                log.warn(e, "Proxy request failed: %s %s", request.getMethod(), redactUriForLog(request.getUri()));
                if (streamingResponse != null) {
                    streamingResponse.close();
                }
                if (!asyncResponse.isDone()) {
                    asyncResponse.resume(badGatewayResponse("Request to remote Trino server failed"));
                }
            }
        });
    }

    private ImmutableList<NewCookie> getOAuth2GatewayCookie(URI remoteUri, HttpServletRequest servletRequest)
    {
        if (cookiesEnabled) {
            if (remoteUri.getPath().startsWith(OAuth2GatewayCookie.OAUTH2_PATH)
                    && !(servletRequest.getCookies() != null
                    && Arrays.stream(servletRequest.getCookies()).anyMatch(c -> c.getName().equals(OAuth2GatewayCookie.NAME)))) {
                GatewayCookie oauth2Cookie = new OAuth2GatewayCookie(getRemoteTarget(remoteUri));
                return ImmutableList.of(oauth2Cookie.toNewCookie());
            }
            else if (servletRequest.getCookies() != null) {
                return Arrays.stream(servletRequest.getCookies())
                        .filter(c -> c.getName().startsWith(GatewayCookie.PREFIX))
                        .map(GatewayCookie::fromCookie)
                        .filter(c -> !c.isValid() || c.matchesDeletePath(remoteUri.getPath()))
                        .map(GatewayCookie::toNewCookie)
                        .map(newCookie -> new NewCookie.Builder(newCookie).value("delete").maxAge(0).build())
                        .collect(toImmutableList());
            }
        }
        return ImmutableList.of();
    }

    private static String getRemoteTarget(URI remoteUri)
    {
        return "%s://%s".formatted(remoteUri.getScheme(), remoteUri.getAuthority());
    }

    private Response buildResponse(ProxyResponse response, ImmutableList<NewCookie> cookie, boolean headRequest)
    {
        Response.ResponseBuilder builder = Response.status(response.statusCode()).entity(response.body());
        // The body is re-framed from the buffered entity, so the backend's framing headers
        // no longer describe it. Forwarding them produces responses with a stale Content-Length
        // or with both Content-Length and Transfer-Encoding, which strict clients reject.
        // A HEAD response has no body, so its Content-Length is the size of the resource and is kept.
        copyEndToEndHeaders(response.headers(), builder, headRequest);
        cookie.forEach(builder::cookie);
        return builder.build();
    }

    private static void copyEndToEndHeaders(ListMultimap<HeaderName, String> headers, Response.ResponseBuilder builder, boolean keepContentLength)
    {
        // Headers named in the Connection header are hop-by-hop as well (RFC 9110 section 7.6.1).
        Set<String> connectionOptions = headers.get(HeaderName.of(CONNECTION)).stream()
                .flatMap(value -> Splitter.on(',').trimResults().omitEmptyStrings().splitToStream(value))
                .map(option -> option.toLowerCase(Locale.ENGLISH))
                .collect(toImmutableSet());
        headers.forEach((headerName, value) -> {
            String name = headerName.toString().toLowerCase(Locale.ENGLISH);
            boolean skip = HOP_BY_HOP_HEADERS.contains(name)
                    || connectionOptions.contains(name)
                    || (name.equals("content-length") && !keepContentLength);
            if (!skip) {
                builder.header(headerName.toString(), value);
            }
        });
    }

    private void setupAsyncResponse(AsyncResponse asyncResponse, ListenableFuture<Response> future)
    {
        bindAsyncResponse(asyncResponse, future, executor)
                .withTimeout(asyncTimeout, this::timeoutResponse);
    }

    private Response timeoutResponse()
    {
        return badGatewayResponse("Request to remote Trino server timed out after " + asyncTimeout);
    }

    private static Response badGatewayResponse(String message)
    {
        return Response.status(BAD_GATEWAY)
                .type(TEXT_PLAIN_TYPE)
                .entity(message)
                .build();
    }

    private FluentFuture<ProxyResponse> executeHttp(Request request)
    {
        return FluentFuture.from(httpClient.executeAsync(request, new ProxyResponseHandler(proxyResponseConfiguration)));
    }

    @VisibleForTesting
    Response handleProxyException(Request request, ProxyException e, RoutingDestination routingDestination)
    {
        Optional<String> inactiveBackend = findInactiveUnhealthyBackendName(routingDestination.clusterHost());
        if (inactiveBackend.isPresent()) {
            log.debug(e, "Proxy request failed, backend is inactive and unreachable: %s %s", request.getMethod(), redactUriForLog(request.getUri()));
            throw serviceUnavailable("Backend cluster %s is inactive and unreachable".formatted(inactiveBackend.get()));
        }
        log.warn(e, "Proxy request failed: %s %s", request.getMethod(), redactUriForLog(request.getUri()));
        throw badRequest(e.getMessage());
    }

    private Optional<String> findInactiveUnhealthyBackendName(String clusterHost)
    {
        try {
            return routingManager.findInactiveUnhealthyBackendName(clusterHost);
        }
        catch (RuntimeException e) {
            log.warn(e, "Failed to look up backend state for %s", clusterHost);
            return Optional.empty();
        }
    }

    /// Redacts the OAuth2 handshake id (`authId`, `authIdHash`, `state`) from the
    /// URI. The backend URI has the `proxyTo` base path before Trino's own path, so
    /// [OAuth2RoutingUtils#redactForLog] matches the OAuth2 segments anywhere in the path.
    @VisibleForTesting
    static String redactUriForLog(URI uri)
    {
        return "%s://%s%s".formatted(uri.getScheme(), uri.getAuthority(), OAuth2RoutingUtils.redactForLog(uri.getPath(), uri.getQuery()));
    }

    private static WebApplicationException serviceUnavailable(String message)
    {
        return new WebApplicationException(
                Response.status(SERVICE_UNAVAILABLE)
                        .type(TEXT_PLAIN_TYPE)
                        .entity(message)
                        .build());
    }

    private static WebApplicationException badRequest(String message)
    {
        throw new WebApplicationException(badGatewayResponse(message));
    }

    @VisibleForTesting
    ProxyResponse recordBackendForQueryId(
            Request request,
            ProxyResponse response,
            Optional<String> username,
            RoutingDestination routingDestination)
    {
        if (log.isDebugEnabled()) {
            log.debug("For Request [%s] got Response [%s]", redactUriForLog(request.getUri()), response.bodyForLogging());
        }

        QueryHistoryManager.QueryDetail queryDetail = getQueryDetailsFromRequest(request, username);

        log.debug("Extracting proxy destination : [%s] for request : [%s]", queryDetail.getBackendUrl(), redactUriForLog(request.getUri()));

        if (response.statusCode() == OK.getStatusCode()) {
            try {
                HashMap<String, String> results = OBJECT_MAPPER.readValue(response.body(), HashMap.class);
                queryDetail.setQueryId(results.get("id"));
                routingManager.setBackendForQueryId(queryDetail.getQueryId(), queryDetail.getBackendUrl());
                log.debug("QueryId [%s] mapped with proxy [%s]", queryDetail.getQueryId(), queryDetail.getBackendUrl());
            }
            catch (JacksonException e) {
                log.error("Failed to get QueryId from response [%s] , Status code [%s]", response.bodyForLogging(), response.statusCode());
            }
        }
        else {
            log.error("Non OK HTTP Status code with response [%s] , Status code [%s], user: [%s]", response.bodyForLogging(), response.statusCode(), username.orElse(null));
        }
        queryDetail.setRoutingGroup(routingDestination.routingGroup());
        queryDetail.setExternalUrl(routingDestination.externalUrl());
        try {
            queryHistoryManager.submitQueryDetail(queryDetail);
        }
        catch (RuntimeException e) {
            // Query history is best effort. The backend has already accepted the query, so failing
            // here would hide a running query from the client and invite a duplicate resubmission.
            log.warn(e, "Failed to record query history for query [%s]", queryDetail.getQueryId());
        }
        return response;
    }

    /// Pins the Trino OAuth2 token-exchange handshake to this backend. The minting coordinator
    /// advertises the `authId` inside the `WWW-Authenticate` challenge of its `401`
    /// (`x_token_server`); recording the derived pin key here lets every later request of the
    /// handshake (poll, initiate, and callback) be routed back here. See [OAuth2RoutingUtils].
    ProxyResponse recordOAuth2Challenge(URI remoteUri, ProxyResponse response)
    {
        // Inert unless the feature is enabled. performRequest only wires this transform in when
        // enabled, but guarding here too keeps the write path self-contained so the dark-launch
        // (disabled-by-default) guarantee holds regardless of how the method is reached.
        if (!oauth2RoutingEnabled || response.statusCode() != UNAUTHORIZED.getStatusCode()) {
            return response;
        }
        Optional<String> pinKey = response.headers().get(HeaderName.of(WWW_AUTHENTICATE)).stream()
                .flatMap(header -> OAuth2RoutingUtils.pinKeyFromChallenge(header).stream())
                .findFirst();
        if (pinKey.isEmpty()) {
            return response;
        }
        String backend = getRemoteTarget(remoteUri);
        if (oauth2RoutingStore.setBackend(pinKey.get(), backend)) {
            log.debug("Pinned an OAuth2 handshake to backend [%s]", backend);
        }
        return response;
    }

    /// Adds the query ID to the query string of the query page link (`infoUri`) of Trino 483 and
    /// later, so a browser opening the link sends the query ID, and the gateway routes the Web UI
    /// to the Trino cluster that ran the query. See [InfoUriRewriter].
    static ProxyResponse addQueryIdToInfoUri(ProxyResponse response)
    {
        if (response.statusCode() != OK.getStatusCode()) {
            return response;
        }
        return InfoUriRewriter.addQueryIdParameter(response.body())
                .map(body -> new ProxyResponse(response.statusCode(), withoutContentLength(response.headers()), body))
                .orElse(response);
    }

    /// Returns the headers without `Content-Length`, for a body the gateway changed. The server
    /// sets the length of the new body.
    private static ListMultimap<HeaderName, String> withoutContentLength(ListMultimap<HeaderName, String> headers)
    {
        return headers.entries().stream()
                .filter(entry -> !entry.getKey().toString().equalsIgnoreCase(CONTENT_LENGTH))
                .collect(toImmutableListMultimap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /// Rewrites spooled segment URIs in a query results response to include the query id and the
    /// name of the backend that produced them as query parameters. Requests to
    /// `/v1/spooled/download/<token>` and `/v1/spooled/ack/<token>` otherwise carry no
    /// information identifying the cluster that produced the segment, so the gateway cannot route
    /// them to the correct backend when multiple clusters use the spooling protocol with
    /// coordinator proxying. The backend name allows stateless routing that survives query history
    /// cleanup and gateway restarts; `queryId` is kept as a fallback. Both parameters are
    /// ignored by Trino coordinators.
    ProxyResponse rewriteSpooledSegmentUris(ProxyResponse response, String clusterHost)
    {
        if (response.statusCode() != OK.getStatusCode()) {
            return response;
        }
        try {
            if (!hasSpooledData(response.body())) {
                return response;
            }
            JsonNode root = OBJECT_MAPPER.readTree(response.body());
            String queryId = root.path("id").asString("");
            JsonNode segments = root.path("data").path("segments");
            if (queryId.isEmpty() || !segments.isArray()) {
                return response;
            }
            StringBuilder parameters = new StringBuilder("queryId=").append(URLEncoder.encode(queryId, UTF_8));
            findBackendName(clusterHost).ifPresent(backendName ->
                    parameters.append('&').append(SPOOLED_BACKEND_PARAMETER).append('=').append(URLEncoder.encode(backendName, UTF_8)));
            boolean rewritten = false;
            for (JsonNode segment : segments) {
                rewritten |= appendParametersToSpooledUri(segment, "uri", parameters.toString());
                rewritten |= appendParametersToSpooledUri(segment, "ackUri", parameters.toString());
            }
            if (!rewritten) {
                return response;
            }
            return new ProxyResponse(response.statusCode(), withoutContentLength(response.headers()), OBJECT_MAPPER.writeValueAsBytes(root));
        }
        catch (JacksonException | IllegalArgumentException e) {
            log.warn(e, "Failed to rewrite spooled segment URIs, response is proxied unmodified");
            return response;
        }
    }

    /// Returns whether the response uses the spooling protocol, where `data` is an object
    /// holding segments. The client sends `X-Trino-Query-Data-Encoding` only on the initial
    /// POST, so the response is checked instead. Parsing stops at the first token of `data`,
    /// so the rows of a classic protocol page, where `data` is an array, are never read.
    @VisibleForTesting
    static boolean hasSpooledData(byte[] body)
    {
        try (JsonParser parser = OBJECT_MAPPER.createParser(body)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return false;
            }
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if (field.equals("data")) {
                    return value == JsonToken.START_OBJECT;
                }
                parser.skipChildren();
            }
            return false;
        }
    }

    private Optional<String> findBackendName(String clusterHost)
    {
        try {
            // The cluster host of a query poll comes from the query history, which stores only the
            // scheme and authority, so it is matched like the routing manager matches proxyTo. All
            // Trino clusters are searched, so segments of a deactivated Trino cluster can still be collected.
            return routingManager.findBackendConfiguration(clusterHost)
                    .map(ProxyBackendConfiguration::getName);
        }
        catch (RuntimeException e) {
            // The Trino clusters can fail to load from the database. Routing then falls back to the query id.
            log.warn("Failed to look up the backend name for spooled segment URIs, only the query id is added: %s", e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean appendParametersToSpooledUri(JsonNode segment, String field, String parameters)
    {
        JsonNode uriNode = segment.path(field);
        if (!uriNode.isString()) {
            return false;
        }
        String uri = uriNode.stringValue();
        String path = URI.create(uri).getPath();
        if (path == null || !path.startsWith(V1_SPOOLED_PATH + "/")) {
            return false;
        }
        ((ObjectNode) segment).put(field, uri + (uri.contains("?") ? "&" : "?") + parameters);
        return true;
    }

    public static QueryHistoryManager.QueryDetail getQueryDetailsFromRequest(Request request, Optional<String> username)
    {
        QueryHistoryManager.QueryDetail queryDetail = new QueryHistoryManager.QueryDetail();
        queryDetail.setBackendUrl(getRemoteTarget(request.getUri()));
        queryDetail.setCaptureTime(System.currentTimeMillis());
        username.ifPresent(queryDetail::setUser);
        queryDetail.setSource(request.getHeader(SOURCE_HEADER));

        String queryText = new String(((StaticBodyGenerator) request.getBodyGenerator()).getBody(), UTF_8);
        queryDetail.setQueryText(queryText);
        return queryDetail;
    }

    private void setupRequestHeaders(HttpServletRequest servletRequest, Request.Builder requestBuilder)
    {
        for (String name : list(servletRequest.getHeaderNames())) {
            if (shouldForwardHeader(name)) {
                for (String value : list(servletRequest.getHeaders(name))) {
                    requestBuilder.addHeader(HeaderName.of(name), value);
                }
            }
        }

        requestBuilder.addHeader(VIA, "%s TrinoGateway".formatted(servletRequest.getProtocol()));

        if (forwardedHeadersEnabled) {
            addForwardedHeaders(servletRequest, requestBuilder);
        }
    }

    private static boolean isForwardedHeader(String name)
    {
        return name.regionMatches(true, 0, "X-Forwarded-", 0, 12)
                || name.equalsIgnoreCase("Forwarded");
    }

    // TODO: decide what else should and shouldn't be forwarded
    private boolean shouldForwardHeader(String name)
    {
        for (String headerToSkip : PRESERVED_HEADERS_TO_SKIP) {
            if (name.equalsIgnoreCase(headerToSkip)) {
                return false;
            }
        }
        if (isForwardedHeader(name) && !forwardedHeadersEnabled) {
            return false;
        }
        return true;
    }

    private static void addForwardedHeaders(HttpServletRequest servletRequest, Request.Builder requestBuilder)
    {
        requestBuilder.addHeader(X_FORWARDED_FOR, servletRequest.getRemoteAddr());
        requestBuilder.addHeader(X_FORWARDED_PROTO, servletRequest.getScheme());
        requestBuilder.addHeader(X_FORWARDED_PORT, String.valueOf(servletRequest.getServerPort()));
        String serverName = servletRequest.getServerName();
        if (serverName != null) {
            requestBuilder.addHeader(X_FORWARDED_HOST, serverName);
        }
    }
}
