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

import com.google.common.collect.ImmutableMap;
import io.airlift.log.Logger;
import io.airlift.units.Duration;
import io.trino.gateway.ha.config.RequestAnalyzerConfig;
import io.trino.gateway.ha.router.RoutingRulesLoader.LoadedRoutingRules;
import io.trino.gateway.ha.router.schema.RoutingSelectorResponse;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.weakref.jmx.Managed;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static io.airlift.concurrent.Threads.daemonThreadsNamed;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_QUERY_PROPERTIES;
import static io.trino.gateway.ha.handler.HttpUtils.TRINO_REQUEST_USER;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import static java.util.concurrent.Executors.newSingleThreadScheduledExecutor;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

/// Evaluates MVEL routing rules read from a [RoutingRulesStore]. FILE and DATABASE rules
/// share this class, so they load, compile, and validate rules the same way. Rules are
/// reloaded in the background every `rulesRefreshPeriod`. If a reload fails, the previously
/// loaded rules stay in use. Rules are evaluated by ascending priority; equal priorities keep
/// the store's order.
///
/// With `failOnInvalidRule`, a rule that is not valid fails the reload, and requests fail
/// until the first successful load. Without it, a rule that is not valid is logged and
/// skipped, the others still apply, and until the first successful load, requests are routed
/// by the routing group header. Disabled rules are neither checked nor evaluated.
public class RulesEngineRoutingGroupSelector
        implements RoutingGroupSelector, RoutingRulesEngine
{
    public static final String RESULTS_ROUTING_GROUP_KEY = "routingGroup";
    public static final String RESULTS_REJECT_REASON_KEY = "rejectReason";

    private static final Logger log = Logger.get(RulesEngineRoutingGroupSelector.class);

    private final RoutingRulesLoader rulesLoader;
    private final long refreshPeriodMillis;
    private final boolean failOnInvalidRule;
    private final boolean analyzeRequest;
    private final ScheduledExecutorService refreshExecutor;
    private final AtomicReference<Optional<List<RoutingRule>>> rules = new AtomicReference<>(Optional.empty());
    private final AtomicReference<Optional<String>> loadError = new AtomicReference<>(Optional.empty());
    private final RuleEvaluationErrors ruleEvaluationErrors = new RuleEvaluationErrors();
    private final AtomicLong refreshFailures = new AtomicLong();
    private final AtomicLong ruleEvaluationFailures = new AtomicLong();
    private final AtomicInteger skippedRulesCount = new AtomicInteger();
    private final AtomicLong lastSuccessfulRefreshMillis = new AtomicLong();
    private final AtomicBoolean started = new AtomicBoolean();

    public RulesEngineRoutingGroupSelector(
            RoutingRulesStore store,
            Duration rulesRefreshPeriod,
            RequestAnalyzerConfig requestAnalyzerConfig)
    {
        this(store, rulesRefreshPeriod, true, requestAnalyzerConfig);
    }

    public RulesEngineRoutingGroupSelector(
            RoutingRulesStore store,
            Duration rulesRefreshPeriod,
            boolean failOnInvalidRule,
            RequestAnalyzerConfig requestAnalyzerConfig)
    {
        this.rulesLoader = new RoutingRulesLoader(requireNonNull(store, "store is null"));
        this.refreshPeriodMillis = rulesRefreshPeriod.toMillis();
        this.failOnInvalidRule = failOnInvalidRule;
        this.analyzeRequest = requestAnalyzerConfig.isAnalyzeRequest();
        this.refreshExecutor = newSingleThreadScheduledExecutor(daemonThreadsNamed("routing-rules-refresh"));
    }

    @PostConstruct
    public void start()
    {
        if (started.compareAndSet(false, true)) {
            refresh();
            refreshExecutor.scheduleWithFixedDelay(this::refresh, refreshPeriodMillis, refreshPeriodMillis, MILLISECONDS);
        }
    }

    @PreDestroy
    public void stop()
    {
        refreshExecutor.shutdownNow();
    }

    @Override
    public Future<?> triggerRefresh()
    {
        return refreshExecutor.submit(this::refresh);
    }

    @Override
    public Map<String, String> getRuleEvaluationErrors()
    {
        return ruleEvaluationErrors.snapshot();
    }

    @Override
    public Optional<String> getLoadError()
    {
        return loadError.get();
    }

    @Override
    public RoutingSelectorResponse findRoutingDestination(HttpServletRequest request)
    {
        Optional<List<RoutingRule>> currentRules = rules.get();
        if (currentRules.isEmpty()) {
            if (failOnInvalidRule) {
                throw new IllegalStateException("Routing rules are not loaded");
            }
            return new RoutingSelectorResponse(request.getHeader(ROUTING_GROUP_HEADER));
        }

        Map<String, String> result = new HashMap<>();
        Map<String, Object> state = new HashMap<>();

        Map<String, Object> data;
        if (analyzeRequest) {
            TrinoQueryProperties trinoQueryProperties = (TrinoQueryProperties) request.getAttribute(TRINO_QUERY_PROPERTIES);
            TrinoRequestUser trinoRequestUser = (TrinoRequestUser) request.getAttribute(TRINO_REQUEST_USER);
            data = ImmutableMap.of("request", request, TRINO_QUERY_PROPERTIES, trinoQueryProperties, TRINO_REQUEST_USER, trinoRequestUser);
        }
        else {
            data = ImmutableMap.of("request", request);
        }

        for (RoutingRule rule : currentRules.get()) {
            try {
                if (rule.evaluateCondition(data, state)) {
                    log.debug(
                            "%s evaluated to true on request: %s",
                            rule,
                            OAuth2RoutingUtils.redactForLog(request.getRequestURI(), request.getQueryString()));
                    rule.evaluateAction(result, data, state);
                }
            }
            catch (RuntimeException e) {
                ruleEvaluationFailures.incrementAndGet();
                String error = requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
                // Logging every failure would write a stack trace per query on the request threads
                if (ruleEvaluationErrors.record(rule.getName(), error, () -> isCurrent(currentRules.get()))) {
                    log.warn(e, "Routing rule '%s' failed to evaluate. Further failures of this rule are logged at DEBUG until the rule changes", rule.getName());
                }
                else {
                    log.debug(e, "Routing rule '%s' failed to evaluate", rule.getName());
                }
                // Routing as if the failing rule did not exist could bypass a rule that rejects the query
                throw e;
            }
        }
        return new RoutingSelectorResponse(result.get(RESULTS_ROUTING_GROUP_KEY), ImmutableMap.of(), result.get(RESULTS_REJECT_REASON_KEY));
    }

    private boolean isCurrent(List<RoutingRule> evaluatedRules)
    {
        return rules.get().orElse(null) == evaluatedRules;
    }

    private void refresh()
    {
        try {
            LoadedRoutingRules loadedRules = rulesLoader.load();
            List<RoutingRule> loaded = loadedRules.rules();
            skippedRulesCount.set(loadedRules.skippedRulesCount());
            if (failOnInvalidRule && loadedRules.skippedRulesCount() > 0) {
                throw new IllegalStateException("%d routing rules are not valid".formatted(loadedRules.skippedRulesCount()));
            }
            Optional<List<RoutingRule>> previous = rules.get();
            if (previous.isEmpty() || !previous.get().equals(loaded)) {
                rules.set(Optional.of(loaded));
                ruleEvaluationErrors.clear(loadedRules.changedOrRemovedRuleNames());
                log.info("%s %d routing rules", previous.isEmpty() ? "Loaded" : "Reloaded", loaded.size());
            }
            lastSuccessfulRefreshMillis.set(System.currentTimeMillis());
            loadError.set(Optional.empty());
        }
        catch (Throwable e) {
            // Catch Throwable to prevent an Error from canceling future scheduled runs
            refreshFailures.incrementAndGet();
            loadError.set(Optional.of(requireNonNullElse(e.getMessage(), e.getClass().getSimpleName())));
            if (rules.get().isEmpty() && failOnInvalidRule) {
                log.error(e, "Failed to load routing rules, requests fail until a refresh succeeds");
            }
            else if (rules.get().isEmpty()) {
                log.error(e, "Failed to load routing rules, routing by the %s header until a refresh succeeds", ROUTING_GROUP_HEADER);
            }
            else {
                log.warn(e, "Failed to refresh routing rules (failure #%d), keeping the previously loaded rules", refreshFailures.get());
            }
        }
    }

    @Managed
    public long getRefreshFailures()
    {
        return refreshFailures.get();
    }

    @Managed
    public long getRuleEvaluationFailures()
    {
        return ruleEvaluationFailures.get();
    }

    @Managed
    public long getSecondsSinceLastSuccessfulRefresh()
    {
        long lastRefresh = lastSuccessfulRefreshMillis.get();
        if (lastRefresh == 0) {
            return -1; // No successful refresh yet
        }
        return (System.currentTimeMillis() - lastRefresh) / 1000;
    }

    @Managed
    public int getLoadedRulesCount()
    {
        return rules.get().map(List::size).orElse(0);
    }

    @Managed
    public int getSkippedRulesCount()
    {
        return skippedRulesCount.get();
    }

    // For testing
    Optional<List<RoutingRule>> getCurrentRules()
    {
        return rules.get();
    }
}
