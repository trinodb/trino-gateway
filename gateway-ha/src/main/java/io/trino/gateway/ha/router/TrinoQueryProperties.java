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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Maps;
import io.airlift.compress.v3.MalformedInputException;
import io.airlift.compress.v3.zstd.ZstdDecompressor;
import io.airlift.json.JsonCodec;
import io.airlift.log.Logger;
import io.trino.grammar.sql.SqlBaseLexer;
import io.trino.sql.ExpressionFormatter;
import io.trino.sql.SqlFormatter;
import io.trino.sql.parser.ParsingException;
import io.trino.sql.parser.SqlParser;
import io.trino.sql.tree.AddColumn;
import io.trino.sql.tree.Analyze;
import io.trino.sql.tree.Call;
import io.trino.sql.tree.Comment;
import io.trino.sql.tree.CreateBranch;
import io.trino.sql.tree.CreateCatalog;
import io.trino.sql.tree.CreateMaterializedView;
import io.trino.sql.tree.CreateSchema;
import io.trino.sql.tree.CreateTable;
import io.trino.sql.tree.CreateTableAsSelect;
import io.trino.sql.tree.CreateView;
import io.trino.sql.tree.DefaultTraversalVisitor;
import io.trino.sql.tree.DropBranch;
import io.trino.sql.tree.DropCatalog;
import io.trino.sql.tree.DropColumn;
import io.trino.sql.tree.DropDefaultValue;
import io.trino.sql.tree.DropMaterializedView;
import io.trino.sql.tree.DropNotNullConstraint;
import io.trino.sql.tree.DropSchema;
import io.trino.sql.tree.DropTable;
import io.trino.sql.tree.DropView;
import io.trino.sql.tree.Execute;
import io.trino.sql.tree.ExecuteImmediate;
import io.trino.sql.tree.Expression;
import io.trino.sql.tree.FastForwardBranch;
import io.trino.sql.tree.Identifier;
import io.trino.sql.tree.Insert;
import io.trino.sql.tree.LongLiteral;
import io.trino.sql.tree.MaterializedViewExecute;
import io.trino.sql.tree.Node;
import io.trino.sql.tree.NodeLocation;
import io.trino.sql.tree.OrderBy;
import io.trino.sql.tree.Parameter;
import io.trino.sql.tree.QualifiedName;
import io.trino.sql.tree.Query;
import io.trino.sql.tree.QuerySpecification;
import io.trino.sql.tree.RefreshMaterializedView;
import io.trino.sql.tree.RefreshView;
import io.trino.sql.tree.RenameColumn;
import io.trino.sql.tree.RenameMaterializedView;
import io.trino.sql.tree.RenameSchema;
import io.trino.sql.tree.RenameTable;
import io.trino.sql.tree.RenameView;
import io.trino.sql.tree.SetAuthorizationStatement;
import io.trino.sql.tree.SetColumnType;
import io.trino.sql.tree.SetDefaultValue;
import io.trino.sql.tree.SetProperties;
import io.trino.sql.tree.ShowBranches;
import io.trino.sql.tree.ShowColumns;
import io.trino.sql.tree.ShowCreate;
import io.trino.sql.tree.ShowSchemas;
import io.trino.sql.tree.ShowTables;
import io.trino.sql.tree.SimpleGroupBy;
import io.trino.sql.tree.SortItem;
import io.trino.sql.tree.Statement;
import io.trino.sql.tree.StringLiteral;
import io.trino.sql.tree.Table;
import io.trino.sql.tree.TableFunctionInvocation;
import io.trino.sql.tree.TruncateTable;
import io.trino.sql.tree.WithQuery;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.MediaType;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Token;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.io.BaseEncoding.base64Url;
import static io.airlift.json.JsonCodec.jsonCodec;
import static java.lang.Math.toIntExact;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

public class TrinoQueryProperties
{
    public static final String TRINO_CATALOG_HEADER_NAME = "X-Trino-Catalog";
    public static final String TRINO_SCHEMA_HEADER_NAME = "X-Trino-Schema";
    public static final String TRINO_PREPARED_STATEMENT_HEADER_NAME = "X-Trino-Prepared-Statement";
    public static final String UNQUALIFIED_CATALOG = "catalog";
    public static final String UNQUALIFIED_SCHEMA = "schema";
    public static final String UNQUALIFIED_TABLE = "table";
    public static final String UNQUALIFIED_FUNCTION = "function";
    public static final String UNQUALIFIED_PROCEDURE = "procedure";

    // Same splitting as io.trino.server.HttpRequestSessionContextFactory: proxies that merge repeated headers
    // join them with ", ", so entries and the name=value halves are trimmed and empty entries dropped.
    private static final Splitter HEADER_ENTRY_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();
    private static final Splitter HEADER_NAME_VALUE_SPLITTER = Splitter.on('=').trimResults();

    // Deeply nested statements make the SQL parser retain large amounts of memory,
    // far below the limit at which it fails with a stack overflow
    static final int MAX_NESTING_DEPTH = 1000;
    private static final long NESTING_DEPTH_WARNING_INTERVAL_MILLIS = TimeUnit.MINUTES.toMillis(1);
    private static final AtomicLong LAST_NESTING_DEPTH_WARNING_MILLIS = new AtomicLong();

    // The tokens before FUNCTION that start a SQL routine, rather than a column named function
    private static final Set<Integer> ROUTINE_PREFIXES = ImmutableSet.of(SqlBaseLexer.CREATE, SqlBaseLexer.REPLACE, SqlBaseLexer.WITH);

    private final Logger log = Logger.get(TrinoQueryProperties.class);
    private final boolean isClientsUseV2Format;
    private final int maxBodySize;
    private final Optional<String> defaultCatalog;
    private final Optional<String> defaultSchema;
    private final ZstdDecompressor decompressor = ZstdDecompressor.create();

    private String body = "";
    private String queryType = "";
    private String resourceGroupQueryType = "";
    private Set<QualifiedName> tables = ImmutableSet.of();
    private Set<String> catalogs = ImmutableSet.of();
    private Set<String> schemas = ImmutableSet.of();
    private Set<String> catalogSchemas = ImmutableSet.of();
    private boolean isNewQuerySubmission;
    private Optional<String> errorMessage = Optional.empty();
    private Optional<String> queryId = Optional.empty();
    private Map<String, Set<String>> unqualifiedNames = ImmutableMap.of();
    private Optional<String> boundBody = Optional.empty();

