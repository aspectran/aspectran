/*
 * Copyright (c) 2008-present The Aspectran Project
 *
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
package com.aspectran.mybatis.test;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.mybatis.metrics.MyBatisHealthCheck;
import com.aspectran.mybatis.metrics.MyBatisHealthStatus;
import com.aspectran.mybatis.metrics.MyBatisQueryMonitor;
import com.aspectran.mybatis.metrics.MyBatisQueryMonitorInterceptor;
import com.aspectran.mybatis.metrics.MyBatisQueryStatistics;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-observability.xml"
        }
)
class MyBatisObservabilityAndHealthTest {

    @Test
    void testQueryMonitorAndNestedScopes(@NonNull ActivityTester tester) throws ActivityPerformException {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("obsSqlSessionFactory");
        assertTrue(factory.getConfiguration().getInterceptors().stream()
                .anyMatch(MyBatisQueryMonitorInterceptor.class::isInstance));

        try (MyBatisQueryMonitor.Scope outer = MyBatisQueryMonitor.start(10, true)) {
            tester.perform(activity -> {
                TestDao obsDao = activity.getBean("obsDao");
                Member m1 = new Member();
                m1.setName("Monitored User");
                m1.setEmail("monitor@example.com");
                obsDao.insertMember(m1);

                try (MyBatisQueryMonitor.Scope inner = MyBatisQueryMonitor.start(5, true)) {
                    obsDao.getMember(m1.getId());
                    obsDao.getMemberList();

                    MyBatisQueryStatistics innerStats = inner.getStatistics();
                    assertEquals(2, innerStats.getTotalCount());
                    assertEquals(2, innerStats.getSelectCount());
                    assertEquals(0, innerStats.getInsertCount());
                    innerStats.assertSelectCountAtMost(2);
                    assertThrows(AssertionError.class, () -> innerStats.assertSelectCountAtMost(1));
                }
                return null;
            });

            MyBatisQueryStatistics outerStats = outer.getStatistics();
            assertEquals(3, outerStats.getTotalCount());
            assertEquals(1, outerStats.getInsertCount());
            assertEquals(2, outerStats.getSelectCount());
            assertEquals(3, outerStats.getSqlStatements().size());
            assertEquals(3, outerStats.getStatementIds().size());
            assertTrue(outerStats.getTotalElapsedMillis() >= 0);
            outerStats.assertTotalCountAtMost(3);
            assertThrows(AssertionError.class, () -> outerStats.assertTotalCountAtMost(2));
        }

        assertFalse(MyBatisQueryMonitor.isActive());
        assertNull(MyBatisQueryMonitor.current());
    }

    @Test
    void testSlowQueryStatisticsDetection() {
        MyBatisQueryStatistics stats = new MyBatisQueryStatistics(true, 10L);
        stats.record(SqlCommandType.SELECT, "ns.fast", "SELECT 1", 2_000_000L);
        stats.record(SqlCommandType.SELECT, "ns.slow", "SELECT SLEEP(1)", 25_000_000L);
        stats.record(SqlCommandType.UPDATE, "ns.update", "UPDATE t SET x = 1", 5_000_000L);

        assertEquals(3, stats.getTotalCount());
        assertEquals(2, stats.getSelectCount());
        assertEquals(1, stats.getUpdateCount());
        assertEquals(1, stats.getSlowQueryCount());
        assertTrue(stats.getTotalElapsedMillis() >= 30);
        assertThrows(AssertionError.class, stats::assertNoSlowQueries);
    }

    @Test
    void testHealthCheckAndClosedDataSourceDetection(@NonNull ActivityTester tester) {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("obsSqlSessionFactory");
        HikariDataSource ds = tester.getActivityContext().getBeanRegistry().getBean("obsDataSource");

        MyBatisHealthStatus healthy = MyBatisHealthCheck.check(factory);
        assertTrue(healthy.isHealthy());
        assertEquals("observability", healthy.getEnvironmentId());
        assertNull(healthy.getErrorMessage());
        assertTrue(healthy.getLatencyMillis() >= 0);
        assertEquals("observability", healthy.getDetails().get("environmentId"));
        assertNotNull(healthy.getDetails().get("mappedStatementCount"));

        MyBatisHealthStatus allCheck = MyBatisHealthCheck.checkAll(tester.getActivityContext()).get("observability");
        assertNotNull(allCheck);
        assertTrue(allCheck.isHealthy());

        MyBatisHealthStatus invalidQuery = MyBatisHealthCheck.check(factory, "SELECT * FROM non_existent_table_xyz");
        assertFalse(invalidQuery.isHealthy());
        assertNotNull(invalidQuery.getErrorMessage());

        ds.close();
        MyBatisHealthStatus closedStatus = MyBatisHealthCheck.check(factory);
        assertFalse(closedStatus.isHealthy());
        assertEquals("DataSource is closed", closedStatus.getErrorMessage());

        Map<String, MyBatisHealthStatus> afterClose = MyBatisHealthCheck.checkAll(tester.getActivityContext());
        assertFalse(afterClose.get("observability").isHealthy());
    }

    @Test
    void testDebugStatementLoggingWithoutMonitorScope(@NonNull ActivityTester tester) throws ActivityPerformException {
        Logger interceptorLogger = (Logger) LoggerFactory.getLogger(MyBatisQueryMonitorInterceptor.class);
        Level previousLevel = interceptorLogger.getLevel();
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        interceptorLogger.addAppender(listAppender);
        interceptorLogger.setLevel(Level.DEBUG);
        try {
            assertFalse(MyBatisQueryMonitor.isActive());
            tester.perform(activity -> {
                TestDao obsDao = activity.getBean("obsDao");
                obsDao.getMemberList();
                return null;
            });
            assertTrue(listAppender.list.stream().anyMatch(event ->
                    event.getLevel() == Level.DEBUG &&
                    event.getFormattedMessage().matches("Executed SELECT \\[.+\\.getMemberList] in \\d+ ms")));

            listAppender.list.clear();
            SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("obsSqlSessionFactory");
            MyBatisQueryMonitorInterceptor interceptor = factory.getConfiguration().getInterceptors().stream()
                    .filter(MyBatisQueryMonitorInterceptor.class::isInstance)
                    .map(MyBatisQueryMonitorInterceptor.class::cast)
                    .findFirst()
                    .orElseThrow();
            long previousThreshold = interceptor.getSlowQueryThresholdMillis();
            interceptor.setSlowQueryThresholdMillis(0L);
            try {
                // Verify threshold=0 does not enable slow-query warning; threshold=1 triggers WARN only when >=1 ms.
                interceptor.setSlowQueryThresholdMillis(1L);
                tester.perform(activity -> {
                    TestDao obsDao = activity.getBean("obsDao");
                    for (int i = 0; i < 20; i++) {
                        obsDao.getMemberList();
                    }
                    return null;
                });
                assertEquals(20, listAppender.list.size());
                for (ILoggingEvent event : listAppender.list) {
                    if (event.getLevel() == Level.WARN) {
                        assertTrue(event.getFormattedMessage().matches(
                                "Executed SELECT \\[.+\\.getMemberList] in \\d+ ms \\(slow query >= 1 ms\\): .+"));
                    } else {
                        assertEquals(Level.DEBUG, event.getLevel());
                        assertTrue(event.getFormattedMessage().matches(
                                "Executed SELECT \\[.+\\.getMemberList] in 0 ms"));
                    }
                }
            } finally {
                interceptor.setSlowQueryThresholdMillis(previousThreshold);
            }
        } finally {
            interceptorLogger.detachAppender(listAppender);
            interceptorLogger.setLevel(previousLevel);
            listAppender.stop();
        }
    }

}
