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

import com.google.common.collect.ImmutableMap;

import java.util.List;
import java.util.Map;

public class RulesExternalConfiguration
{
    private String urlPath;
    private List<String> excludeHeaders;
    private boolean propagateErrors;
    private Map<String, String> additionalHeaders = ImmutableMap.of();

    public String getUrlPath()
    {
        return urlPath;
    }

    public void setUrlPath(String urlPath)
    {
        this.urlPath = urlPath;
    }

    public List<String> getExcludeHeaders()
    {
        return this.excludeHeaders;
    }

    public void setExcludeHeaders(List<String> excludeHeaders)
    {
        this.excludeHeaders = excludeHeaders;
    }

    public boolean isPropagateErrors()
    {
        return this.propagateErrors;
    }

    public void setPropagateErrors(boolean propagateErrors)
    {
        this.propagateErrors = propagateErrors;
    }

    public Map<String, String> getAdditionalHeaders()
    {
        return additionalHeaders;
    }

    public void setAdditionalHeaders(Map<String, String> additionalHeaders)
    {
        this.additionalHeaders = additionalHeaders == null ? ImmutableMap.of() : additionalHeaders;
    }
}
