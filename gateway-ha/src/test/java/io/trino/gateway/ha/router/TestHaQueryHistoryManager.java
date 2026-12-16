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

import io.airlift.units.Duration;
import io.trino.gateway.ha.config.DataStoreConfiguration;
import io.trino.gateway.ha.config.WriteBufferConfiguration;
import io.trino.gateway.ha.persistence.dao.QueryHistoryDao;
import org.jdbi.v3.core.ConnectionException;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestHaQueryHistoryManager
{
    private static final String QUERY_ID = "test-query-id";
    private static final String BACKEND_URL = "http://localhost:9999";

    @Test
    void testSkipsBackendLookupWhileDatabaseIsUnavailable()
    {
        QueryHistoryDao dao = mock(QueryHistoryDao.class);

        // Simulate a connection failure on the first insert.
        // The next insert, performed during buffer flush, succeeds.
        doThrow(new ConnectionException(new SQLException("network error", "08006")))
                .doNothing()
                .when(dao)
                .insertHistory(
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class),
                        anyLong(),
                        nullable(String.class),
                        nullable(String.class));

        doReturn(BACKEND_URL).when(dao).findBackendUrlByQueryId(QUERY_ID);

        Jdbi jdbi = mock(Jdbi.class);
        when(jdbi.onDemand(QueryHistoryDao.class)).thenReturn(dao);

        DataStoreConfiguration dataStoreConfig = new DataStoreConfiguration();
        dataStoreConfig.setJdbcUrl("jdbc:postgresql://localhost/test");

        WriteBufferConfiguration writeBufferConfig = new WriteBufferConfiguration();
        writeBufferConfig.setEnabled(true);

        // Prevent the scheduled flush from interfering with this test.
        writeBufferConfig.setFlushInterval(new Duration(1, TimeUnit.HOURS));

        HaQueryHistoryManager manager =
                new HaQueryHistoryManager(jdbi, dataStoreConfig, writeBufferConfig);

        QueryHistoryManager.QueryDetail queryDetail = new QueryHistoryManager.QueryDetail();
        queryDetail.setQueryId(QUERY_ID);

        try {
            // The first insert fails, so the entry is buffered.
            manager.submitQueryDetail(queryDetail);

            // While the buffer contains pending entries, the lookup must be skipped.
            assertThat(manager.getBackendForQueryId(QUERY_ID)).isNull();

            verify(dao, never()).findBackendUrlByQueryId(QUERY_ID);
        }
        finally {
            // Flush the buffered entry successfully and stop the scheduler.
            manager.stop();
        }

        // Once the buffer is empty, normal database lookup should resume.
        assertThat(manager.getBackendForQueryId(QUERY_ID)).isEqualTo(BACKEND_URL);

        verify(dao).findBackendUrlByQueryId(QUERY_ID);
    }
}