    @JsonCreator
    public TrinoQueryProperties(
            @JsonProperty("body") String body,
            @JsonProperty("queryType") String queryType,
            @JsonProperty("resourceGroupQueryType") String resourceGroupQueryType,
            @JsonProperty("tables") List<String> tables,
            @JsonProperty("defaultCatalog") Optional<String> defaultCatalog,
            @JsonProperty("defaultSchema") Optional<String> defaultSchema,
            @JsonProperty("catalogs") Set<String> catalogs,
            @JsonProperty("schemas") Set<String> schemas,
            @JsonProperty("catalogSchemas") Set<String> catalogSchemas,
            @JsonProperty("isNewQuerySubmission") boolean isNewQuerySubmission,
            @JsonProperty("errorMessage") Optional<String> errorMessage,
            @JsonProperty("unqualifiedNames") Map<String, Set<String>> unqualifiedNames,
            @JsonProperty("boundBody") Optional<String> boundBody)
    {
        this.body = requireNonNullElse(body, "");
        this.queryType = requireNonNullElse(queryType, "");
        this.resourceGroupQueryType = resourceGroupQueryType;
        List<String> defaultTables = ImmutableList.of();
        this.tables = requireNonNullElse(tables, defaultTables).stream().map(this::parseIdentifierStringToQualifiedName).collect(Collectors.toSet());
        this.defaultCatalog = requireNonNullElse(defaultCatalog, Optional.empty());
        this.defaultSchema = requireNonNullElse(defaultSchema, Optional.empty());
        this.catalogs = requireNonNullElse(catalogs, ImmutableSet.of());
        this.schemas = requireNonNullElse(schemas, ImmutableSet.of());
        this.catalogSchemas = requireNonNullElse(catalogSchemas, ImmutableSet.of());
        this.isNewQuerySubmission = isNewQuerySubmission;
        this.errorMessage = requireNonNullElse(errorMessage, Optional.empty());
        this.unqualifiedNames = ImmutableMap.copyOf(Maps.transformValues(
                requireNonNullElse(unqualifiedNames, ImmutableMap.<String, Set<String>>of()),
                names -> ImmutableSet.copyOf(requireNonNullElse(names, ImmutableSet.of()))));
        this.boundBody = requireNonNullElse(boundBody, Optional.empty());
        isClientsUseV2Format = false;
        maxBodySize = -1;
    }

    public TrinoQueryProperties()
    {
        this("",
                "",
                "",
                ImmutableList.of(),
                Optional.empty(),
                Optional.empty(),
                ImmutableSet.of(),
                ImmutableSet.of(),
                ImmutableSet.of(),
                false,
                Optional.empty(),
                ImmutableMap.of(),
                Optional.empty());
    }

    public TrinoQueryProperties(ContainerRequestContext requestContext, boolean isClientsUseV2Format, int maxBodySize)
    {
        requireNonNull(requestContext, "requestContext is null");
        this.isClientsUseV2Format = isClientsUseV2Format;
        this.maxBodySize = maxBodySize;

        defaultCatalog = Optional.ofNullable(requestContext.getHeaderString(TRINO_CATALOG_HEADER_NAME));
        defaultSchema = Optional.ofNullable(requestContext.getHeaderString(TRINO_SCHEMA_HEADER_NAME));
        if (requestContext.getMethod().equals(HttpMethod.POST)) {
            isNewQuerySubmission = true;
            processRequestBody(requestContext);
        }
    }

    private boolean exceedsMaxNestingDepth(String sql)
    {
        if (nestingDepthExceeds(sql, MAX_NESTING_DEPTH)) {
            if (shouldLogNestingDepthWarning(LAST_NESTING_DEPTH_WARNING_MILLIS, System.currentTimeMillis())) {
                log.warn("Query nesting depth greater than %s detected, skipping query analysis. Further warnings are suppressed for one minute.", MAX_NESTING_DEPTH);
            }
            errorMessage = Optional.of("Query nesting depth is greater than " + MAX_NESTING_DEPTH);
            return true;
        }
        return false;
    }

    static boolean shouldLogNestingDepthWarning(AtomicLong lastWarningMillis, long now)
    {
        long last = lastWarningMillis.get();
        return now - last >= NESTING_DEPTH_WARNING_INTERVAL_MILLIS && lastWarningMillis.compareAndSet(last, now);
    }

