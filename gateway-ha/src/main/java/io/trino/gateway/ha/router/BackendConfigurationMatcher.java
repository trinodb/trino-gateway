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

import io.trino.gateway.ha.config.ProxyBackendConfiguration;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public final class BackendConfigurationMatcher
{
    private BackendConfigurationMatcher() {}

    public static Optional<ProxyBackendConfiguration> findBackendConfiguration(List<ProxyBackendConfiguration> backends, String backendUrl)
    {
        // Several Trino clusters can share a proxyTo, so prefer an active one.
        Comparator<ProxyBackendConfiguration> activeFirst = Comparator.comparing(backend -> !backend.isActive());
        // An exact proxyTo wins over a Trino cluster on the same host with a base path. The query
        // history, query ID cache, and OAuth2 pin store only the scheme and authority, so clusters
        // behind one host with different base paths cannot otherwise be told apart.
        Optional<ProxyBackendConfiguration> exact = backends.stream()
                .filter(backend -> backendUrl.equals(backend.getProxyTo()))
                .min(activeFirst);
        if (exact.isPresent()) {
            return exact;
        }
        String target = schemeAndAuthority(backendUrl);
        return backends.stream()
                .filter(backend -> schemeAndAuthority(backend.getProxyTo()).equals(target))
                .min(activeFirst);
    }

    public static String schemeAndAuthority(String url)
    {
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() != null && uri.getAuthority() != null) {
                return (uri.getScheme() + "://" + uri.getAuthority()).toLowerCase(Locale.ROOT);
            }
        }
        catch (IllegalArgumentException e) {
            // Not a parseable URL (e.g. a bare host); fall back to a case-insensitive literal match.
        }
        return url.toLowerCase(Locale.ROOT);
    }
}
