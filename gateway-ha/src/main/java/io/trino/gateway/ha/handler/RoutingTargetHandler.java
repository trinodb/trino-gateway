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

import com.google.inject.Inject;
import io.airlift.log.Logger;
import io.trino.gateway.ha.config.GatewayCookieConfigurationPropertiesProvider;
import io.trino.gateway.ha.config.HaGatewayConfiguration;
import io.trino.gateway.ha.config.ProxyBackendConfiguration;
import io.trino.gateway.ha.handler.schema.RoutingDestination;
import io.trino.gateway.ha.handler.schema.RoutingTargetResponse;
import io.trino.gateway.ha.router.GatewayCookie;
import io.trino.gateway.ha.router.NoHealthyBackendException;
import io.trino.gateway.ha.router.OAuth2RoutingStore;
import io.trino.gateway.ha.router.OAuth2RoutingUtils;
import io.trino.gateway.ha.router.RoutingGroupSelector;
import io.trino.gateway.ha.router.RoutingManager;
import io.trino.gateway.ha.router.TrinoRequestUser;
import io.trino.gateway.ha.router.schema.RoutingSelectorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import java.net.URLDecoder;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Strings.isNullOrEmpty;
import static io.trino.gateway.ha.handler.HttpUtils.SPOOLED_BACKEND_PARAMETER;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_REQUEST_USER;
import static io.trino.gateway.ha.handler.HttpUtils.USER_HEADER;
import static io.trino.gateway.ha.handler.HttpUtils.V1_SPOOLED_PATH;
import static io.trino.gateway.ha.handler.ProxyUtils.buildUriWithNewCluster;
import static io.trino.gateway.ha.handler.ProxyUtils.extractQueryIdIfPresent;
import static io.trino.gateway.ha.handler.ProxyUtils.extractUiQueryIdFromReferer;
import static jakarta.ws.rs.core.MediaType.TEXT_PLAIN_TYPE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

public class RoutingTargetHandler
{
    private static final Logger log = Logger.get(RoutingTargetHandler.class);
    private final RoutingManager routingManager;
    private final OAuth2RoutingStore oauth2RoutingStore;
    private final RoutingGroupSelector routingGroupSelector;
    private final String defaultRoutingGroup;
    private final boolean unmatchedRequestFallbackEnabled;
    private final List<String> statementPaths;
    private final boolean cookiesEnabled;
    private final boolean oauth2RoutingEnabled;

    @Inject
    public RoutingTargetHandler(
            RoutingManager routingManager,
            OAuth2RoutingStore oauth2RoutingStore,
            RoutingGroupSelector routingGroupSelector,
            HaGatewayConfiguration haGatewayConfiguration)
    {
        this.routingManager = requireNonNull(routingManager);
        this.oauth2RoutingStore = requireNonNull(oauth2RoutingStore);
        this.routingGroupSelector = requireNonNull(routingGroupSelector);
        this.defaultRoutingGroup = haGatewayConfiguration.getRouting().getDefaultRoutingGroup();
        this.unmatchedRequestFallbackEnabled = haGatewayConfiguration.getRouting().isUnmatchedRequestFallbackEnabled();
        statementPaths = requireNonNull(haGatewayConfiguration.getStatementPaths());
        cookiesEnabled = GatewayCookieConfigurationPropertiesProvider.getInstance().isEnabled();
        oauth2RoutingEnabled = haGatewayConfiguration.getRouting().isOauth2RoutingEnabled();
    }

    public RoutingTargetResponse resolveRouting(HttpServletRequest request)
    {
        Optional<String> queryId = extractQueryIdIfPresent(request, statementPaths);
        // OAuth2 token-exchange pinning comes first, since its redirects can carry a query ID in a parameter
        Optional<String> knownCluster = (oauth2RoutingEnabled ? getOAuth2StickyBackend(request) : Optional.<String>empty())
                // Segment URIs also carry the query ID, but the Trino cluster named in them is used
                // first, so segment requests do not read the query history
                .or(() -> getValidatedSpooledBackend(request))
                .or(() -> queryId.isPresent()
                        ? queryId.map(routingManager::findBackendForQueryId)
                        // A Web UI request without a query ID follows the query of its page. Unlike a
                        // query ID in the URL, one without a Trino cluster does not fail the request.
                        : extractUiQueryIdFromReferer(request).map(routingManager::findBackendForQueryId).or(() -> getPreviousCluster(request)));
        RoutingTargetResponse response = knownCluster
                .map(cluster -> knownClusterResponse(cluster, request))
                .orElseGet(() -> resolveNonStickyRouting(queryId, request));
        logRewrite(response.routingDestination().clusterHost(), request);
        return response;
    }

