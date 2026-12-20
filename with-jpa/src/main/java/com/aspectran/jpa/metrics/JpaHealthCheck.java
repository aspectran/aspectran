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

import com.aspectran.core.context.ActivityContext;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Health check and provider statistics utility for JPA {@link EntityManagerFactory} instances.
 */
public final class JpaHealthCheck {

    public static final String DEFAULT_VALIDATION_QUERY = "SELECT 1";

    private static final String HIBERNATE_SESSION_FACTORY = "org.hibernate.SessionFactory";

    private JpaHealthCheck() {
    }

    /**
     * Checks whether the given {@link EntityManagerFactory} is open and can execute
     * the default validation query ({@value #DEFAULT_VALIDATION_QUERY}).
     * @param entityManagerFactory the entity manager factory to check
     * @return the resulting {@link JpaHealthStatus}
     */
    public static @NonNull JpaHealthStatus check(@NonNull EntityManagerFactory entityManagerFactory) {
        return check(entityManagerFactory, DEFAULT_VALIDATION_QUERY);
    }

    /**
     * Checks whether the given {@link EntityManagerFactory} is open and (when
     * {@code validationQuery} is non-empty) can execute a native validation query.
     * @param entityManagerFactory the entity manager factory to check
     * @param validationQuery optional native SQL validation query (may be {@code null} to skip DB round-trip)
     * @return the resulting {@link JpaHealthStatus}
     */
    public static @NonNull JpaHealthStatus check(@NonNull EntityManagerFactory entityManagerFactory,
                                                 @Nullable String validationQuery) {
        Assert.notNull(entityManagerFactory, "entityManagerFactory must not be null");
        long startNanos = System.nanoTime();
        String unitName = entityManagerFactory.getName();

        if (!entityManagerFactory.isOpen()) {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new JpaHealthStatus(false, unitName, latencyMs,
                    "EntityManagerFactory is closed", Collections.emptyMap());
        }

        try {
            if (validationQuery != null && !validationQuery.isEmpty()) {
                try (EntityManager em = entityManagerFactory.createEntityManager()) {
                    Query query = em.createNativeQuery(validationQuery);
                    query.getSingleResult();
                }
            }
            Map<String, Object> details = extractProviderStatistics(entityManagerFactory);
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new JpaHealthStatus(true, unitName, latencyMs, null, details);
        } catch (Exception e) {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new JpaHealthStatus(false, unitName, latencyMs, e.getMessage(), Collections.emptyMap());
        }
    }

    /**
     * Checks all {@link EntityManagerFactory} beans registered in the given {@link ActivityContext}.
     * @param activityContext the activity context
     * @return a map of bean IDs (or unit names) to {@link JpaHealthStatus}
     */
    public static @NonNull Map<String, JpaHealthStatus> checkAll(@NonNull ActivityContext activityContext) {
        Assert.notNull(activityContext, "activityContext must not be null");
        EntityManagerFactory[] factories = activityContext.getBeanRegistry().getBeansOfType(EntityManagerFactory.class);
        if (factories == null || factories.length == 0) {
            return Collections.emptyMap();
        }
        Map<String, JpaHealthStatus> results = new LinkedHashMap<>();
        for (int i = 0; i < factories.length; i++) {
            EntityManagerFactory emf = factories[i];
            JpaHealthStatus status = check(emf);
            String key = (status.getPersistenceUnitName() != null ?
                    status.getPersistenceUnitName() : "entityManagerFactory#" + i);
            results.put(key, status);
        }
        return Collections.unmodifiableMap(results);
    }

    /**
     * Extracts runtime statistics from Hibernate's {@code Statistics} MBean/SPI if
     * Hibernate is active and {@code hibernate.generate_statistics} is enabled.
     * @param entityManagerFactory the entity manager factory
     * @return map of statistics metrics (empty if unavailable or disabled)
     */
    public static @NonNull Map<String, Object> extractProviderStatistics(@NonNull EntityManagerFactory entityManagerFactory) {
        ClassLoader cl = entityManagerFactory.getClass().getClassLoader();
        if (!ClassUtils.isPresent(HIBERNATE_SESSION_FACTORY, cl)) {
            return Collections.emptyMap();
        }
        try {
            Class<?> sfClass = ClassUtils.classForName(HIBERNATE_SESSION_FACTORY, false, cl);
            Object sf = entityManagerFactory.unwrap(sfClass);
            if (sf == null) {
                return Collections.emptyMap();
            }
            Object stats = sfClass.getMethod("getStatistics").invoke(sf);
            if (stats == null) {
                return Collections.emptyMap();
            }
            Method isEnabledMethod = stats.getClass().getMethod("isStatisticsEnabled");
            if (!Boolean.TRUE.equals(isEnabledMethod.invoke(stats))) {
                return Collections.emptyMap();
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("queryExecutionCount", stats.getClass().getMethod("getQueryExecutionCount").invoke(stats));
            map.put("queryExecutionMaxTime", stats.getClass().getMethod("getQueryExecutionMaxTime").invoke(stats));
            map.put("entityLoadCount", stats.getClass().getMethod("getEntityLoadCount").invoke(stats));
            map.put("entityInsertCount", stats.getClass().getMethod("getEntityInsertCount").invoke(stats));
            map.put("entityUpdateCount", stats.getClass().getMethod("getEntityUpdateCount").invoke(stats));
            map.put("entityDeleteCount", stats.getClass().getMethod("getEntityDeleteCount").invoke(stats));
            map.put("sessionOpenCount", stats.getClass().getMethod("getSessionOpenCount").invoke(stats));
            map.put("sessionCloseCount", stats.getClass().getMethod("getSessionCloseCount").invoke(stats));
            map.put("transactionCount", stats.getClass().getMethod("getTransactionCount").invoke(stats));
            map.put("optimisticFailureCount", stats.getClass().getMethod("getOptimisticFailureCount").invoke(stats));
            map.put("secondLevelCacheHitCount", stats.getClass().getMethod("getSecondLevelCacheHitCount").invoke(stats));
            map.put("secondLevelCacheMissCount", stats.getClass().getMethod("getSecondLevelCacheMissCount").invoke(stats));
            return Collections.unmodifiableMap(map);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

}
