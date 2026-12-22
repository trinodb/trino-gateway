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
import io.trino.gateway.ha.domain.RoutingRule;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.trino.gateway.ha.util.ConfigurationUtils.YAML_MAPPER;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/// File-based implementation of [RoutingRulesStore].
/// Reads and writes routing rules from a YAML configuration file.
public class FileRoutingRulesStore
        implements RoutingRulesStore
{
    private final String rulesConfigPath;

    public FileRoutingRulesStore(String rulesConfigPath)
    {
        this.rulesConfigPath = rulesConfigPath;
    }

    @Override
    public List<RoutingRule> getRoutingRules()
    {
        ImmutableList.Builder<RoutingRule> routingRulesBuilder = ImmutableList.builder();
        try {
            String content = Files.readString(Path.of(rulesConfigPath), UTF_8);
            JsonParser parser = YAML_MAPPER.createParser(content);
            while (parser.nextToken() != null) {
                RoutingRule routingRule = YAML_MAPPER.readValue(parser, RoutingRule.class);
                routingRulesBuilder.add(routingRule);
            }
            return routingRulesBuilder.build();
        }
        catch (IOException | JacksonException e) {
            throw new RuntimeException("Failed to read or parse routing rules configuration from path: " + rulesConfigPath, e);
        }
    }

    @Override
    public synchronized void updateRoutingRule(RoutingRule routingRule)
    {
        List<RoutingRule> currentRoutingRulesList = getRoutingRules();
        requireRuleExists(currentRoutingRulesList, routingRule.name());
        writeRoutingRules(currentRoutingRulesList.stream()
                .map(rule -> rule.name().equals(routingRule.name()) ? routingRule : rule)
                .collect(toImmutableList()));
    }

    @Override
    public synchronized void createRoutingRule(RoutingRule routingRule)
    {
        List<RoutingRule> currentRoutingRulesList = getRoutingRules();
        if (containsRule(currentRoutingRulesList, routingRule.name())) {
            throw new IllegalArgumentException("Routing rule already exists: " + routingRule.name());
        }
        writeRoutingRules(ImmutableList.<RoutingRule>builder()
                .addAll(currentRoutingRulesList)
                .add(routingRule)
                .build());
    }

    @Override
    public synchronized void deleteRoutingRule(String name)
    {
        List<RoutingRule> currentRoutingRulesList = getRoutingRules();
        requireRuleExists(currentRoutingRulesList, name);
        writeRoutingRules(currentRoutingRulesList.stream()
                .filter(rule -> !rule.name().equals(name))
                .collect(toImmutableList()));
    }

    private void writeRoutingRules(List<RoutingRule> routingRules)
    {
        Path path = Path.of(rulesConfigPath);
        try (FileChannel fileChannel = FileChannel.open(path, WRITE, READ);
                FileLock lock = fileChannel.lock()) {
            StringBuilder yamlContent = new StringBuilder();
            for (RoutingRule rule : routingRules) {
                ObjectNode ruleNode = YAML_MAPPER.valueToTree(rule);
                // Rules files that do not use the flag keep their format when a rule is changed through the API
                if (rule.enabled()) {
                    ruleNode.remove("enabled");
                }
                yamlContent.append(YAML_MAPPER.writeValueAsString(ruleNode));
            }
            Files.writeString(path, yamlContent.toString(), UTF_8);
        }
        catch (IOException | JacksonException e) {
            throw new RuntimeException("Failed to parse or update routing rules configuration from path: " + rulesConfigPath, e);
        }
    }

    private static void requireRuleExists(List<RoutingRule> routingRules, String name)
    {
        if (!containsRule(routingRules, name)) {
            throw new IllegalArgumentException("Routing rule not found: " + name);
        }
    }

    private static boolean containsRule(List<RoutingRule> routingRules, String name)
    {
        return routingRules.stream().anyMatch(rule -> rule.name().equals(name));
    }
}