    /// Routes to a Trino cluster that is already known for the request. A statement submission, such
    /// as a `kill_query` call, gets the routing group and external URL from the configuration of that
    /// Trino cluster, so its query history row and query link in the web UI match it. Only statement
    /// submissions record these values, so other requests, such as the polls of a running query, skip
    /// the lookup. Falls back to the default routing group and the cluster URL for a Trino cluster
    /// that is no longer configured.
    private RoutingTargetResponse knownClusterResponse(String cluster, HttpServletRequest request)
    {
        String routingGroup = defaultRoutingGroup;
        String externalUrl = cluster;
        if (isStatementSubmission(request)) {
            Optional<ProxyBackendConfiguration> configuration = routingManager.findBackendConfiguration(cluster);
            routingGroup = configuration.map(ProxyBackendConfiguration::getRoutingGroup).orElse(defaultRoutingGroup);
            externalUrl = configuration.map(ProxyBackendConfiguration::getExternalUrl).orElse(cluster);
        }
        return new RoutingTargetResponse(
                new RoutingDestination(routingGroup, cluster, buildUriWithNewCluster(cluster, request), externalUrl),
                request);
    }

    /// Resolves the routing target when no Trino cluster is known for the request.
    ///
    /// A request that carries a query ID targets an already submitted query rather than creating a
    /// new one. [RoutingManager#findBackendForQueryId(String)] returns null when it cannot resolve a
    /// Trino cluster for that ID, for example when the query is not in the query history and the
    /// default routing group has no active Trino cluster to fall back to. Routing such a request as
    /// a new query would send the poll to an unrelated Trino cluster or reject it as if it were a new
    /// submission, so it gets a clean `404 Not Found` instead.
    ///
    /// [RoutingManager#findBackendForQueryId(String)] also returns null when the Trino clusters of
    /// the default routing group cannot be loaded. That failure is only logged there, so the client
    /// gets the same 404. A failed query history lookup does not lead here, since the routing
    /// manager then uses the coordinator ID or the default routing group.
    ///
    /// A `kill_query` statement carries the ID of another query in its body, but it is itself a new
    /// statement submission. It keeps routing as a new query, so the Trino cluster returns a regular
    /// Trino error when the ID is unknown.
    private RoutingTargetResponse resolveNonStickyRouting(Optional<String> queryId, HttpServletRequest request)
    {
        if (queryId.isPresent() && !isStatementSubmission(request)) {
            throw new WebApplicationException(
                    Response.status(Response.Status.NOT_FOUND)
                            .type(TEXT_PLAIN_TYPE)
                            .entity("Could not find any backend for query id: " + queryId.get())
                            .build());
        }
        return getRoutingTargetResponse(request);
    }

