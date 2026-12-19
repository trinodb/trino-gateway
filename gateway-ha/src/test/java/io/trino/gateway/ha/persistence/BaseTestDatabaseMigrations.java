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
package io.trino.gateway.ha.persistence;

import io.trino.gateway.ha.config.DataStoreConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.Isolated;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.DatabaseMetaData;
import java.util.List;
import java.util.Objects;

import static java.util.Locale.ENGLISH;
import static java.util.Locale.ROOT;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;
import static org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD;

@Testcontainers
@TestInstance(PER_CLASS)
@Execution(SAME_THREAD)
@Isolated
public abstract class BaseTestDatabaseMigrations
{
    private final JdbcDatabaseContainer<?> container;
    protected final String schema;
    protected Jdbi jdbi;

    public BaseTestDatabaseMigrations(JdbcDatabaseContainer<?> container, String schema)
    {
        this.container = requireNonNull(container, "container is null");
        this.schema = requireNonNull(schema, "schema is null");
    }

    @BeforeAll
    public final void setUpJdbi()
    {
        jdbi = Jdbi.create(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    @Test
    public void testMigrationWithEmptyDatabase()
    {
        DataStoreConfiguration config = dataStoreConfiguration();
        FlywayMigration.migrate(config);
        verifyGatewaySchema();

        dropAllTables();
    }

    @Test
    public void testMigrationWithNonemptyDatabase()
    {
        DataStoreConfiguration config = dataStoreConfiguration();
        String t1Create = "CREATE TABLE t1 (id INT)";
        String t2Create = "CREATE TABLE t2 (id INT)";
        Handle jdbiHandle = jdbi.open();
        jdbiHandle.execute(t1Create);
        jdbiHandle.execute(t2Create);
        FlywayMigration.migrate(config);
        verifyGatewaySchema();
        String t1Drop = "DROP TABLE t1";
        String t2Drop = "DROP TABLE t2";
        jdbiHandle.execute(t1Drop);
        jdbiHandle.execute(t2Drop);
        jdbiHandle.close();

        dropAllTables();
    }

    @Test
    public void testUpgradeFromV8WithQueryHistory()
    {
        DataStoreConfiguration config = dataStoreConfiguration();
        String location = JdbcUrlDialect.forJdbcUrl(config.getJdbcUrl()).name().toLowerCase(ROOT);
        Flyway.configure()
                .dataSource(config.getJdbcUrl(), config.getUser(), config.getPassword())
                .locations(location)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target(MigrationVersion.fromVersion("8"))
                .load()
                .migrate();
        jdbi.useHandle(handle -> handle.execute(
                "INSERT INTO query_history (query_id, query_text, backend_url, created) VALUES (?, ?, ?, ?)",
                "before-v9",
                "SELECT 1",
                "http://old:8080",
                1L));

        FlywayMigration.migrate(config);
        int count = jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT COUNT(*) FROM query_history WHERE query_id = 'before-v9' AND backend_name IS NULL")
                .mapTo(int.class)
                .one());
        assertThat(count).isEqualTo(1);
        dropAllTables();
    }

    protected void verifyGatewaySchema()
    {
        verifyResultSetCount("SELECT name FROM gateway_backend", 0);
        verifyResultSetCount("SELECT query_id FROM query_history", 0);
        verifyResultSetCount("SELECT pin_key FROM oauth2_routing", 0);
        verifyResultSetCount("SELECT name FROM routing_rules", 0);
        assertThat(indexColumns("query_history", "query_history_user_created_idx"))
                .containsExactly("user_name", "created");
    }

    private List<String> indexColumns(String tableName, String indexName)
    {
        return jdbi.withHandle(handle -> {
            boolean upperCase = handle.queryMetadata(DatabaseMetaData::storesUpperCaseIdentifiers);
            String table = upperCase ? tableName.toUpperCase(ENGLISH) : tableName;
            return handle.queryMetadata(metaData -> metaData.getIndexInfo(
                            metaData.getConnection().getCatalog(),
                            metaData.getConnection().getSchema(),
                            table,
                            false,
                            true))
                    .map((resultSet, _) -> indexName.equalsIgnoreCase(resultSet.getString("INDEX_NAME"))
                            ? resultSet.getString("COLUMN_NAME").toLowerCase(ENGLISH)
                            : null)
                    .filter(Objects::nonNull)
                    .list();
        });
    }

    protected void verifyResultSetCount(String sql, int expectedCount)
    {
        List<String> results = jdbi.withHandle(handle ->
                handle.createQuery(sql).mapTo(String.class).list());
        assertThat(results).hasSize(expectedCount);
    }

    protected void dropAllTables()
    {
        String gatewayBackendTable = "DROP TABLE IF EXISTS gateway_backend";
        String queryHistoryTable = "DROP TABLE IF EXISTS query_history";
        String oauth2RoutingTable = "DROP TABLE IF EXISTS oauth2_routing";
        String routingRulesTable = "DROP TABLE IF EXISTS routing_rules";
        String flywayHistoryTable = "DROP TABLE IF EXISTS flyway_schema_history";
        Handle jdbiHandle = jdbi.open();
        String sql = "SELECT 1 FROM information_schema.tables WHERE table_schema = '%s'".formatted(schema);
        verifyResultSetCount(sql, 5);
        jdbiHandle.execute(gatewayBackendTable);
        jdbiHandle.execute(queryHistoryTable);
        jdbiHandle.execute(oauth2RoutingTable);
        jdbiHandle.execute(routingRulesTable);
        jdbiHandle.execute(flywayHistoryTable);
        verifyResultSetCount(sql, 0);
        jdbiHandle.close();
    }

    protected DataStoreConfiguration dataStoreConfiguration()
    {
        return new DataStoreConfiguration(
                container.getJdbcUrl(),
                container.getUsername(),
                container.getPassword(),
                container.getDriverClassName(),
                true,
                4,
                true,
                null);
    }
}
