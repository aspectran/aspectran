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
package com.aspectran.jpa.metrics;

import com.aspectran.utils.Assert;
import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Holds SQL execution counts and optional captured statements for a monitored
 * {@link JpaQueryMonitor} scope.
 */
public class JpaQueryStatistics {

    private final boolean captureSql;

    private final List<String> sqlStatements;

    private long selectCount;

    private long insertCount;

    private long updateCount;

    private long deleteCount;

    private long otherCount;

    /**
     * Constructs a new {@code JpaQueryStatistics}.
     * @param captureSql whether to retain executed SQL strings in memory
     */
    public JpaQueryStatistics(boolean captureSql) {
        this.captureSql = captureSql;
        this.sqlStatements = (captureSql ? new ArrayList<>() : null);
    }

    /**
     * Records an executed SQL statement and updates statement type counters.
     * @param sql the SQL statement string
     */
    public void record(@NonNull String sql) {
        String trimmed = sql.stripLeading();
        String lower = trimmed.substring(0, Math.min(trimmed.length(), 10)).toLowerCase(Locale.ROOT);
        if (lower.startsWith("select")) {
            selectCount++;
        } else if (lower.startsWith("insert")) {
            insertCount++;
        } else if (lower.startsWith("update")) {
            updateCount++;
        } else if (lower.startsWith("delete")) {
            deleteCount++;
        } else {
            otherCount++;
        }
        if (captureSql) {
            sqlStatements.add(sql);
        }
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
     * Returns the number of other SQL statements (e.g., DDL, sequence, stored procedure).
     * @return the other statement count
     */
    public long getOtherCount() {
        return otherCount;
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

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.append("total", getTotalCount());
        tsb.append("select", selectCount);
        tsb.append("insert", insertCount);
        tsb.append("update", updateCount);
        tsb.append("delete", deleteCount);
        tsb.append("other", otherCount);
        return tsb.toString();
    }

}
