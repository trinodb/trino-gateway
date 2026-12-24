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

import com.google.common.collect.ImmutableListMultimap;
import io.airlift.http.client.HeaderName;
import io.trino.gateway.proxyserver.ProxyResponseHandler.ProxyResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.trino.gateway.proxyserver.InfoUriRewriter.SEARCH_LIMIT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

final class TestInfoUriRewriter
{
    private static final String QUERY_ID = "20261210_232744_00012_abcde";
    private static final String NEXT_URI = "https://gateway.example.com/v1/statement/executing/" + QUERY_ID + "/x/1";

    @Test
    void testAddsQueryIdToTrino483Link()
    {
        assertThat(rewrite(queryResults("https://gateway.example.com:8443/ui#/queries/" + QUERY_ID)))
                .isEqualTo(queryResults("https://gateway.example.com:8443/ui/?queryId=" + QUERY_ID + "#/queries/" + QUERY_ID));
    }

    @Test
    void testAddsQueryIdToLinkWithTrailingSlashAndBasePath()
    {
        assertThat(rewrite(queryResults("https://gateway.example.com/trino/ui/#/queries/" + QUERY_ID)))
                .isEqualTo(queryResults("https://gateway.example.com/trino/ui/?queryId=" + QUERY_ID + "#/queries/" + QUERY_ID));
    }

    @Test
    void testAddsQueryIdToFormattedJson()
    {
        String body = "{\n  \"id\" : \"%s\",\n  \"infoUri\" : \"https://gateway.example.com/ui#/queries/%s\"\n}".formatted(QUERY_ID, QUERY_ID);

        assertThat(rewrite(body))
                .isEqualTo("{\n  \"id\" : \"%s\",\n  \"infoUri\" : \"https://gateway.example.com/ui/?queryId=%s#/queries/%s\"\n}".formatted(QUERY_ID, QUERY_ID, QUERY_ID));
    }

    @Test
    void testAddQueryIdIsIdempotent()
    {
        String once = rewrite(queryResults("https://gateway.example.com/ui#/queries/" + QUERY_ID));

        assertThat(rewrite(once)).isEqualTo(once);
    }

    @Test
    void testLeavesOtherLinksUnchanged()
    {
        for (String infoUri : List.of(
                "https://gateway.example.com/ui/query.html?" + QUERY_ID,
                "https://gateway.example.com/ui/?x=1#/queries/" + QUERY_ID,
                "https://gateway.example.com/ui#/workers/node-1",
                "https://gateway.example.com/ui#/queries/not-a-query-id",
                "https://gateway.example.com/other#/queries/" + QUERY_ID,
                "/ui#/queries/" + QUERY_ID,
                "https://gateway.example.com/ui#/queries/" + QUERY_ID + " with spaces")) {
            byte[] body = queryResults(infoUri).getBytes(UTF_8);
            assertThat(InfoUriRewriter.addQueryIdParameter(body)).as(infoUri).isEmpty();
        }
    }

    @Test
    void testLeavesBodiesWithoutInfoUriUnchanged()
    {
        byte[] body = "{\"id\":\"x\"}".getBytes(UTF_8);
        byte[] binary = {(byte) 0x28, (byte) 0xB5, (byte) 0x2F, (byte) 0xFD, (byte) 0x00, (byte) 0xFF};
        byte[] empty = new byte[0];

        assertThat(InfoUriRewriter.addQueryIdParameter(body)).isEmpty();
        assertThat(InfoUriRewriter.addQueryIdParameter(binary)).isEmpty();
        assertThat(InfoUriRewriter.addQueryIdParameter(empty)).isEmpty();
        assertThat(InfoUriRewriter.addQueryIdParameter(null)).isEmpty();
    }

    @Test
    void testOnlyRewritesTheFirstInfoUri()
    {
        // A MAP column can put an "infoUri" key in the rows, after the top-level field
        String body = "{\"id\":\"" + QUERY_ID + "\",\"infoUri\":\"https://gateway.example.com/ui/query.html?" + QUERY_ID + "\","
                + "\"data\":[[{\"infoUri\":\"https://other.example.com/ui#/queries/" + QUERY_ID + "\"}]]}";

        assertThat(rewrite(body)).isEqualTo(body);
    }

    @Test
    void testKeepsTheRestOfALargeBody()
    {
        String rows = ",\"data\":[[\"" + "é".repeat(100_000) + "\"]]}";
        String body = queryResults("https://gateway.example.com/ui#/queries/" + QUERY_ID).replaceFirst("}$", rows);

        assertThat(rewrite(body))
                .isEqualTo(queryResults("https://gateway.example.com/ui/?queryId=" + QUERY_ID + "#/queries/" + QUERY_ID).replaceFirst("}$", rows));
    }

    @Test
    void testIgnoresInfoUriBeyondTheSearchLimit()
    {
        String padding = "x".repeat(SEARCH_LIMIT);
        byte[] body = ("{\"padding\":\"" + padding + "\",\"infoUri\":\"https://gateway.example.com/ui#/queries/" + QUERY_ID + "\"}").getBytes(UTF_8);

        assertThat(InfoUriRewriter.addQueryIdParameter(body)).isEmpty();
    }

    @Test
    void testRewrittenResponseDropsContentLength()
    {
        byte[] body = queryResults("https://gateway.example.com/ui#/queries/" + QUERY_ID).getBytes(UTF_8);
        ProxyResponse response = new ProxyResponse(200, headers(body.length), body);

        ProxyResponse rewritten = ProxyRequestHandler.addQueryIdToInfoUri(response);

        assertThat(new String(rewritten.body(), UTF_8)).contains("/ui/?queryId=" + QUERY_ID + "#/queries/" + QUERY_ID);
        assertThat(rewritten.headers().keySet()).containsExactly(HeaderName.of("Content-Type"));
    }

    @Test
    void testUnchangedOrFailedResponseIsReturnedAsIs()
    {
        byte[] oldLink = queryResults("https://gateway.example.com/ui/query.html?" + QUERY_ID).getBytes(UTF_8);
        ProxyResponse unchanged = new ProxyResponse(200, headers(oldLink.length), oldLink);
        byte[] newLink = queryResults("https://gateway.example.com/ui#/queries/" + QUERY_ID).getBytes(UTF_8);
        ProxyResponse failed = new ProxyResponse(500, headers(newLink.length), newLink);

        assertThat(ProxyRequestHandler.addQueryIdToInfoUri(unchanged)).isSameAs(unchanged);
        assertThat(ProxyRequestHandler.addQueryIdToInfoUri(failed)).isSameAs(failed);
    }

    private static String rewrite(String body)
    {
        return InfoUriRewriter.addQueryIdParameter(body.getBytes(UTF_8))
                .map(rewritten -> new String(rewritten, UTF_8))
                .orElse(body);
    }

    private static String queryResults(String infoUri)
    {
        return "{\"id\":\"" + QUERY_ID + "\",\"infoUri\":\"" + infoUri + "\",\"nextUri\":\"" + NEXT_URI + "\"}";
    }

    private static ImmutableListMultimap<HeaderName, String> headers(int contentLength)
    {
        return ImmutableListMultimap.of(
                HeaderName.of("Content-Type"), "application/json",
                HeaderName.of("Content-Length"), String.valueOf(contentLength));
    }
}
