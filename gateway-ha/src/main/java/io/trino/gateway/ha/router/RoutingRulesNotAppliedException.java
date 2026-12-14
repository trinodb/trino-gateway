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

import java.util.List;

/// A routing rule change was saved, but the rules failed to load afterwards, for example because
/// another stored rule is not valid, so routing does not use the change yet.
/// Callers must not report the change itself as failed.
public class RoutingRulesNotAppliedException
        extends RuntimeException
{
    private final List<RoutingRule> rules;

    public RoutingRulesNotAppliedException(String ruleName, String loadError, List<RoutingRule> rules)
    {
        super("Routing rule '%s' was saved, but the routing rules are not applied: %s".formatted(ruleName, loadError));
        this.rules = ImmutableList.copyOf(rules);
    }

    /// The stored rules, including the change
    public List<RoutingRule> getRules()
    {
        return rules;
    }
}
