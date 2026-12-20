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

import com.aspectran.utils.ClassUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Thread-scoped SQL execution monitor for detecting N+1 query issues and
 * measuring query counts per request or test block.
 *
 * <p>Usage example:</p>
 * <pre>{@code
 * try (JpaQueryMonitor.Scope scope = JpaQueryMonitor.start(10, true)) {
 *     vetDao.findAll(pageInfo);
 *     scope.getStatistics().assertSelectCountAtMost(2);
 * }
 * }</pre>
 */
public final class JpaQueryMonitor {

    private static final Logger logger = LoggerFactory.getLogger(JpaQueryMonitor.class);

    private static final String HIBERNATE_STATEMENT_INSPECTOR =
            "org.hibernate.resource.jdbc.spi.StatementInspector";

    private static final ThreadLocal<Deque<Scope>> activeScopes = ThreadLocal.withInitial(ArrayDeque::new);

    private JpaQueryMonitor() {
    }

    /**
     * Starts a new monitoring scope on the current thread with no warning threshold
     * and SQL capture disabled.
     * @return the closable monitoring scope
     */
    @NonNull
    public static Scope start() {
        return start(-1, false);
    }

    /**
     * Starts a new monitoring scope on the current thread.
     * @param warningThreshold if greater than 0, logs a warning when the scope closes
     *                         with more than this many queries executed
     * @param captureSql whether to retain the executed SQL strings in {@link JpaQueryStatistics}
     * @return the closable monitoring scope
     */
    @NonNull
    public static Scope start(int warningThreshold, boolean captureSql) {
        Scope scope = new Scope(warningThreshold, captureSql);
        activeScopes.get().push(scope);
        return scope;
    }

    /**
     * Returns whether a {@link JpaQueryMonitor} scope is currently active on this thread.
     * @return {@code true} if active, {@code false} otherwise
     */
    public static boolean isActive() {
        return !activeScopes.get().isEmpty();
    }

    /**
     * Returns the {@link JpaQueryStatistics} for the innermost active scope on this thread,
     * or {@code null} if no scope is active.
     * @return the current statistics, or {@code null}
     */
    @Nullable
    public static JpaQueryStatistics current() {
        Deque<Scope> deque = activeScopes.get();
        return (deque.isEmpty() ? null : deque.peek().getStatistics());
    }

    /**
     * Records an executed SQL statement in all active scopes on the current thread
     * (innermost and enclosing scopes).
     * @param sql the SQL statement
     */
    public static void recordSql(@Nullable String sql) {
        if (sql == null || sql.isEmpty()) {
            return;
        }
        Deque<Scope> deque = activeScopes.get();
        if (!deque.isEmpty()) {
            for (Scope scope : deque) {
                scope.getStatistics().record(sql);
            }
        }
    }

    /**
     * Creates a dynamic proxy implementing Hibernate's
     * {@code org.hibernate.resource.jdbc.spi.StatementInspector} that forwards
     * inspected SQL statements to {@link #recordSql(String)}.
     * @param classLoader the class loader used to load Hibernate SPI interfaces
     * @return the {@code StatementInspector} instance, or {@code null} if Hibernate is absent
     */
    @Nullable
    public static Object createHibernateStatementInspector(@Nullable ClassLoader classLoader) {
        ClassLoader cl = (classLoader != null ? classLoader : JpaQueryMonitor.class.getClassLoader());
        if (!ClassUtils.isPresent(HIBERNATE_STATEMENT_INSPECTOR, cl)) {
            return null;
        }
        try {
            Class<?> inspectorInterface = ClassUtils.classForName(HIBERNATE_STATEMENT_INSPECTOR, false, cl);
            return Proxy.newProxyInstance(cl, new Class<?>[] { inspectorInterface }, (proxy, method, args) -> {
                String name = method.getName();
                if ("inspect".equals(name) && args != null && args.length == 1) {
                    String sql = (String) args[0];
                    recordSql(sql);
                    return sql;
                }
                if ("toString".equals(name)) {
                    return "AspectranJpaQueryMonitorStatementInspector";
                }
                if ("hashCode".equals(name)) {
                    return System.identityHashCode(proxy);
                }
                if ("equals".equals(name)) {
                    return (proxy == args[0]);
                }
                return null;
            });
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    /**
     * Represents an active {@link JpaQueryMonitor} scope on the current thread.
     */
    public static final class Scope implements AutoCloseable {

        private final int warningThreshold;

        private final JpaQueryStatistics statistics;

        private boolean closed;

        private Scope(int warningThreshold, boolean captureSql) {
            this.warningThreshold = warningThreshold;
            this.statistics = new JpaQueryStatistics(captureSql);
        }

        /**
         * Returns the statistics collected during this scope.
         * @return the query statistics
         */
        public JpaQueryStatistics getStatistics() {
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
                logger.warn("Potential N+1 or excessive SQL execution detected: executed {} queries " +
                        "(threshold={}) -> {}", statistics.getTotalCount(), warningThreshold, statistics);
            }
        }

    }

}