    private RoutingTargetResponse getRoutingTargetResponse(HttpServletRequest request)
    {
        RoutingSelectorResponse routingDestination = routingGroupSelector.findRoutingDestination(request);
        String user = request.getHeader(USER_HEADER);

        if (!isNullOrEmpty(routingDestination.rejectReason()) && isStatementSubmission(request)) {
            String resolvedUser = Optional.ofNullable((TrinoRequestUser) request.getAttribute(TRINO_REQUEST_USER))
                    .flatMap(TrinoRequestUser::getUser)
                    .orElse(user);
            log.debug("Rejecting query submission from user [%s]: %s", resolvedUser, routingDestination.rejectReason());
            throw new WebApplicationException(Response.status(Response.Status.BAD_REQUEST)
                    .type(TEXT_PLAIN_TYPE)
                    .entity(routingDestination.rejectReason())
                    .build());
        }

        String routingGroup = routingDestination.routingGroup();
        if (isNullOrEmpty(routingGroup)) {
            if (!unmatchedRequestFallbackEnabled && isStatementSubmission(request)) {
                log.debug("Rejecting query submission: it matched no routing rule or routing group header");
                throw new WebApplicationException(Response.status(Response.Status.BAD_REQUEST)
                        .type(TEXT_PLAIN_TYPE)
                        .entity("Request did not resolve to a routing group and fallback to the default routing group is disabled")
                        .build());
            }
            routingGroup = defaultRoutingGroup;
        }
        ProxyBackendConfiguration backendConfiguration;
        try {
            backendConfiguration = routingManager.provideBackendConfiguration(routingGroup, user);
        }
        catch (NoHealthyBackendException e) {
            log.debug("Rejecting request for routing group [%s]: %s", routingGroup, e.getMessage());
            throw new WebApplicationException(Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .type(TEXT_PLAIN_TYPE)
                    .entity(e.getMessage())
                    .build());
        }
        String clusterHost = backendConfiguration.getProxyTo();
        String externalUrl = backendConfiguration.getExternalUrl();
        // Apply headers from RoutingDestination if there are any
        HttpServletRequest modifiedRequest = request;
        if (!routingDestination.externalHeaders().isEmpty()) {
            modifiedRequest = new HeaderOverrideRequestWrapper(request, routingDestination.externalHeaders());
        }
        return new RoutingTargetResponse(
                new RoutingDestination(routingGroup, clusterHost, buildUriWithNewCluster(clusterHost, request), externalUrl),
                modifiedRequest);
    }

    private boolean isStatementSubmission(HttpServletRequest request)
    {
        return HttpMethod.POST.equalsIgnoreCase(request.getMethod())
                && statementPaths.stream().anyMatch(request.getRequestURI()::startsWith);
    }

    private Optional<String> getPreviousCluster(HttpServletRequest request)
    {
        if (cookiesEnabled && request.getCookies() != null) {
            List<GatewayCookie> cookies = Arrays.stream(request.getCookies())
                    .filter(c -> c.getName().startsWith(GatewayCookie.PREFIX))
                    .map(GatewayCookie::fromCookie)
                    .filter(GatewayCookie::isValid)
                    .filter(c -> !isNullOrEmpty(c.getBackend()))
                    .filter(c -> c.matchesRoutingPath(request.getRequestURI()))
                    .sorted()
                    .toList();
            if (!cookies.isEmpty()) {
                return Optional.of(cookies.getFirst().getBackend());
            }
        }
        return Optional.empty();
    }

    /// The Trino cluster named in the `spooledBackend` parameter of a `/v1/spooled` request. The
    /// gateway adds the parameter to the segment URIs in `ProxyRequestHandler.rewriteSpooledSegmentUris`.
    /// Only a configured Trino cluster is returned, so the parameter cannot route to an arbitrary
    /// host. Deactivated Trino clusters are included, so result collection of a running query can
    /// finish while a Trino cluster is drained. When the Trino clusters cannot be loaded, routing
    /// falls back to the query ID that the segment URI also carries.
    private Optional<String> getValidatedSpooledBackend(HttpServletRequest request)
    {
        if (request.getRequestURI() == null || !request.getRequestURI().startsWith(V1_SPOOLED_PATH + "/")) {
            return Optional.empty();
        }
        Optional<String> backendName = queryParameter(request.getQueryString(), SPOOLED_BACKEND_PARAMETER);
        try {
            return backendName.flatMap(routingManager::findBackendByName)
                    .map(ProxyBackendConfiguration::getProxyTo);
        }
        catch (RuntimeException e) {
            // The Trino clusters can fail to load from the database. Routing then falls back to the query ID.
            // The name comes from the client, so it is not logged. The reroute log line shows the encoded query string.
            log.warn("Failed to look up the Trino cluster of a spooled segment request, routing falls back to the query ID: %s", e.getMessage());
            return Optional.empty();
        }
    }