    /// Counts the nesting of parentheses, brackets, `CASE`, and the blocks of SQL routines with the
    /// lexer of the SQL parser, which works in linear time and constant memory. A closing token only
    /// closes the nearest open block of its own kind, so a closing token without a match never lowers
    /// the depth: `END` closes `CASE` and `BEGIN`, and `END CASE`, `END IF`, `END WHILE`, `END LOOP`,
    /// and `END REPEAT` close their own kind. The blocks of SQL routines are only counted after
    /// `CREATE FUNCTION`, `CREATE OR REPLACE FUNCTION`, or `WITH FUNCTION`, because `BEGIN`, `IF`,
    /// `WHILE`, `LOOP`, `REPEAT`, and `FUNCTION` are also valid column names. The `if` and `repeat`
    /// functions are told apart from the blocks by the parenthesis that follows them, and `IF (...)`
    /// is a block when `THEN` follows.
    ///
    /// Known limitations, which do not matter for realistic statements:
    /// - After `WITH FUNCTION`, the keywords of routine blocks are counted for the rest of the
    ///   statement, including the query that follows the routines, which can only overcount.
    /// - An `IF` block whose condition starts with a parenthesis that does not enclose the whole
    ///   condition, such as `IF (x) > 0 THEN`, is not counted, which can only undercount.
    static boolean nestingDepthExceeds(String sql, int maxDepth)
    {
        SqlBaseLexer lexer = new SqlBaseLexer(CharStreams.fromString(sql));
        lexer.removeErrorListeners();
        NestingBlocks blocks = new NestingBlocks();
        boolean routine = false;
        int previousType = Token.INVALID_TYPE;
        Token token = nextToken(lexer);
        while (token.getType() != Token.EOF) {
            Token next = nextToken(lexer);
            if (token.getType() == SqlBaseLexer.FUNCTION && ROUTINE_PREFIXES.contains(previousType)) {
                routine = true;
            }
            boolean parenthesisFollows = next.getText().equals("(");
            Optional<NestingBlock> opened = switch (token.getType()) {
                case SqlBaseLexer.CASE -> Optional.of(NestingBlock.CASE);
                case SqlBaseLexer.BEGIN -> routineBlock(routine, NestingBlock.BEGIN);
                case SqlBaseLexer.IF -> routineBlock(routine, parenthesisFollows ? NestingBlock.IF_OR_FUNCTION : NestingBlock.IF);
                case SqlBaseLexer.WHILE -> routineBlock(routine, NestingBlock.WHILE);
                case SqlBaseLexer.LOOP -> routineBlock(routine, NestingBlock.LOOP);
                case SqlBaseLexer.REPEAT -> parenthesisFollows ? Optional.empty() : routineBlock(routine, NestingBlock.REPEAT);
                default -> switch (token.getText()) {
                    case "(" -> Optional.of(NestingBlock.PARENTHESIS);
                    case "[" -> Optional.of(NestingBlock.BRACKET);
                    default -> Optional.empty();
                };
            };
            if (opened.isPresent()) {
                blocks.push(opened.get());
                if (blocks.depth() > maxDepth) {
                    return true;
                }
            }
            else if (token.getType() == SqlBaseLexer.END) {
                Optional<NestingBlock> closed = switch (next.getType()) {
                    case SqlBaseLexer.CASE -> Optional.of(NestingBlock.CASE);
                    case SqlBaseLexer.IF -> Optional.of(NestingBlock.IF);
                    case SqlBaseLexer.WHILE -> Optional.of(NestingBlock.WHILE);
                    case SqlBaseLexer.LOOP -> Optional.of(NestingBlock.LOOP);
                    case SqlBaseLexer.REPEAT -> Optional.of(NestingBlock.REPEAT);
                    default -> Optional.empty();
                };
                if (closed.isPresent()) {
                    // The keyword after END names the block it closes, and opens nothing
                    next = nextToken(lexer);
                    blocks.close(EnumSet.of(closed.get()));
                }
                else {
                    blocks.close(EnumSet.of(NestingBlock.CASE, NestingBlock.BEGIN));
                }
            }
            else if (token.getText().equals(")")) {
                blocks.close(EnumSet.of(NestingBlock.PARENTHESIS));
                if (blocks.peek() == NestingBlock.IF_OR_FUNCTION) {
                    blocks.pop();
                    if (next.getType() == SqlBaseLexer.THEN) {
                        blocks.push(NestingBlock.IF);
                    }
                }
            }
            else if (token.getText().equals("]")) {
                blocks.close(EnumSet.of(NestingBlock.BRACKET));
            }
            previousType = token.getType();
            token = next;
        }
        return false;
    }

    private static Optional<NestingBlock> routineBlock(boolean routine, NestingBlock block)
    {
        return routine ? Optional.of(block) : Optional.empty();
    }

    private static Token nextToken(SqlBaseLexer lexer)
    {
        Token token = lexer.nextToken();
        while (token.getChannel() != Token.DEFAULT_CHANNEL) {
            token = lexer.nextToken();
        }
        return token;
    }

    /// The open blocks, with a count for each kind, so that finding the nearest open block of a kind
    /// takes constant time
    private static final class NestingBlocks
    {
        private final Deque<NestingBlock> blocks = new ArrayDeque<>();
        private final Map<NestingBlock, Integer> counts = new EnumMap<>(NestingBlock.class);
        private int depth;

        void push(NestingBlock block)
        {
            blocks.push(block);
            counts.merge(block, 1, Integer::sum);
            if (block != NestingBlock.IF_OR_FUNCTION) {
                depth++;
            }
        }

        NestingBlock pop()
        {
            NestingBlock block = blocks.pop();
            counts.merge(block, -1, Integer::sum);
            if (block != NestingBlock.IF_OR_FUNCTION) {
                depth--;
            }
            return block;
        }

        NestingBlock peek()
        {
            return blocks.peek();
        }

        /// The depth without the IF_OR_FUNCTION blocks, which are always followed by a parenthesis
        int depth()
        {
            return depth;
        }

        /// Closes the nearest open block of one of the kinds, together with any block opened inside
        /// it that was not closed, which happens only for a statement that does not parse. Does
        /// nothing if no block of these kinds is open.
        void close(Set<NestingBlock> kinds)
        {
            if (kinds.stream().allMatch(kind -> counts.getOrDefault(kind, 0) == 0)) {
                return;
            }
            while (!kinds.contains(pop())) {
                // Discard the blocks opened inside the closed block
            }
        }
    }

    private enum NestingBlock
    {
        PARENTHESIS,
        BRACKET,
        CASE,
        BEGIN,
        IF,
        // IF followed by a parenthesis, which is a block if THEN follows the closing parenthesis, and
        // the if function otherwise
        IF_OR_FUNCTION,
        WHILE,
        LOOP,
        REPEAT,
    }

