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
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.trino.gateway.ha.handler.HttpUtils.V1_STATEMENT_PATH;
import static io.trino.gateway.ha.util.ConfigurationUtils.YAML_MAPPER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestHaGatewayConfiguration
{
    @Test
    void testDefaultStatementPaths()
    {
        HaGatewayConfiguration haGatewayConfiguration = new HaGatewayConfiguration();
        assertThat(haGatewayConfiguration.getStatementPaths()).containsOnly(V1_STATEMENT_PATH);
    }

    @Test
    void testAdditionalPath()
    {
        HaGatewayConfiguration haGatewayConfiguration = new HaGatewayConfiguration();
        List<String> additionalPaths = ImmutableList.of("/ui/api/insights/ide/statement/", "/v2/statement");
        haGatewayConfiguration.setAdditionalStatementPaths(additionalPaths);
        assertThat(haGatewayConfiguration.getStatementPaths())
                .containsAll(ImmutableList.of(V1_STATEMENT_PATH, "/ui/api/insights/ide/statement", "/v2/statement"));
    }

    @Test
    void testValidation()
    {
        HaGatewayConfiguration haGatewayConfiguration = new HaGatewayConfiguration();
        assertThatThrownBy(() -> haGatewayConfiguration.setAdditionalStatementPaths(ImmutableList.of("relative/path/")))
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Statement paths must be absolute");

        assertThatThrownBy(() -> haGatewayConfiguration.setAdditionalStatementPaths(ImmutableList.of("/v1/statement/additional")))
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Statement paths cannot be prefixes of other statement paths");

        assertThatThrownBy(() -> haGatewayConfiguration.setAdditionalStatementPaths(ImmutableList.of("/api/v2", "/api/v2/statement")))
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Statement paths cannot be prefixes of other statement paths");
    }

    @Test
    void testClientCertificateJwtAuthenticationDeserialization()
            throws Exception
    {
        String yaml =
                """
                requestAnalyzerConfig:
                  clientCertificateIdentityField: SUBJECT_DN
                  clientCertificateUserMappingPattern: (.*)@example.com
                clientCertificateJwtAuthentication:
                  jwtPrincipalClaim: preferred_username
                  jwtIssuer: trino-gateway-tests
                  jwtAudiences:
                    - trino
                    - backend
                  jwtKeyId: test-key
                  jwtSigningKeyPair:
                    privateKey: private.pem
                    publicKey: public.pem
                """;

        HaGatewayConfiguration configuration = YAML_MAPPER.readValue(yaml, HaGatewayConfiguration.class);

        assertThat(configuration.getRequestAnalyzerConfig().getClientCertificateIdentityField()).isEqualTo("SUBJECT_DN");
        assertThat(configuration.getRequestAnalyzerConfig().getClientCertificateUserMappingPattern()).isEqualTo("(.*)@example.com");
        assertThat(configuration.getClientCertificateJwtAuthentication()).isNotNull();
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtPrincipalClaim()).isEqualTo("preferred_username");
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtIssuer()).isEqualTo("trino-gateway-tests");
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtAudiences()).containsExactly("trino", "backend");
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtKeyId()).isEqualTo("test-key");
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtSigningKeyPair().getPrivateKey()).isEqualTo("private.pem");
        assertThat(configuration.getClientCertificateJwtAuthentication().getJwtSigningKeyPair().getPublicKey()).isEqualTo("public.pem");
    }

    @Test
    void testInvalidClientCertificateUserMappingConfiguration()
    {
        RequestAnalyzerConfig requestAnalyzerConfig = new RequestAnalyzerConfig();
        requestAnalyzerConfig.setClientCertificateIdentityField("CN");
        requestAnalyzerConfig.setClientCertificateUserMappingPattern("(.*)");
        requestAnalyzerConfig.setClientCertificateUserMappingFile("src/test/resources/auth/test-user-mapping.json");

        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        assertThatThrownBy(() -> configuration.setRequestAnalyzerConfig(requestAnalyzerConfig))
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessageContaining("Invalid client certificate user mapping configuration");
    }

    @Test
    void testAdditionalHeadersValidation()
    {
        assertThatCode(configurationWithAdditionalHeaders(List.of("Authorization"), Map.of("X-Routing-Token", "token"))::validate)
                .doesNotThrowAnyException();
        assertThatCode(configurationWithAdditionalHeaders(null, Map.of("X-Routing-Token", "token"))::validate)
                .doesNotThrowAnyException();

        assertThatCode(configurationWithAdditionalHeaders(List.of("Authorization"), Map.of("authorization", "Bearer token"))::validate)
                .doesNotThrowAnyException();
        assertThatCode(configurationWithAdditionalHeaders(List.of(), Map.of("X-Routing-Token", "first\tsecond"))::validate)
                .doesNotThrowAnyException();

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), ImmutableMap.of("X-Routing-Token", "secret-token", "x-routing-token", "secret-token"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header x-routing-token appears more than once in rulesExternalConfiguration.additionalHeaders");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("content-type", "text/plain"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header content-type cannot be in rulesExternalConfiguration.additionalHeaders");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("Content-Length", "0"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header Content-Length cannot be in rulesExternalConfiguration.additionalHeaders");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("host", "router.example.com"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header host cannot be in rulesExternalConfiguration.additionalHeaders");

        Map<String, String> nullValue = new HashMap<>();
        nullValue.put("X-Routing-Token", null);
        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), nullValue)::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Value of header X-Routing-Token in rulesExternalConfiguration.additionalHeaders is null");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("X-Routing-Token", "secret-token\n"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Value of header X-Routing-Token in rulesExternalConfiguration.additionalHeaders contains a control character");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("X-Routing-Token", "secret\u0001token"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Value of header X-Routing-Token in rulesExternalConfiguration.additionalHeaders contains a control character");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("X(Y)", "secret-token"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header name 'X(Y)' in rulesExternalConfiguration.additionalHeaders is invalid");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of(" ", "secret-token"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header name ' ' in rulesExternalConfiguration.additionalHeaders is invalid");

        assertThatThrownBy(configurationWithAdditionalHeaders(List.of(), Map.of("X-Routing Token", "secret-token"))::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessage("Header name 'X-Routing Token' in rulesExternalConfiguration.additionalHeaders is invalid");
    }

    @Test
    void testAdditionalHeadersDeserialization()
            throws Exception
    {
        String yaml =
                """
                routingRules:
                  rulesEngineEnabled: true
                  rulesType: EXTERNAL
                  rulesExternalConfiguration:
                    urlPath: https://router.example.com/gateway-rules
                    excludeHeaders:
                      - Authorization
                    additionalHeaders:
                      X-Routing-Token: token
                """;
        HaGatewayConfiguration configuration = YAML_MAPPER.readValue(yaml, HaGatewayConfiguration.class);
        assertThat(configuration.getRoutingRules().getRulesExternalConfiguration().getAdditionalHeaders())
                .containsExactly(Map.entry("X-Routing-Token", "token"));
        assertThatCode(configuration::validate).doesNotThrowAnyException();
    }

    private static HaGatewayConfiguration configurationWithAdditionalHeaders(List<String> excludeHeaders, Map<String, String> additionalHeaders)
    {
        RulesExternalConfiguration rulesExternalConfiguration = new RulesExternalConfiguration();
        rulesExternalConfiguration.setExcludeHeaders(excludeHeaders);
        rulesExternalConfiguration.setAdditionalHeaders(additionalHeaders);
        RoutingRulesConfiguration routingRulesConfiguration = new RoutingRulesConfiguration();
        routingRulesConfiguration.setRulesExternalConfiguration(rulesExternalConfiguration);
        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setRoutingRules(routingRulesConfiguration);
        return configuration;
    }

    @Test
    void testRequiresClientCertificateIdentityFieldWhenMappingConfigured()
    {
        RequestAnalyzerConfig requestAnalyzerConfig = new RequestAnalyzerConfig();
        requestAnalyzerConfig.setClientCertificateUserMappingPattern("(.*)@example\\.com");

        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setRequestAnalyzerConfig(requestAnalyzerConfig);
        configuration.setClientCertificateJwtAuthentication(new ClientCertificateJwtAuthenticationConfiguration());
        assertThatThrownBy(configuration::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessageContaining("clientCertificateIdentityField must be set");
    }

    @Test
    void testRejectsClientCertificateSettingsWithoutBridge()
    {
        RequestAnalyzerConfig requestAnalyzerConfig = new RequestAnalyzerConfig();
        requestAnalyzerConfig.setClientCertificateIdentityField("CN");
        requestAnalyzerConfig.setClientCertificateUserMappingPattern("(.*)@example\\.com");

        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setRequestAnalyzerConfig(requestAnalyzerConfig);

        assertThatThrownBy(configuration::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessageContaining("have no effect without a clientCertificateJwtAuthentication block");
    }

    @Test
    void testRequiresClientCertificateIdentityFieldWhenBridgeConfigured()
    {
        ClientCertificateJwtAuthenticationConfiguration authConfig = new ClientCertificateJwtAuthenticationConfiguration();
        authConfig.setJwtSigningKeyPair(new SelfSignKeyPairConfiguration(
                "src/test/resources/auth/test_private_key.pem",
                "src/test/resources/auth/test_public_key.pem"));

        HaGatewayConfiguration configuration = new HaGatewayConfiguration();
        configuration.setClientCertificateJwtAuthentication(authConfig);
        assertThatThrownBy(configuration::validate)
                .isInstanceOf(HaGatewayConfiguration.HaGatewayConfigurationException.class)
                .hasMessageContaining("clientCertificateIdentityField must be set");
    }

    @Test
    void testClientCertificateValidationIsOrderIndependent()
            throws Exception
    {
        String yamlBridgeFirst =
                """
                clientCertificateJwtAuthentication:
                  jwtSigningKeyPair:
                    privateKey: src/test/resources/auth/test_private_key.pem
                    publicKey: src/test/resources/auth/test_public_key.pem
                requestAnalyzerConfig:
                  clientCertificateIdentityField: CN
                """;

        HaGatewayConfiguration configuration = YAML_MAPPER.readValue(yamlBridgeFirst, HaGatewayConfiguration.class);

        assertThatCode(configuration::validate).doesNotThrowAnyException();
    }

    @Test
    void testUnknownPropertyIsRejected()
    {
        assertThatThrownBy(() -> YAML_MAPPER.readValue("unknownProperty: 1\n", HaGatewayConfiguration.class))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining("unknownProperty");
    }

    @Test
    void testQueryLinkTypeDefaultsToHashRoute()
            throws Exception
    {
        HaGatewayConfiguration withoutUiConfiguration = YAML_MAPPER.readValue("{}", HaGatewayConfiguration.class);
        assertThat(withoutUiConfiguration.getUiConfiguration().getQueryLinkType()).isEqualTo(QueryLinkType.HASH_ROUTE);

        String yaml =
                """
                uiConfiguration:
                  disablePages:
                    - routing-rules
                """;
        HaGatewayConfiguration withoutQueryLinkType = YAML_MAPPER.readValue(yaml, HaGatewayConfiguration.class);
        assertThat(withoutQueryLinkType.getUiConfiguration().getQueryLinkType()).isEqualTo(QueryLinkType.HASH_ROUTE);
    }
}
