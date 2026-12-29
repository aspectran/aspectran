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

import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * MyBatis {@link Interceptor} that forwards SQL execution metadata, command types,
 * and execution times to {@link MyBatisQueryMonitor} when a scope is active on the
 * current thread, logs concise statement execution summaries at {@code DEBUG} level
 * when enabled, and optionally logs slow queries exceeding a configured threshold.
 *
 * <p>Has minimal overhead when no {@link MyBatisQueryMonitor} scope is active,
 * debug logging is disabled, and {@link #getSlowQueryThresholdMillis()} is non-positive.</p>
 */
@Intercepts({
        @Signature(type = Executor.class, method = "update",
                args = { MappedStatement.class, Object.class }),
        @Signature(type = Executor.class, method = "query",
                args = { MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class }),
        @Signature(type = Executor.class, method = "query",
                args = { MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class, CacheKey.class, BoundSql.class }),
        @Signature(type = Executor.class, method = "queryCursor",
                args = { MappedStatement.class, Object.class, RowBounds.class })
})
public class MyBatisQueryMonitorInterceptor implements Interceptor {

    private static final Logger logger = LoggerFactory.getLogger(MyBatisQueryMonitorInterceptor.class);

    private long slowQueryThresholdMillis = -1L;

    /**
     * Instantiates a new {@code MyBatisQueryMonitorInterceptor}.
     */
    public MyBatisQueryMonitorInterceptor() {
    }

    /**
     * Instantiates a new {@code MyBatisQueryMonitorInterceptor} with a global
     * slow-query warning threshold.
     * @param slowQueryThresholdMillis slow-query warning threshold in milliseconds (non-positive to disable)
     */
    public MyBatisQueryMonitorInterceptor(long slowQueryThresholdMillis) {
        this.slowQueryThresholdMillis = slowQueryThresholdMillis;
    }

    /**
     * Returns the slow-query logging threshold in milliseconds.
     * @return the slow-query threshold in milliseconds, or non-positive if disabled
     */
    public long getSlowQueryThresholdMillis() {
        return slowQueryThresholdMillis;
    }

    /**
     * Sets the global slow-query logging threshold in milliseconds.
     * @param slowQueryThresholdMillis slow-query warning threshold in milliseconds (non-positive to disable)
     */
    public void setSlowQueryThresholdMillis(long slowQueryThresholdMillis) {
        this.slowQueryThresholdMillis = slowQueryThresholdMillis;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        boolean monitorActive = MyBatisQueryMonitor.isActive();
        boolean debugEnabled = logger.isDebugEnabled();
        if (!monitorActive && slowQueryThresholdMillis <= 0 && !debugEnabled) {
            return invocation.proceed();
        }
        long startNanos = System.nanoTime();
        try {
            return invocation.proceed();
        } finally {
            long elapsedNanos = System.nanoTime() - startNanos;
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(elapsedNanos);
            Object[] args = invocation.getArgs();
            MappedStatement ms = (args != null && args.length > 0 && args[0] instanceof MappedStatement ?
                    (MappedStatement) args[0] : null);
            String statementId = (ms != null ? ms.getId() : null);
            SqlCommandType commandType = (ms != null ? ms.getSqlCommandType() : SqlCommandType.UNKNOWN);
            boolean slowQuery = (slowQueryThresholdMillis > 0 &&
                    elapsedMs >= slowQueryThresholdMillis &&
                    logger.isWarnEnabled());
            String sql = (monitorActive || slowQuery) ? resolveSql(ms, args) : null;
            if (monitorActive) {
                MyBatisQueryMonitor.record(commandType, statementId, sql, elapsedNanos);
            }
            if (slowQuery) {
                logger.warn("Executed {} [{}] in {} ms (slow query >= {} ms): {}",
                        commandType, statementId, elapsedMs, slowQueryThresholdMillis, sql);
            } else if (debugEnabled) {
                logger.debug("Executed {} [{}] in {} ms", commandType, statementId, elapsedMs);
            }
        }
    }

    @Nullable
    private String resolveSql(@Nullable MappedStatement ms, Object @Nullable [] args) {
        if (args != null && args.length >= 6 && args[5] instanceof BoundSql bs) {
            return bs.getSql();
        }
        if (ms != null) {
            try {
                Object parameter = (args != null && args.length > 1 ? args[1] : null);
                BoundSql boundSql = ms.getBoundSql(parameter);
                if (boundSql != null) {
                    return boundSql.getSql();
                }
            } catch (Exception ignored) {
                // Fallback gracefully if SQL cannot be bound dynamically
            }
        }
        return null;
    }

}