    private void processRequestBody(BufferedReader reader, Map<String, String> preparedStatements)
    {
        try (reader) {
            if (reader == null) {
                log.warn("HTTP request returned null reader");
                body = "";
                return;
            }

            SqlParser parser = new SqlParser();
            reader.mark(maxBodySize);
            char[] buffer = new char[maxBodySize];
            int nChars = reader.read(buffer, 0, maxBodySize);
            reader.reset();
            if (nChars <= 0) {
                log.warn("query text is empty");
                return;
            }
            if (nChars == maxBodySize) {
                log.warn("Query length greater or equal to requestAnalyzerConfig.maxBodySize detected");
                return;
                // The body is truncated - there is a chance that it could still be syntactically valid SQL, for example if truncated on
                // whitespace preceding a UNION. Exit out of caution
            }
            body = String.valueOf(buffer, 0, nChars);

            if (isClientsUseV2Format) {
                try {
                    AlternateStatementRequestBodyFormat requestBody = AlternateStatementRequestBodyFormat.ALTERNATE_STATEMENT_FORMAT_CODEC.fromJson(body);
                    body = requestBody.getQuery();
                    preparedStatements = requestBody.getPreparedStatements();
                }
                catch (IllegalArgumentException e) {
                    // Do nothing, request is using standard format
                }
            }

            if (exceedsMaxNestingDepth(body)) {
                return;
            }
            Statement statement = parser.createStatement(body);
            if (statement.getClass() == Execute.class) {
                Execute execute = (Execute) statement;
                String statementName = execute.getName().getValue();
                if (!preparedStatements.containsKey(statementName)) {
                    log.error("No prepared statement matching execute: %s", body);
                    queryType = "Execute";
                    return;
                }
                body = preparedStatements.get(statementName);
                if (exceedsMaxNestingDepth(body)) {
                    return;
                }
                statement = parser.createStatement(body);
                boundBody = bindParameters(parser, statement, execute.getParameters());
            }
            else if (statement instanceof ExecuteImmediate executeImmediate) {
                body = executeImmediate.getStatement().getValue();
                if (exceedsMaxNestingDepth(body)) {
                    return;
                }
                statement = parser.createStatement(body);
                boundBody = bindParameters(parser, statement, executeImmediate.getParameters());
            }

            queryType = statement.getClass().getSimpleName();
            resourceGroupQueryType = StatementUtils.getResourceGroupQueryType(statement);
            ImmutableSet.Builder<QualifiedName> tableBuilder = ImmutableSet.builder();
            ImmutableSet.Builder<String> catalogBuilder = ImmutableSet.builder();
            ImmutableSet.Builder<String> schemaBuilder = ImmutableSet.builder();
            ImmutableSet.Builder<String> catalogSchemaBuilder = ImmutableSet.builder();
            Set<QualifiedName> temporaryTables = new HashSet<>();
            Names names = new Names(tableBuilder);

            visitNode(statement, names, catalogBuilder, schemaBuilder, catalogSchemaBuilder, temporaryTables);
            tables = tableBuilder.build();
            unqualifiedNames = names.unqualifiedNames();
            catalogBuilder.addAll(tables.stream().map(q -> q.getParts().getFirst()).iterator());
            catalogs = catalogBuilder.build();
            schemaBuilder.addAll(tables.stream().map(q -> q.getParts().get(1)).iterator());
            schemas = schemaBuilder.build();
            catalogSchemaBuilder.addAll(
                    tables.stream().map(qualifiedName -> "%s.%s".formatted(qualifiedName.getParts().getFirst(), qualifiedName.getParts().get(1))).iterator());
            catalogSchemas = catalogSchemaBuilder.build();
        }
        catch (IOException e) {
            log.warn("Error extracting request body for rules processing: %s", e.getMessage());
            errorMessage = Optional.of(e.getMessage());
        }
        catch (ParsingException e) {
            log.info("Could not parse request body as SQL: %s; Message: %s", body, e.getMessage());
            errorMessage = Optional.of(e.getMessage());
        }
        catch (RequestParsingException e) {
            log.warn(e, "Error parsing request for rules");
            errorMessage = Optional.of(e.getMessage());
        }
    }

    private void processRequestBody(ContainerRequestContext requestContext)
    {
        if (!requestContext.hasEntity()) {
            return;
        }

        MediaType mediaType = requestContext.getMediaType();

        // RFC 7231 leaves the default charset to the recipient; Trino's coordinator
        // decodes statement bodies as UTF-8, and most Trino clients omit the parameter.
        String charset = (mediaType == null)
                ? UTF_8.name()
                : mediaType.getParameters().getOrDefault("charset", UTF_8.name());

        if (!UTF_8.name().equalsIgnoreCase(charset)) {
            log.debug("Request charset is not UTF-8 (%s), skipping query parsing", charset);
            return;
        }

        InputStream entityStream = requestContext.getEntityStream();
        try (InputStreamReader entityReader = new InputStreamReader(entityStream, UTF_8);
                BufferedReader reader = new BufferedReader(entityReader)) {
            processRequestBody(reader, getPreparedStatements(requestContext));
        }
        catch (IOException e) {
            log.warn("Error extracting request body for rules processing: %s", e.getMessage());
            errorMessage = Optional.of(e.getMessage());
        }
        catch (ParsingException e) {
            log.info("Could not parse request body as SQL: %s; Message: %s", body, e.getMessage());
            errorMessage = Optional.of(e.getMessage());
        }
        catch (RequestParsingException e) {
            log.warn(e, "Error parsing request for rules");
            errorMessage = Optional.of(e.getMessage());
        }
    }

    private Map<String, String> getPreparedStatements(Enumeration<String> headers)
            throws RequestParsingException
    {
        ImmutableMap.Builder<String, String> preparedStatementsMapBuilder = ImmutableMap.builder();
        if (headers == null) {
            return preparedStatementsMapBuilder.build();
        }
        while (headers.hasMoreElements()) {
            for (String preparedStatement : HEADER_ENTRY_SPLITTER.split(headers.nextElement())) {
                List<String> nameValue = HEADER_NAME_VALUE_SPLITTER.splitToList(preparedStatement);
                if (nameValue.size() != 2) {
                    throw new RequestParsingException("preparedStatement must be formatted as name=value, but is %s".formatted(preparedStatement));
                }
                // The header value is URL encoded, so "$zstd:" arrives as "%24zstd%3A". Decoding must happen
                // in this order, matching io.trino.server.HttpRequestSessionContextFactory, or the prefix never matches.
                String name;
                String value;
                try {
                    name = URLDecoder.decode(nameValue.getFirst(), UTF_8);
                    value = URLDecoder.decode(nameValue.getLast(), UTF_8);
                }
                catch (IllegalArgumentException e) {
                    // URLDecoder rejects incomplete or non-hexadecimal percent escapes
                    throw new RequestParsingException("preparedStatement is not valid URL encoding", e);
                }
                preparedStatementsMapBuilder.put(name, decodePreparedStatementFromHeader(value));
            }
        }
        return preparedStatementsMapBuilder.build();
    }

    private Map<String, String> getPreparedStatements(ContainerRequestContext requestContext)
            throws RequestParsingException
    {
        if (requestContext.getHeaders() == null) {
            return ImmutableMap.of();
        }
        List<String> headers = requestContext.getHeaders().get(TRINO_PREPARED_STATEMENT_HEADER_NAME);
        if (headers == null || headers.isEmpty()) {
            return ImmutableMap.of();
        }
        return getPreparedStatements(Collections.enumeration(headers));
    }