    /// Reads the parameter from the query string only, unlike [HttpServletRequest#getParameter],
    /// which also reads the body of a form-encoded POST.
    private static Optional<String> queryParameter(String queryString, String name)
    {
        if (isNullOrEmpty(queryString)) {
            return Optional.empty();
        }
        for (String pair : queryString.split("&")) {
            int separator = pair.indexOf('=');
            if (separator > 0 && pair.substring(0, separator).equals(name)) {
                try {
                    String value = URLDecoder.decode(pair.substring(separator + 1), UTF_8);
                    return value.isEmpty() ? Optional.empty() : Optional.of(value);
                }
                catch (IllegalArgumentException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /// Pins an in-flight Trino OAuth2 token-exchange request to the coordinator that minted its
    /// `authId`. Covers all three gateway legs of the handshake — the driver poll, the browser
    /// initiate, and the browser callback (keyed by the `authIdHash` inside its `state`).
    /// Returns:
    ///
    /// - a present backend: route the request there (the pinned coordinator is active, whatever
    /// its health status in this instance's view);
    /// - empty: not a pinnable token-exchange request, or no pin recorded yet on this gateway
    /// (fall through to normal routing; the 401 challenge handler records the pin).
    ///
    /// If the pinned coordinator is deactivated or removed from the fleet (see
    /// [RoutingManager#isBackendActive(String)]), the pin is dropped and the client is forced to
    /// re-authenticate, since only the minting coordinator holds the exchange state.
    private Optional<String> getOAuth2StickyBackend(HttpServletRequest request)
    {
        String pinKey = oauth2PinKey(request).orElse(null);
        if (pinKey == null) {
            return Optional.empty();
        }
        String pinnedBackend = oauth2RoutingStore.findBackend(pinKey).orElse(null);
        if (pinnedBackend == null) {
            return Optional.empty();
        }
        if (routingManager.isBackendActive(pinnedBackend)) {
            // Only the minting coordinator can finish the handshake, so route there whatever this
            // instance's health view says
            return Optional.of(pinnedBackend);
        }
        oauth2RoutingStore.removeBackend(pinKey);
        log.warn("OAuth2 pinned backend [%s] is no longer active for [%s]; forcing re-auth",
                pinnedBackend,
                OAuth2RoutingUtils.redactForLog(request.getRequestURI(), request.getQueryString()));
        throw new WebApplicationException(OAuth2RoutingUtils.forceReAuthResponse(request.getRequestURI()));
    }

    /// The pin-store lookup key for an in-flight token-exchange request: from the path for the driver
    /// poll (`/oauth2/token/{authId}`) and the browser initiate
    /// (`/oauth2/token/initiate/{authIdHash}`), or from the `state` parameter for the
    /// browser callback (`/oauth2/callback`). Empty for anything else.
    private Optional<String> oauth2PinKey(HttpServletRequest request)
    {
        String path = request.getRequestURI();
        Optional<String> callbackKey = OAuth2RoutingUtils.pinKeyFromCallback(path, request.getQueryString());
        if (callbackKey.isPresent()) {
            return callbackKey;
        }
        return OAuth2RoutingUtils.pinKeyFromRequestPath(path);
    }

    private void logRewrite(String newBackend, HttpServletRequest request)
    {
        log.info("Rerouting [%s://%s:%s%s]--> [%s]",
                request.getScheme(),
                request.getRemoteHost(),
                request.getServerPort(),
                OAuth2RoutingUtils.redactForLog(request.getRequestURI(), request.getQueryString()),
                redactedRewriteTarget(newBackend, request));
    }

    /// The rewrite target for the reroute log line: `newBackend` plus the redacted path/query.
    /// Unlike [ProxyUtils#buildUriWithNewCluster], it must not carry the real `authId`,
    /// `authIdHash` or `state`, because a log reader could lift the handshake id from it.
    static String redactedRewriteTarget(String newBackend, HttpServletRequest request)
    {
        return newBackend + OAuth2RoutingUtils.redactForLog(request.getRequestURI(), request.getQueryString());
    }
}
