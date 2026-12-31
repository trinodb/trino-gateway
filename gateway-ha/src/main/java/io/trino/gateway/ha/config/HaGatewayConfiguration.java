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
package io.trino.gateway.ha.config;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.collect.Streams;
import io.trino.gateway.ha.security.UserMapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static io.trino.gateway.ha.handler.HttpUtils.V1_STATEMENT_PATH;
import static io.trino.gateway.ha.security.ClientCertificateIdentityExtractor.SUBJECT_DN_FIELD;
import static java.lang.String.CASE_INSENSITIVE_ORDER;

public class HaGatewayConfiguration
{
    // Token characters of RFC 9110
    private static final Pattern HEADER_NAME_PATTERN = Pattern.compile("[a-zA-Z0-9!#$%&'*+.^_`|~-]+");
    private static final Set<String> RESERVED_HEADERS = ImmutableSortedSet.orderedBy(CASE_INSENSITIVE_ORDER)
            .add("Content-Length", "Content-Type", "Host")
            .build();

    private Map<String, String> serverConfig = new HashMap<>();
    private DataStoreConfiguration dataStore;
    private MonitorConfiguration monitor = new MonitorConfiguration();
    private RoutingConfiguration routing = new RoutingConfiguration();
    private RoutingRulesConfiguration routingRules = new RoutingRulesConfiguration();
    private AuthenticationConfiguration authentication;
    private AuthorizationConfiguration authorization;
    private Map<String, UserConfiguration> presetUsers = new HashMap<>();
    private Map<String, String> pagePermissions = new HashMap<>();
    private BackendStateConfiguration backendState;
    private ClusterStatsConfiguration clusterStatsConfiguration;
    private List<String> extraWhitelistPaths = new ArrayList<>();
    private OAuth2GatewayCookieConfiguration oauth2GatewayCookieConfiguration = new OAuth2GatewayCookieConfiguration();
    private GatewayCookieConfiguration gatewayCookieConfiguration = new GatewayCookieConfiguration();
    private List<String> statementPaths = ImmutableList.of(V1_STATEMENT_PATH);
    private boolean includeClusterHostInResponse;
    private ProxyRequestConfiguration proxyRequestConfiguration = new ProxyRequestConfiguration();
    private ProxyResponseConfiguration proxyResponseConfiguration = new ProxyResponseConfiguration();
    private WriteBufferConfiguration writeBuffer = new WriteBufferConfiguration();
    private RequestAnalyzerConfig requestAnalyzerConfig = new RequestAnalyzerConfig();
    private UIConfiguration uiConfiguration = new UIConfiguration();
    private DatabaseCacheConfiguration databaseCache = new DatabaseCacheConfiguration();
    private ClientCertificateJwtAuthenticationConfiguration clientCertificateJwtAuthentication;

    // List of Modules with FQCN (Fully Qualified Class Name)
    private List<String> modules;

    // List of ManagedApps with FQCN (Fully Qualified Class Name)
    private List<String> managedApps;

    public HaGatewayConfiguration() {}

    public Map<String, String> getServerConfig()
    {
        return this.serverConfig;
    }

    public void setServerConfig(Map<String, String> serverConfig)
    {
        this.serverConfig = serverConfig;
    }

    public DataStoreConfiguration getDataStore()
    {
        return this.dataStore;
    }

    public void setDataStore(DataStoreConfiguration dataStore)
    {
        this.dataStore = dataStore;
    }

    public MonitorConfiguration getMonitor()
    {
        return this.monitor;
    }

    public void setMonitor(MonitorConfiguration monitor)
    {
        this.monitor = monitor;
    }

    public RoutingConfiguration getRouting()
    {
        return routing;
    }

    public void setRouting(RoutingConfiguration routing)
    {
        this.routing = routing;
    }

    public RoutingRulesConfiguration getRoutingRules()
    {
        return this.routingRules;
    }

    public void setRoutingRules(RoutingRulesConfiguration routingRules)
    {
        this.routingRules = routingRules;
    }

    public AuthenticationConfiguration getAuthentication()
    {
        return this.authentication;
    }

    public void setAuthentication(AuthenticationConfiguration authentication)
    {
        this.authentication = authentication;
    }

    public AuthorizationConfiguration getAuthorization()
    {
        return this.authorization;
    }

    public void setAuthorization(AuthorizationConfiguration authorization)
    {
        this.authorization = authorization;
    }

    public Map<String, UserConfiguration> getPresetUsers()
    {
        return this.presetUsers;
    }

    public void setPresetUsers(Map<String, UserConfiguration> presetUsers)
    {
        this.presetUsers = presetUsers;
    }

    public Map<String, String> getPagePermissions()
    {
        return this.pagePermissions;
    }