    private String decodePreparedStatementFromHeader(String headerValue)
            throws RequestParsingException
    {
        // From io.trino.server.protocol.PreparedStatementEncoder
        String prefix = "$zstd:";
        if (!headerValue.startsWith(prefix)) {
            return headerValue;
        }

        String encoded = headerValue.substring(prefix.length());
        byte[] compressed;
        long decompressedSize;
        try {
            compressed = base64Url().decode(encoded);
            decompressedSize = decompressor.getDecompressedSize(compressed, 0, compressed.length);
        }
        catch (IllegalArgumentException | MalformedInputException e) {
            throw new RequestParsingException("preparedStatement could not be decoded", e);
        }

        // A frame may omit the decompressed size, and then getDecompressedSize returns -1. Without it there is
        // no budget to check before allocating, so reject instead of guessing. Trino and Kyuubi always write it.
        if (decompressedSize < 0) {
            throw new RequestParsingException("preparedStatement does not declare its decompressed size");
        }
        // The zstd frame header states the decompressed size, so a value small enough to fit in a header can
        // ask for gigabytes. Check it before allocating. maxBodySize bounds the body in characters; UTF-8 uses
        // at most 4 bytes per character, so the byte budget is 4x. Anything larger is past Trino's
        // query.max-length anyway.
        long maxDecompressedBytes = (long) maxBodySize * 4;
        if (decompressedSize > maxDecompressedBytes) {
            throw new RequestParsingException("preparedStatement decompresses to %s bytes, over the limit %s (maxBodySize %s)".formatted(decompressedSize, maxDecompressedBytes, maxBodySize));
        }

        byte[] preparedStatement = new byte[toIntExact(decompressedSize)];
        try {
            decompressor.decompress(compressed, 0, compressed.length, preparedStatement, 0, preparedStatement.length);
        }
        catch (IllegalArgumentException | MalformedInputException e) {
            // The native decompressor reports a truncated frame as IllegalArgumentException, the Java one as MalformedInputException
            throw new RequestParsingException("preparedStatement could not be decompressed", e);
        }
        return new String(preparedStatement, UTF_8);
    }

