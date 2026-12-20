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
package com.aspectran.mybatis.metrics;

import com.aspectran.utils.Assert;
import com.aspectran.utils.ToStringBuilder;
import org.apache.ibatis.mapping.SqlCommandType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Holds SQL execution counts, timing, slow-query counts, and optional captured
 * statements for a monitored {@link MyBatisQueryMonitor} scope.
 */
public class MyBatisQueryStatistics {

    private final boolean captureSql;

    private final long slowQueryThresholdMillis;

    private final List<String> sqlStatements;

    private final List<String> statementIds;

    private long selectCount;

    private long insertCount;

    private long updateCount;

    private long deleteCount;

    private long otherCount;

    private long slowQueryCount;

    private long totalElapsedNanos;

    /**
     * Constructs a new {@code MyBatisQueryStatistics} with no slow-query threshold.
     * @param captureSql whether to retain executed SQL strings and statement IDs in memory
     */
    public MyBatisQueryStatistics(boolean captureSql) {
        this(captureSql, -1L);
    }

    /**
     * Constructs a new {@code MyBatisQueryStatistics}.
     * @param captureSql whether to retain executed SQL strings and statement IDs in memory
     * @param slowQueryThresholdMillis threshold in milliseconds at or above which a query
     *                                 is counted as slow (non-positive to disable)
     */
    public MyBatisQueryStatistics(boolean captureSql, long slowQueryThresholdMillis) {
        this.captureSql = captureSql;
        this.slowQueryThresholdMillis = slowQueryThresholdMillis;
        this.sqlStatements = (captureSql ? new ArrayList<>() : null);
        this.statementIds = (captureSql ? new ArrayList<>() : null);
    }

    /**
     * Records an executed MyBatis mapped statement and updates counters and timing.
     * @param commandType the MyBatis {@link SqlCommandType}, or {@code null}
     * @param statementId the mapped statement ID, or {@code null}
     * @param sql the SQL statement string, or {@code null}
     * @param elapsedNanos the execution duration in nanoseconds
     */
    public void record(@Nullable SqlCommandType commandType,
                       @Nullable String statementId,
                       @Nullable String sql,
                       long elapsedNanos) {
        SqlCommandType resolvedType = commandType;
        if (resolvedType == null || resolvedType == SqlCommandType.UNKNOWN) {
            resolvedType = inferCommandType(sql);
        }
        switch (resolvedType) {
            case SELECT -> selectCount++;
            case INSERT -> insertCount++;
            case UPDATE -> updateCount++;
            case DELETE -> deleteCount++;
            default -> otherCount++;
        }
        if (elapsedNanos > 0) {
            totalElapsedNanos += elapsedNanos;
        }
        if (slowQueryThresholdMillis > 0 &&
                TimeUnit.NANOSECONDS.toMillis(elapsedNanos) >= slowQueryThresholdMillis) {
            slowQueryCount++;
        }
        if (captureSql) {
            if (sql != null) {
                sqlStatements.add(sql);
            }
            if (statementId != null) {
                statementIds.add(statementId);
            }
        }
    }

    private static SqlCommandType inferCommandType(@Nullable String sql) {
        if (sql == null) {
            return SqlCommandType.UNKNOWN;
        }
        String trimmed = sql.stripLeading();
        String lower = trimmed.substring(0, Math.min(trimmed.length(), 10)).toLowerCase(Locale.ROOT);
        if (lower.startsWith("select")) {
            return SqlCommandType.SELECT;
        } else if (lower.startsWith("insert")) {
            return SqlCommandType.INSERT;
        } else if (lower.startsWith("update")) {
            return SqlCommandType.UPDATE;
        } else if (lower.startsWith("delete")) {
            return SqlCommandType.DELETE;
        }
        return SqlCommandType.UNKNOWN;
    }

    /**
     * Returns the total number of SQL statements executed in this scope.
     * @return the total query count
     */
    public long getTotalCount() {
        return (selectCount + insertCount + updateCount + deleteCount + otherCount);
    }

