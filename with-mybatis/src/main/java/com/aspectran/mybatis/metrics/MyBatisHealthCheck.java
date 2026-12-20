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

import com.aspectran.core.context.ActivityContext;
import com.aspectran.utils.Assert;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Health check and configuration diagnostics utility for MyBatis
 * {@link SqlSessionFactory} instances.
 */
public final class MyBatisHealthCheck {

    /** Default validation query executed against the underlying datasource. */
    public static final String DEFAULT_VALIDATION_QUERY = "SELECT 1";

    private MyBatisHealthCheck() {
    }

    /**
     * Checks whether the given {@link SqlSessionFactory} is backed by an active
     * datasource and can execute the default validation query ({@value #DEFAULT_VALIDATION_QUERY}).
     * @param sqlSessionFactory the SqlSessionFactory to check
     * @return the resulting {@link MyBatisHealthStatus}
     */
    @NonNull
    public static MyBatisHealthStatus check(@NonNull SqlSessionFactory sqlSessionFactory) {
        return check(sqlSessionFactory, DEFAULT_VALIDATION_QUERY);
    }

    /**
     * Checks whether the given {@link SqlSessionFactory} is available and (when
     * {@code validationQuery} is non-empty) can execute a JDBC validation query.
     * @param sqlSessionFactory the SqlSessionFactory to check
     * @param validationQuery optional SQL validation query (may be {@code null} to skip DB query)
     * @return the resulting {@link MyBatisHealthStatus}
     */
    @NonNull
    public static MyBatisHealthStatus check(@NonNull SqlSessionFactory sqlSessionFactory,
                                            @Nullable String validationQuery) {
        Assert.notNull(sqlSessionFactory, "sqlSessionFactory must not be null");
        long startNanos = System.nanoTime();
        Configuration cfg = sqlSessionFactory.getConfiguration();
        Environment env = (cfg != null ? cfg.getEnvironment() : null);
        String envId = (env != null ? env.getId() : null);
        DataSource dataSource = (env != null ? env.getDataSource() : null);

        if (isDataSourceClosed(dataSource)) {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new MyBatisHealthStatus(false, envId, latencyMs,
                    "DataSource is closed", Collections.emptyMap());
        }

        try {
            if (validationQuery != null && !validationQuery.isEmpty()) {
                if (dataSource != null) {
                    try (Connection con = dataSource.getConnection();
                         Statement stmt = con.createStatement()) {
                        stmt.execute(validationQuery);
                    }
                } else {
                    try (SqlSession session = sqlSessionFactory.openSession();
                         Statement stmt = session.getConnection().createStatement()) {
                        stmt.execute(validationQuery);
                    }
                }
            } else if (dataSource != null) {
                try (Connection con = dataSource.getConnection()) {
                    if (con.isClosed()) {
                        long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                        return new MyBatisHealthStatus(false, envId, latencyMs,
                                "Obtained JDBC Connection is closed", Collections.emptyMap());
                    }
                }
            }
            Map<String, Object> details = extractConfigurationDetails(cfg, env);
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new MyBatisHealthStatus(true, envId, latencyMs, null, details);
        } catch (Exception e) {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new MyBatisHealthStatus(false, envId, latencyMs, e.getMessage(), Collections.emptyMap());
        }
    }

    /**
     * Checks all {@link SqlSessionFactory} beans registered in the given {@link ActivityContext}.
     * @param activityContext the activity context
     * @return a map of environment IDs (or generated keys) to {@link MyBatisHealthStatus}
     */
    @NonNull
    public static Map<String, MyBatisHealthStatus> checkAll(@NonNull ActivityContext activityContext) {
        Assert.notNull(activityContext, "activityContext must not be null");
        SqlSessionFactory[] factories = activityContext.getBeanRegistry().getBeansOfType(SqlSessionFactory.class);
        if (factories == null || factories.length == 0) {
            return Collections.emptyMap();
        }
        Map<String, MyBatisHealthStatus> results = new LinkedHashMap<>();
        for (int i = 0; i < factories.length; i++) {
            SqlSessionFactory factory = factories[i];
            MyBatisHealthStatus status = check(factory);
            String baseKey = (status.getEnvironmentId() != null ?
                    status.getEnvironmentId() : "sqlSessionFactory#" + i);
            String key = (results.containsKey(baseKey) ? baseKey + "#" + i : baseKey);
            results.put(key, status);
        }
        return Collections.unmodifiableMap(results);
    }

    private static boolean isDataSourceClosed(@Nullable DataSource dataSource) {
        if (dataSource == null) {
            return false;
        }
        try {
            Method isClosedMethod = dataSource.getClass().getMethod("isClosed");
            return Boolean.TRUE.equals(isClosedMethod.invoke(dataSource));
        } catch (NoSuchMethodException ignored) {
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    @NonNull
    private static Map<String, Object> extractConfigurationDetails(@Nullable Configuration cfg,
                                                                 @Nullable Environment env) {
        if (cfg == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> details = new LinkedHashMap<>();
        if (env != null && env.getId() != null) {
            details.put("environmentId", env.getId());
        }
        if (cfg.getDatabaseId() != null) {
            details.put("databaseId", cfg.getDatabaseId());
        }
        details.put("defaultExecutorType", cfg.getDefaultExecutorType().name());
        details.put("cacheEnabled", cfg.isCacheEnabled());
        details.put("mappedStatementCount", cfg.getMappedStatements().size());
        details.put("mapperCount", cfg.getMapperRegistry().getMappers().size());
        details.put("interceptorCount", cfg.getInterceptors().size());
        return Collections.unmodifiableMap(details);
    }

}