    public void setPagePermissions(Map<String, String> pagePermissions)
    {
        this.pagePermissions = pagePermissions;
    }

    public BackendStateConfiguration getBackendState()
    {
        return this.backendState;
    }

    public void setBackendState(BackendStateConfiguration backendState)
    {
        this.backendState = backendState;
    }

    public ClusterStatsConfiguration getClusterStatsConfiguration()
    {
        return this.clusterStatsConfiguration;
    }

    public void setClusterStatsConfiguration(ClusterStatsConfiguration clusterStatsConfiguration)
    {
        this.clusterStatsConfiguration = clusterStatsConfiguration;
    }

    public List<String> getExtraWhitelistPaths()
    {
        return this.extraWhitelistPaths;
    }

    public void setExtraWhitelistPaths(List<String> extraWhitelistPaths)
    {
        this.extraWhitelistPaths = extraWhitelistPaths;
    }

    public OAuth2GatewayCookieConfiguration getOauth2GatewayCookieConfiguration()
    {
        return oauth2GatewayCookieConfiguration;
    }

    public void setOauth2GatewayCookieConfiguration(OAuth2GatewayCookieConfiguration oauth2GatewayCookieConfiguration)
    {
        this.oauth2GatewayCookieConfiguration = oauth2GatewayCookieConfiguration;
    }

    public GatewayCookieConfiguration getGatewayCookieConfiguration()
    {
        return gatewayCookieConfiguration;
    }

    public void setGatewayCookieConfiguration(GatewayCookieConfiguration gatewayCookieConfiguration)
    {
        this.gatewayCookieConfiguration = gatewayCookieConfiguration;
    }

    public RequestAnalyzerConfig getRequestAnalyzerConfig()
    {
        return requestAnalyzerConfig;
    }

    public void setRequestAnalyzerConfig(RequestAnalyzerConfig requestAnalyzerConfig)
    {
        validateClientCertificateUserMapping(requestAnalyzerConfig);
        this.requestAnalyzerConfig = requestAnalyzerConfig;
    }

    public UIConfiguration getUiConfiguration()
    {
        return uiConfiguration;
    }

    public void setUiConfiguration(UIConfiguration uiConfiguration)
    {
        this.uiConfiguration = uiConfiguration;
    }

    public List<String> getModules()
    {
        return this.modules;
    }

    public void setModules(List<String> modules)
    {
        this.modules = modules;
    }

    public List<String> getManagedApps()
    {
        return this.managedApps;
    }

    public void setManagedApps(List<String> managedApps)
    {
        this.managedApps = managedApps;
    }

    public List<String> getStatementPaths()
    {
        return statementPaths;
    }

    public void setAdditionalStatementPaths(List<String> statementPaths)
    {
        // remove trailing slashes to ensure predictable behavior when splitting on "/"
        this.statementPaths = Streams.concat(
                ImmutableList.of(V1_STATEMENT_PATH).stream(),
                statementPaths.stream().peek(s -> validateStatementPath(s, statementPaths)).map(s -> s.replaceAll("/+$", ""))).toList();
    }

    public boolean isIncludeClusterHostInResponse()
    {
        return includeClusterHostInResponse;
    }

    public void setIncludeClusterHostInResponse(boolean includeClusterHostInResponse)
    {
        this.includeClusterHostInResponse = includeClusterHostInResponse;
    }

    public WriteBufferConfiguration getWriteBuffer()
    {
        return writeBuffer;
    }

    public void setWriteBuffer(WriteBufferConfiguration writeBuffer)
    {
        this.writeBuffer = writeBuffer;
    }

    public ProxyRequestConfiguration getProxyRequestConfiguration()
    {
        return this.proxyRequestConfiguration;
    }

    public void setProxyRequestConfiguration(ProxyRequestConfiguration proxyRequestConfiguration)
    {
        this.proxyRequestConfiguration = proxyRequestConfiguration;
    }

    public ProxyResponseConfiguration getProxyResponseConfiguration()
    {
        return this.proxyResponseConfiguration;
    }

    public void setProxyResponseConfiguration(ProxyResponseConfiguration proxyResponseConfiguration)
    {
        this.proxyResponseConfiguration = proxyResponseConfiguration;
    }

    public DatabaseCacheConfiguration getDatabaseCache()
    {
        return databaseCache;
    }

    public void setDatabaseCache(DatabaseCacheConfiguration databaseCache)
    {
        this.databaseCache = databaseCache;
    }

    public ClientCertificateJwtAuthenticationConfiguration getClientCertificateJwtAuthentication()
    {
        return clientCertificateJwtAuthentication;
    }

