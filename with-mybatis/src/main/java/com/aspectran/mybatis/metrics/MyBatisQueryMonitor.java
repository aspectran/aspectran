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

import org.apache.ibatis.mapping.SqlCommandType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Thread-scoped SQL execution monitor for detecting N+1 query issues, measuring
 * query counts and execution time, and flagging slow queries per request or test block.
 *
 * <p>Usage example:</p>
 * <pre>{@code
 * try (MyBatisQueryMonitor.Scope scope = MyBatisQueryMonitor.start(10, true)) {
 *     ownerDao.findOwnersWithPets();
 *     scope.getStatistics().assertSelectCountAtMost(2);
 * }
 * }</pre>
 */
public final class MyBatisQueryMonitor {

    private static final Logger logger = LoggerFactory.getLogger(MyBatisQueryMonitor.class);

    private static final ThreadLocal<Deque<Scope>> activeScopes = ThreadLocal.withInitial(ArrayDeque::new);

    private MyBatisQueryMonitor() {
    }

    /**
     * Starts a new monitoring scope on the current thread with no warning threshold
     * and SQL capture disabled.
     * @return the closable monitoring scope
     */
    public static @NonNull Scope start() {
        return start(-1, false, -1L);
    }

    /**
     * Starts a new monitoring scope on the current thread.
     * @param warningThreshold if greater than 0, logs a warning when the scope closes
     *                         with more than this many queries executed
     * @param captureSql whether to retain executed SQL strings and statement IDs in {@link MyBatisQueryStatistics}
     * @return the closable monitoring scope
     */
    public static @NonNull Scope start(int warningThreshold, boolean captureSql) {
        return start(warningThreshold, captureSql, -1L);
    }

    /**
     * Starts a new monitoring scope on the current thread.
     * @param warningThreshold if greater than 0, logs a warning when the scope closes
     *                         with more than this many queries executed
     * @param captureSql whether to retain executed SQL strings and statement IDs in {@link MyBatisQueryStatistics}
     * @param slowQueryThresholdMillis if greater than 0, counts queries taking at least this many
     *                                 milliseconds as slow queries
     * @return the closable monitoring scope
     */
    public static @NonNull Scope start(int warningThreshold, boolean captureSql, long slowQueryThresholdMillis) {
        Scope scope = new Scope(warningThreshold, captureSql, slowQueryThresholdMillis);
        activeScopes.get().push(scope);
        return scope;
    }

    /**
     * Returns whether a {@link MyBatisQueryMonitor} scope is currently active on this thread.
     * @return {@code true} if active, {@code false} otherwise
     */
    public static boolean isActive() {
        return !activeScopes.get().isEmpty();
    }

    /**
     * Returns the {@link MyBatisQueryStatistics} for the innermost active scope on this thread,
     * or {@code null} if no scope is active.
     * @return the current statistics, or {@code null}
     */
    @Nullable
    public static MyBatisQueryStatistics current() {
        Deque<Scope> deque = activeScopes.get();
        return (deque.isEmpty() ? null : deque.peek().getStatistics());
    }

    /**
     * Records an executed SQL statement in all active scopes on the current thread
     * (innermost and enclosing scopes).
     * @param commandType the MyBatis {@link SqlCommandType}
     * @param statementId the mapped statement ID
     * @param sql the SQL statement string
     * @param elapsedNanos execution duration in nanoseconds
     */
    public static void record(@Nullable SqlCommandType commandType,
                              @Nullable String statementId,
                              @Nullable String sql,
                              long elapsedNanos) {
        Deque<Scope> deque = activeScopes.get();
        if (deque.isEmpty()) {
            return;
        }
        for (Scope scope : deque) {
            scope.getStatistics().record(commandType, statementId, sql, elapsedNanos);
        }
    }

    /**
     * Closable monitoring scope representing a single measurement block on a thread.
     */
    public static final class Scope implements AutoCloseable {

        private final int warningThreshold;

        private final MyBatisQueryStatistics statistics;

        private boolean closed;

        Scope(int warningThreshold, boolean captureSql, long slowQueryThresholdMillis) {
            this.warningThreshold = warningThreshold;
            this.statistics = new MyBatisQueryStatistics(captureSql, slowQueryThresholdMillis);
        }

        /**
         * Returns the collected {@link MyBatisQueryStatistics} for this scope.
         * @return the query statistics
         */
        public MyBatisQueryStatistics getStatistics() {
            return statistics;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            Deque<Scope> deque = activeScopes.get();
            deque.remove(this);
            if (deque.isEmpty()) {
                activeScopes.remove();
            }
            if (warningThreshold > 0 && statistics.getTotalCount() > warningThreshold && logger.isWarnEnabled()) {
                logger.warn("MyBatisQueryMonitor threshold exceeded: executed {} SQL queries (threshold={}): {}",
                        statistics.getTotalCount(), warningThreshold, statistics);
            }
        }

    }

}
