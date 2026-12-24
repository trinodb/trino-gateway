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

import io.airlift.log.Logger;

import java.net.URI;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.trino.gateway.ha.handler.ProxyUtils.QUERY_ID_REGEX;
import static java.nio.charset.StandardCharsets.ISO_8859_1;

/// Adds the query ID to the query string of the `infoUri` in a Trino statement response.
///
/// Trino 483 and later link to the query page as `https://host/ui#/queries/<queryId>`. A browser
/// never sends the fragment, so the gateway receives `GET /ui` without a query ID and routes it to
/// any Trino cluster of the routing group. Rewriting the link to
/// `https://host/ui/?queryId=<queryId>#/queries/<queryId>` makes the browser send the query ID,
/// which the query ID routing finds, while the Web UI still opens the query from the fragment.
/// The path gets a trailing slash, so the redirect from `/ui` to `/ui/` cannot drop the query string.
///
/// Any other `infoUri`, such as `/ui/query.html?<queryId>` of Trino 482 and earlier, or one that
/// already has a query string, is left unchanged.
final class InfoUriRewriter
{
    private static final Logger log = Logger.get(InfoUriRewriter.class);

    /// `infoUri` is a top-level field before `data`, so only the start of the body is searched.
    /// This also keeps an `infoUri` key inside the rows of a large result from being matched.
    static final int SEARCH_LIMIT = 8192;

    /// Captures the value of the first `infoUri` field. A URI contains no `"` or `\`, so a value
    /// with either is not matched and stays unchanged.
    private static final Pattern INFO_URI_VALUE = Pattern.compile("\"infoUri\"\\s*:\\s*\"([^\"\\\\]*)\"");

    private static final Pattern UI_QUERY_FRAGMENT = Pattern.compile("/queries/(" + QUERY_ID_REGEX + ")");

    private InfoUriRewriter() {}

    /// Returns the body with the query ID added to its `infoUri`, or empty if the body has no
    /// `infoUri` to rewrite.
    static Optional<byte[]> addQueryIdParameter(byte[] body)
    {
        if (body == null || body.length == 0) {
            return Optional.empty();
        }
        // ISO-8859-1 maps each byte to one character, so string offsets are byte offsets, and the
        // ASCII of a URI matches as is
        String head = new String(body, 0, Math.min(body.length, SEARCH_LIMIT), ISO_8859_1);
        Matcher matcher = INFO_URI_VALUE.matcher(head);
        if (!matcher.find()) {
            return Optional.empty();
        }
        Optional<String> rewritten = addQueryIdParameter(matcher.group(1));
        if (rewritten.isEmpty()) {
            return Optional.empty();
        }
        byte[] replacement = rewritten.get().getBytes(ISO_8859_1);
        int start = matcher.start(1);
        int end = matcher.end(1);
        byte[] result = new byte[body.length - (end - start) + replacement.length];
        System.arraycopy(body, 0, result, 0, start);
        System.arraycopy(replacement, 0, result, start, replacement.length);
        System.arraycopy(body, end, result, start + replacement.length, body.length - end);
        return Optional.of(result);
    }

    private static Optional<String> addQueryIdParameter(String infoUri)
    {
        try {
            URI uri = URI.create(infoUri);
            String path = uri.getRawPath();
            String fragment = uri.getRawFragment();
            if (uri.getScheme() == null || uri.getRawAuthority() == null || uri.getRawQuery() != null || fragment == null
                    || path == null || !(path.endsWith("/ui") || path.endsWith("/ui/"))) {
                return Optional.empty();
            }
            Matcher matcher = UI_QUERY_FRAGMENT.matcher(fragment);
            if (!matcher.matches()) {
                return Optional.empty();
            }
            return Optional.of("%s://%s%s?queryId=%s#%s".formatted(
                    uri.getScheme(),
                    uri.getRawAuthority(),
                    path.endsWith("/") ? path : path + "/",
                    matcher.group(1),
                    fragment));
        }
        catch (IllegalArgumentException e) {
            log.debug(e, "Failed to parse infoUri, leaving it unchanged: %s", infoUri);
            return Optional.empty();
        }
    }
}