    /**
     * Returns the number of {@code SELECT} statements executed in this scope.
     * @return the select count
     */
    public long getSelectCount() {
        return selectCount;
    }

    /**
     * Returns the number of {@code INSERT} statements executed in this scope.
     * @return the insert count
     */
    public long getInsertCount() {
        return insertCount;
    }

    /**
     * Returns the number of {@code UPDATE} statements executed in this scope.
     * @return the update count
     */
    public long getUpdateCount() {
        return updateCount;
    }

    /**
     * Returns the number of {@code DELETE} statements executed in this scope.
     * @return the delete count
     */
    public long getDeleteCount() {
        return deleteCount;
    }

    /**
     * Returns the number of other SQL statements (e.g., DDL, flush, stored procedure).
     * @return the other statement count
     */
    public long getOtherCount() {
        return otherCount;
    }

    /**
     * Returns the number of queries whose execution time reached or exceeded
     * the configured slow-query threshold.
     * @return the slow query count
     */
    public long getSlowQueryCount() {
        return slowQueryCount;
    }

    /**
     * Returns the cumulative execution time of all recorded queries in milliseconds.
     * @return the total elapsed time in milliseconds
     */
    public long getTotalElapsedMillis() {
        return TimeUnit.NANOSECONDS.toMillis(totalElapsedNanos);
    }

    /**
     * Returns an unmodifiable list of captured SQL statements (empty if SQL capture
     * was not enabled).
     * @return the captured SQL statements
     */
    public List<String> getSqlStatements() {
        return (sqlStatements != null ? Collections.unmodifiableList(sqlStatements) : Collections.emptyList());
    }

    /**
     * Returns an unmodifiable list of captured MyBatis statement IDs (empty if SQL
     * capture was not enabled).
     * @return the captured statement IDs
     */
    public List<String> getStatementIds() {
        return (statementIds != null ? Collections.unmodifiableList(statementIds) : Collections.emptyList());
    }

    /**
     * Asserts that the total executed query count does not exceed {@code maxQueries}.
     * Useful in integration tests to guard against N+1 query regressions.
     * @param maxQueries maximum permitted query count
     * @throws AssertionError if the total query count exceeds {@code maxQueries}
     */
    public void assertTotalCountAtMost(long maxQueries) {
        Assert.isTrue(maxQueries >= 0, "maxQueries must not be negative");
        long total = getTotalCount();
        if (total > maxQueries) {
            throw new AssertionError("Expected at most " + maxQueries + " SQL queries, but executed " +
                    total + " (select=" + selectCount + ", insert=" + insertCount +
                    ", update=" + updateCount + ", delete=" + deleteCount + ", other=" + otherCount + ")");
        }
    }

    /**
     * Asserts that the executed {@code SELECT} query count does not exceed {@code maxSelects}.
     * @param maxSelects maximum permitted select count
     * @throws AssertionError if the select count exceeds {@code maxSelects}
     */
    public void assertSelectCountAtMost(long maxSelects) {
        Assert.isTrue(maxSelects >= 0, "maxSelects must not be negative");
        if (selectCount > maxSelects) {
            throw new AssertionError("Expected at most " + maxSelects +
                    " SELECT queries, but executed " + selectCount);
        }
    }

    /**
     * Asserts that no slow queries were recorded in this scope.
     * @throws AssertionError if one or more slow queries were recorded
     */
    public void assertNoSlowQueries() {
        if (slowQueryCount > 0) {
            throw new AssertionError("Expected no slow queries (threshold=" +
                    slowQueryThresholdMillis + " ms), but detected " + slowQueryCount);
        }
    }

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.append("total", getTotalCount());
        tsb.append("select", selectCount);
        tsb.append("insert", insertCount);
        tsb.append("update", updateCount);
        tsb.append("delete", deleteCount);
        tsb.append("other", otherCount);
        tsb.append("slow", slowQueryCount);
        tsb.append("totalElapsedMs", getTotalElapsedMillis());
        return tsb.toString();
    }

}