    public void setClientCertificateJwtAuthentication(ClientCertificateJwtAuthenticationConfiguration clientCertificateJwtAuthentication)
    {
        this.clientCertificateJwtAuthentication = clientCertificateJwtAuthentication;
    }

    // Cross-field check on the final state; must run after full deserialization since Jackson calls
    // setters in document order and checking inside a setter would depend on which field is set first.
    public void validate()
    {
        validateRulesExternalConfiguration();
        if (clientCertificateJwtAuthentication == null) {
            // Nothing reads these without the bridge block, so accepting them would silently do nothing
            if (optionalNonBlank(requestAnalyzerConfig.getClientCertificateIdentityField()).isPresent()
                    || optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingPattern()).isPresent()
                    || optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingFile()).isPresent()) {
                throw new HaGatewayConfigurationException("requestAnalyzerConfig client certificate settings have no effect without a clientCertificateJwtAuthentication block");
            }
            return;
        }
        String identityField = optionalNonBlank(requestAnalyzerConfig.getClientCertificateIdentityField())
                .orElseThrow(() -> new HaGatewayConfigurationException("clientCertificateIdentityField must be set when client certificate authentication is configured"));

        // A deny rule written against a whole DN never matches an extracted field, so refuse the combination
        if (!identityField.equalsIgnoreCase(SUBJECT_DN_FIELD)
                && UserMapping.createUserMapping(
                        optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingPattern()),
                        optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingFile()))
                .hasDenyRules()) {
            throw new HaGatewayConfigurationException(
                    "clientCertificateUserMappingFile contains \"allow\": false rules, which are matched against the whole certificate subject DN. " +
                            "Set clientCertificateIdentityField to " + SUBJECT_DN_FIELD + " so those rules apply, or rewrite them to match the extracted '" + identityField + "' value");
        }
    }

    private void validateRulesExternalConfiguration()
    {
        if (routingRules == null || routingRules.getRulesExternalConfiguration() == null) {
            return;
        }
        RulesExternalConfiguration rulesExternalConfiguration = routingRules.getRulesExternalConfiguration();
        Set<String> headerNames = new TreeSet<>(CASE_INSENSITIVE_ORDER);
        // Never include header values in error messages, since they can contain credentials
        rulesExternalConfiguration.getAdditionalHeaders().forEach((name, value) -> {
            if (name == null || !HEADER_NAME_PATTERN.matcher(name).matches()) {
                throw new HaGatewayConfigurationException("Header name '%s' in rulesExternalConfiguration.additionalHeaders is invalid".formatted(name));
            }
            // These headers are derived from the request to the external routing service itself
            if (RESERVED_HEADERS.contains(name)) {
                throw new HaGatewayConfigurationException("Header %s cannot be in rulesExternalConfiguration.additionalHeaders".formatted(name));
            }
            if (!headerNames.add(name)) {
                throw new HaGatewayConfigurationException("Header %s appears more than once in rulesExternalConfiguration.additionalHeaders".formatted(name));
            }
            if (value == null) {
                throw new HaGatewayConfigurationException("Value of header %s in rulesExternalConfiguration.additionalHeaders is null".formatted(name));
            }
            // Catches a trailing newline from a secret file, which is a common mistake
            if (value.chars().anyMatch(c -> (c < ' ' && c != '\t') || c == 0x7F)) {
                throw new HaGatewayConfigurationException("Value of header %s in rulesExternalConfiguration.additionalHeaders contains a control character".formatted(name));
            }
        });
    }

    private void validateStatementPath(String statementPath, List<String> statementPaths)
    {
        if (statementPath.startsWith(V1_STATEMENT_PATH) ||
                statementPaths.stream().filter(s -> !s.equals(statementPath)).anyMatch(s -> s.startsWith(statementPath))) {
            throw new HaGatewayConfigurationException("Statement paths cannot be prefixes of other statement paths");
        }
        if (!statementPath.startsWith("/")) {
            throw new HaGatewayConfigurationException("Statement paths must be absolute");
        }
    }

    private void validateClientCertificateUserMapping(RequestAnalyzerConfig requestAnalyzerConfig)
    {
        try {
            UserMapping.createUserMapping(
                    optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingPattern()),
                    optionalNonBlank(requestAnalyzerConfig.getClientCertificateUserMappingFile()));
        }
        catch (RuntimeException e) {
            throw new HaGatewayConfigurationException("Invalid client certificate user mapping configuration: " + e.getMessage());
        }
    }

    private static Optional<String> optionalNonBlank(String value)
    {
        return Optional.ofNullable(value).filter(v -> !v.isBlank());
    }

    public static class HaGatewayConfigurationException
            extends RuntimeException
    {
        public HaGatewayConfigurationException(String message)
        {
            super(message);
        }
    }
}