    private void visitNode(
            Node node,
            Names names,
            ImmutableSet.Builder<String> catalogBuilder,
            ImmutableSet.Builder<String> schemaBuilder,
            ImmutableSet.Builder<String> catalogSchemaBuilder,
            Set<QualifiedName> temporaryTables)
            throws RequestParsingException
    {
        switch (node) {
            case AddColumn s -> names.add(s.getName());
            case Analyze s -> names.add(s.getTableName());
            case Call call -> queryId = extractQueryIdFromCall(call, names);
            case CreateCatalog s -> catalogBuilder.add(s.getCatalogName().getValue());
            case CreateMaterializedView s -> names.add(s.getName());
            case CreateSchema s -> setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(s.getSchemaName()), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
            case CreateTable s -> names.add(s.getName());
            case CreateView s -> names.add(s.getName());
            case CreateTableAsSelect s -> names.add(s.getName());
            case DropCatalog s -> catalogBuilder.add(s.getCatalogName().getValue());
            case DropSchema s -> setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(s.getSchemaName()), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
            case DropTable s -> names.add(s.getTableName());
            case Insert s -> names.add(s.getTarget());
            case Query q -> q.getWith().ifPresent(with -> temporaryTables.addAll(with.getQueries().stream().map(WithQuery::getName).map(Identifier::getValue).map(QualifiedName::of).toList()));
            case RenameMaterializedView s -> names.addRenamed(s.getSource(), s.getTarget());
            case RenameSchema s -> {
                setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(s.getSource()), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
                // The target schema stays in the catalog of the source
                Optional<String> targetCatalog = s.getSource().getParts().size() == 1 ? defaultCatalog : Optional.of(s.getSource().getParts().getFirst());
                if (targetCatalog.isPresent()) {
                    setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(QualifiedName.of(targetCatalog.get(), s.getTarget().getValue())), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
                }
                else {
                    names.addUnqualified(UNQUALIFIED_SCHEMA, QualifiedName.of(s.getTarget().getValue()));
                }
            }
            case RenameTable s -> names.addRenamed(s.getSource(), s.getTarget());
            case RenameView s -> names.addRenamed(s.getSource(), s.getTarget());
            case SetProperties s -> names.add(s.getName());
            case ShowColumns s -> names.add(s.getTable());
            case ShowCreate s -> {
                if (s.getType() == ShowCreate.Type.SCHEMA) {
                    setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(s.getName()), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
                }
                else {
                    names.add(s.getName());
                }
            }
            case ShowSchemas s -> s.getCatalog().map(Identifier::getValue).or(() -> defaultCatalog)
                    .ifPresentOrElse(catalogBuilder::add, () -> names.addUnqualified(UNQUALIFIED_CATALOG, ""));
            case ShowTables s -> setCatalogAndSchemaNameFromSchemaQualifiedName(names, s.getSchema(), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
            case SetAuthorizationStatement setAuthorization -> {
                if (setAuthorization.getOwnedEntityKind().equals("SCHEMA")) {
                    setCatalogAndSchemaNameFromSchemaQualifiedName(names, Optional.of(setAuthorization.getSource()), catalogBuilder, schemaBuilder, catalogSchemaBuilder);
                }
                else {
                    names.add(setAuthorization.getSource());
                }
            }
            case Table s -> {
                // ignore temporary tables as they can have various table parts
                if (!temporaryTables.contains(s.getName())) {
                    names.add(s.getName());
                }
            }
            case TableFunctionInvocation s -> names.addTableFunction(s.getName());
            case TruncateTable s -> names.add(s.getTableName());
            case DropView s -> names.add(s.getName());
            case DropMaterializedView s -> names.add(s.getName());
            case MaterializedViewExecute s -> names.add(s.getName());
            case RefreshMaterializedView s -> names.add(s.getName());
            case RefreshView s -> names.add(s.getName());
            // ALTER TABLE ... column operations: the modified table is what routing cares about
            case DropColumn s -> names.add(s.getTable());
            case RenameColumn s -> names.add(s.getTable());
            case SetColumnType s -> names.add(s.getTableName());
            case SetDefaultValue s -> names.add(s.getTableName());
            case DropDefaultValue s -> names.add(s.getTableName());
            case DropNotNullConstraint s -> names.add(s.getTable());
            // Branch DDL operates on a table
            case CreateBranch s -> names.add(s.getTableName());
            case DropBranch s -> names.add(s.getTableName());
            case FastForwardBranch s -> names.add(s.getTableName());
            case ShowBranches s -> names.add(s.getTableName());
            case Comment s -> {
                if (s.getType() == Comment.Type.COLUMN) {
                    // For a column comment the QualifiedName is the column path (...schema.table.column);
                    // the table it belongs to is its prefix. The parser accepts a single-part column name,
                    // which has no prefix, so there is nothing to extract (and getPrefix() avoids building
                    // an empty QualifiedName, which would throw).
                    Optional<QualifiedName> tableName = s.getName().getPrefix();
                    if (tableName.isPresent()) {
                        names.add(tableName.get());
                    }
                }
                else {
                    names.add(s.getName());
                }
            }
            default -> {}
        }

        for (Node child : node.getChildren()) {
            visitNode(child, names, catalogBuilder, schemaBuilder, catalogSchemaBuilder, temporaryTables);
        }
    }

    private Optional<String> extractQueryIdFromCall(Call call, Names names)
            throws RequestParsingException
    {
        Optional<QualifiedName> callName = tryQualifyName(call.getName());
        if (callName.isEmpty()) {
            names.addUnqualified(UNQUALIFIED_PROCEDURE, call.getName());
            return Optional.empty();
        }
        if (callName.get().equals(QualifiedName.of("system", "runtime", "kill_query"))) {
            Expression argument = call.getArguments().getFirst().getValue();
            checkArgument(argument instanceof StringLiteral, "Unable to route kill_query procedures where the first argument is not a String Literal");
            return Optional.of(((StringLiteral) argument).getValue());
        }
        return Optional.empty();
    }

    private void setCatalogAndSchemaNameFromSchemaQualifiedName(
            Names names,
            Optional<QualifiedName> schemaOptional,
            ImmutableSet.Builder<String> catalogBuilder,
            ImmutableSet.Builder<String> schemaBuilder,
            ImmutableSet.Builder<String> catalogSchemaBuilder)
    {
        if (schemaOptional.isEmpty()) {
            if (defaultCatalog.isEmpty() || defaultSchema.isEmpty()) {
                // Nothing is written in the SQL, so the reference has an empty name
                names.addUnqualified(UNQUALIFIED_SCHEMA, "");
                return;
            }
            schemaBuilder.add(defaultSchema.get());
            catalogBuilder.add(defaultCatalog.get());
            catalogSchemaBuilder.add("%s.%s".formatted(defaultCatalog.get(), defaultSchema.get()));
        }
        else {
            QualifiedName schema = schemaOptional.orElseThrow();
            switch (schema.getParts().size()) {
                case 1 -> {
                    if (defaultCatalog.isEmpty()) {
                        names.addUnqualified(UNQUALIFIED_SCHEMA, schema);
                        return;
                    }
                    schemaBuilder.add(schema.getParts().getFirst());
                    catalogBuilder.add(defaultCatalog.get());
                    catalogSchemaBuilder.add("%s.%s".formatted(defaultCatalog.get(), schema.getParts().getFirst()));
                }
                case 2 -> {
                    schemaBuilder.add(schema.getParts().get(1));
                    catalogBuilder.add(schema.getParts().getFirst());
                    catalogSchemaBuilder.add("%s.%s".formatted(schema.getParts().getFirst(), schema.getParts().getLast()));
                }
                default -> log.error("Schema has >2 parts: %s", schema);
            }
        }
    }

    /// Qualifies a table, table function, or procedure name with the default catalog and schema from the request
    /// headers. Returns empty when a needed default is not set, because Trino can still resolve the name with its server
    /// defaults, which Trino Gateway does not know.
    private Optional<QualifiedName> tryQualifyName(QualifiedName name)
            throws RequestParsingException
    {
        List<String> nameParts = name.getParts();
        return switch (nameParts.size()) {
            case 1 -> defaultCatalog.flatMap(catalog -> defaultSchema.map(schema -> QualifiedName.of(catalog, schema, nameParts.getFirst())));
            case 2 -> defaultCatalog.map(catalog -> QualifiedName.of(catalog, nameParts.getFirst(), nameParts.get(1)));
            case 3 -> Optional.of(QualifiedName.of(nameParts.getFirst(), nameParts.get(1), nameParts.get(2)));
            default -> throw new RequestParsingException("Unexpected qualified name: " + name.getParts());
        };
    }

    /// Collects table names, and keeps apart the names that cannot be qualified from the request defaults.
    private class Names
    {
        private final ImmutableSet.Builder<QualifiedName> tableBuilder;
        private final ImmutableSetMultimap.Builder<String, String> unqualifiedNameBuilder = ImmutableSetMultimap.builder();

        private Names(ImmutableSet.Builder<QualifiedName> tableBuilder)
        {
            this.tableBuilder = tableBuilder;
        }

        private void add(QualifiedName name)
                throws RequestParsingException
        {
            tryQualifyName(name).ifPresentOrElse(tableBuilder::add, () -> addUnqualified(UNQUALIFIED_TABLE, name));
        }

        /// Trino resolves a single-part table function name through the SQL path rather than the session catalog and
        /// schema, and Trino Gateway does not read the path, so only names with a schema part are recorded.
        private void addTableFunction(QualifiedName name)
                throws RequestParsingException
        {
            if (name.getParts().size() > 1) {
                tryQualifyName(name).ifPresentOrElse(tableBuilder::add, () -> addUnqualified(UNQUALIFIED_FUNCTION, name));
            }
        }

        /// Adds the source and the target of a table, view or materialized view rename. Like Trino's
        /// `MetadataUtil.createTargetQualifiedObjectName`, the target takes the parts it does not have from the
        /// source, not from the session defaults.
        private void addRenamed(QualifiedName source, QualifiedName target)
                throws RequestParsingException
        {
            List<String> targetParts = target.getParts();
            if (targetParts.size() > 3) {
                throw new RequestParsingException("Unexpected qualified name: " + targetParts);
            }
            Optional<QualifiedName> qualifiedSource = tryQualifyName(source);
            if (qualifiedSource.isEmpty()) {
                addUnqualified(UNQUALIFIED_TABLE, source);
                if (targetParts.size() == 3) {
                    add(target);
                }
                else {
                    addUnqualified(UNQUALIFIED_TABLE, target);
                }
                return;
            }
            tableBuilder.add(qualifiedSource.get());
            List<String> sourceParts = qualifiedSource.get().getParts();
            tableBuilder.add(switch (targetParts.size()) {
                case 1 -> QualifiedName.of(sourceParts.getFirst(), sourceParts.get(1), targetParts.getFirst());
                case 2 -> QualifiedName.of(sourceParts.getFirst(), targetParts.getFirst(), targetParts.get(1));
                default -> QualifiedName.of(targetParts.getFirst(), targetParts.get(1), targetParts.get(2));
            });
        }

        private void addUnqualified(String kind, QualifiedName name)
        {
            addUnqualified(kind, name.toString());
        }

        private void addUnqualified(String kind, String name)
        {
            unqualifiedNameBuilder.put(kind, name);
        }

        private Map<String, Set<String>> unqualifiedNames()
        {
            return ImmutableMap.copyOf(Maps.transformValues(unqualifiedNameBuilder.build().asMap(), ImmutableSet::copyOf));
        }
    }

    @JsonProperty
    public String getBody()
    {
        return body;
    }

    @JsonProperty
    public String getQueryType()
    {
        return queryType;
    }

    @JsonProperty
    public String getResourceGroupQueryType()
    {
        return resourceGroupQueryType;
    }

    @JsonProperty
    public Optional<String> getDefaultSchema()
    {
        return defaultSchema;
    }

    @JsonSerialize(using = QualifiedNameJsonSerializer.class)
    public Set<QualifiedName> getTables()
    {
        return tables;
    }

    private QualifiedName parseIdentifierStringToQualifiedName(String name)
    {
        char dot = '.';
        char quote = '"';
        List<Identifier> parts = new ArrayList<>();
        int start = 0;
        boolean inQuotes = false;
        boolean partQuoted = false;
        for (int i = 0; i < name.length(); i++) {
            if (name.charAt(i) == quote) {
                if (!inQuotes) {
                    if (i != start) {
                        log.error("Illegal position for first quote character in table name: %s", name);
                        throw new ParsingException("Illegal position for first quote character in table name: %s".formatted(name), new NodeLocation(1, i));
                    }
                    start = start + 1;
                    partQuoted = true;
                }
                if (inQuotes && name.charAt(i - 1) == '\\') {
                    continue;
                }

                inQuotes = !inQuotes;
                continue;
            }
            if (name.charAt(i) == dot && !inQuotes) {
                if (partQuoted) {
                    parts.add(new Identifier(name.substring(start, i - 1)));
                }
                else {
                    parts.add(new Identifier(name.substring(start, i)));
                }
                start = i + 1;
                partQuoted = false;
            }
        }
        if (partQuoted) {
            parts.add(new Identifier(name.substring(start, name.length() - 1)));
        }
        else {
            parts.add(new Identifier(name.substring(start)));
        }
        return QualifiedName.of(parts);
    }

    public boolean tablesContains(String testName)
    {
        try {
            return tables.contains(parseIdentifierStringToQualifiedName(testName));
        }
        catch (ParsingException e) {
            return false;
        }
    }

    @JsonProperty
    public Optional<String> getDefaultCatalog()
    {
        return defaultCatalog;
    }

    @JsonProperty
    public Set<String> getCatalogs()
    {
        return catalogs;
    }

    @JsonProperty
    public Set<String> getSchemas()
    {
        return schemas;
    }

    @JsonProperty
    public Set<String> getCatalogSchemas()
    {
        return catalogSchemas;
    }

    @JsonProperty("isNewQuerySubmission")
    public boolean isNewQuerySubmission()
    {
        return isNewQuerySubmission;
    }

    @JsonProperty("isQueryParsingSuccessful")
    public boolean isQueryParsingSuccessful()
    {
        return errorMessage.isEmpty();
    }

    @JsonProperty
    public Optional<String> getErrorMessage()
    {
        return errorMessage;
    }

    /// Names that cannot be qualified, because the request has no default catalog or schema for them, keyed by the kind
    /// of reference: [UNQUALIFIED_CATALOG], [UNQUALIFIED_SCHEMA], [UNQUALIFIED_TABLE],
    /// [UNQUALIFIED_FUNCTION], or [UNQUALIFIED_PROCEDURE]. Each name keeps the parts written in the SQL, in
    /// the same form as [getTables()], and is empty when the statement names nothing, as in `SHOW TABLES`.
    /// Trino can still resolve these names with its server defaults, so they are reported here instead of failing the
    /// parsing, and they are not part of [getTables()], [getCatalogs()], or [getSchemas()]. An empty
    /// map means that every reference Trino Gateway extracts is qualified. Single-part table function names are not
    /// included, because Trino resolves them through the SQL path.
    @JsonProperty
    public Map<String, Set<String>> getUnqualifiedNames()
    {
        return unqualifiedNames;
    }

    /// For `EXECUTE` and `EXECUTE IMMEDIATE`, the statement in [#getBody()] with the `USING`
    /// parameters bound in place of its parameter markers, formatted with Trino's [SqlFormatter]. Comments are
    /// dropped and the formatting is normalized. Empty for other statements, when the number of parameters does not match
    /// the markers, or when the bound statement cannot be written as SQL, as with `LIMIT ?` bound to an expression
    /// that is not an integer literal.
    @JsonProperty
    public Optional<String> getBoundBody()
    {
        return boundBody;
    }

    /// Binds the USING parameters the way Trino does in `QueryPreparer` and `ParameterExtractor`: the markers
    /// are numbered in the order they appear in the text, and their count must match the parameters. Trino keeps the
    /// parameters apart from the statement, so the bound SQL is written here: the statement is formatted with
    /// [SqlFormatter], which Trino keeps parseable back to the same tree, and each marker in the formatted SQL is
    /// replaced with its parameter.
    private Optional<String> bindParameters(SqlParser parser, Statement statement, List<Expression> values)
    {
        try {
            List<Parameter> parameters = extractParameters(statement);
            if (parameters.size() != values.size()) {
                log.debug("Incorrect number of parameters: expected %s but found %s", parameters.size(), values.size());
                return Optional.empty();
            }
            Set<Integer> ordinalKeys = extractOrdinalKeys(statement);
            Map<Integer, String> boundValues = new HashMap<>();
            for (int i = 0; i < parameters.size(); i++) {
                Expression value = values.get(i);
                String formattedValue = ExpressionFormatter.formatExpression(value);
                // ORDER BY 2 and GROUP BY 2 name an output column, but Trino reads ORDER BY ? bound to 2 as the constant 2
                if (ordinalKeys.contains(parameters.get(i).getId()) && value instanceof LongLiteral) {
                    formattedValue = "CAST(%s AS bigint)".formatted(formattedValue);
                }
                boundValues.put(parameters.get(i).getId(), formattedValue);
            }

            String formatted = SqlFormatter.formatSql(statement);
            List<Parameter> formattedParameters = extractParameters(parser.createStatement(formatted));
            List<Integer> lineOffsets = new ArrayList<>();
            lineOffsets.add(0);
            for (int i = 0; i < formatted.length(); i++) {
                if (formatted.charAt(i) == '\n') {
                    lineOffsets.add(i + 1);
                }
            }
            StringBuilder bound = new StringBuilder();
            int copied = 0;
            for (Parameter parameter : formattedParameters) {
                NodeLocation location = parameter.getLocation().orElseThrow();
                // The parser counts columns in code points, not in UTF-16 chars
                int offset = formatted.offsetByCodePoints(lineOffsets.get(location.line() - 1), location.column() - 1);
                String value = boundValues.get(parameter.getId());
                if (formatted.charAt(offset) != '?' || value == null) {
                    log.debug("Unexpected parameter marker in formatted statement at %s", location);
                    return Optional.empty();
                }
                bound.append(formatted, copied, offset).append(value);
                copied = offset + 1;
            }
            bound.append(formatted, copied, formatted.length());
            String boundSql = bound.toString().stripTrailing();
            parser.createStatement(boundSql);
            return Optional.of(boundSql);
        }
        catch (ParsingException e) {
            // LIMIT ? takes any constant in Trino, but LIMIT only accepts an integer literal in SQL
            log.debug("Bound statement does not parse: %s", e.getMessage());
            return Optional.empty();
        }
        catch (RuntimeException e) {
            // boundBody is best effort, and a failure must not drop the other properties
            log.debug(e, "Could not bind parameters");
            return Optional.empty();
        }
    }

    /// The parameter markers of a statement in the order they appear in the text, like Trino's `ParameterExtractor`.
    private static List<Parameter> extractParameters(Statement statement)
    {
        List<Parameter> parameters = new ArrayList<>();
        new DefaultTraversalVisitor<Void>()
        {
            @Override
            protected Void visitParameter(Parameter node, Void context)
            {
                parameters.add(node);
                return null;
            }
        }.process(statement, null);
        parameters.sort(Comparator.comparing(
                parameter -> parameter.getLocation().orElseThrow(),
                Comparator.comparingInt(NodeLocation::line).thenComparingInt(NodeLocation::column)));
        return parameters;
    }

    /// The ids of the parameter markers that Trino would read as an output column position if they were an integer
    /// literal: the sort keys of the ORDER BY of a query and the expressions of a simple GROUP BY. A window or
    /// aggregation ORDER BY takes no position.
    private static Set<Integer> extractOrdinalKeys(Statement statement)
    {
        Set<Integer> keys = new HashSet<>();
        new DefaultTraversalVisitor<Void>()
        {
            @Override
            protected Void visitQuery(Query node, Void context)
            {
                node.getOrderBy().ifPresent(this::addSortKeys);
                return super.visitQuery(node, null);
            }

            @Override
            protected Void visitQuerySpecification(QuerySpecification node, Void context)
            {
                node.getOrderBy().ifPresent(this::addSortKeys);
                return super.visitQuerySpecification(node, null);
            }

            @Override
            protected Void visitSimpleGroupBy(SimpleGroupBy node, Void context)
            {
                for (Expression expression : node.getExpressions()) {
                    if (expression instanceof Parameter parameter) {
                        keys.add(parameter.getId());
                    }
                }
                return super.visitSimpleGroupBy(node, null);
            }

            private void addSortKeys(OrderBy orderBy)
            {
                for (SortItem item : orderBy.getSortItems()) {
                    if (item.getSortKey() instanceof Parameter parameter) {
                        keys.add(parameter.getId());
                    }
                }
            }
        }.process(statement, null);
        return keys;
    }

    @JsonIgnore
    public Optional<String> getQueryId()
    {
        return queryId;
    }

    public static class AlternateStatementRequestBodyFormat
    {
        // Based on https://github.com/trinodb/trino/wiki/trino-v2-client-protocol, without session
        // This is known to be used by some commercial extensions of Trino, but is not implemented in Trinodb Trino
        private static final JsonCodec<AlternateStatementRequestBodyFormat> ALTERNATE_STATEMENT_FORMAT_CODEC = jsonCodec(AlternateStatementRequestBodyFormat.class);

        private String query;
        private Map<String, String> preparedStatements;

        @JsonCreator
        public AlternateStatementRequestBodyFormat(
                @JsonProperty("query") String query,
                @JsonProperty("preparedStatements") Map<String, String> preparedStatements)
        {
            this.query = requireNonNull(query, "query is null");
            this.preparedStatements = ImmutableMap.copyOf(requireNonNull(preparedStatements, "preparedStatements is null"));
        }

        public String getQuery()
        {
            return query;
        }

        public void setQuery(String query)
        {
            this.query = query;
        }

        public Map<String, String> getPreparedStatements()
        {
            return preparedStatements;
        }

        public void setPreparedStatements(Map<String, String> preparedStatements)
        {
            this.preparedStatements = preparedStatements;
        }
    }

    public static class RequestParsingException
            extends Exception
    {
        public RequestParsingException(String message)
        {
            super(message);
        }

        public RequestParsingException(String message, Throwable cause)
        {
            super(message, cause);
        }
    }

    public static class QualifiedNameJsonSerializer
            extends StdSerializer<Set<QualifiedName>>
    {
        public QualifiedNameJsonSerializer()
        {
            this(null);
        }

        public QualifiedNameJsonSerializer(Class<Set<QualifiedName>> t)
        {
            super(t);
        }

        @Override
        public void serialize(Set<QualifiedName> qualifiedNames, JsonGenerator jsonGenerator, SerializerProvider serializerProvider)
                throws IOException
        {
            jsonGenerator.writeArray(qualifiedNames.stream().map(QualifiedName::toString).toList().toArray(new String[0]), 0, qualifiedNames.size());
        }
    }
}
