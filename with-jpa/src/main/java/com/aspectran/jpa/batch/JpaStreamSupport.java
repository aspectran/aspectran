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
package com.aspectran.jpa.batch;

import com.aspectran.utils.Assert;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.jspecify.annotations.NonNull;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Helper utilities for safely consuming JPA {@link Stream} results and
 * configuring read-only streaming query hints across JPA providers.
 */
public final class JpaStreamSupport {

    private static final String HIBERNATE_FETCH_SIZE = "org.hibernate.fetchSize";
    private static final String HIBERNATE_READ_ONLY = "org.hibernate.readOnly";
    private static final String HIBERNATE_CACHEABLE = "org.hibernate.cacheable";

    private static final String ECLIPSELINK_FETCH_SIZE = "eclipselink.jdbc.fetch-size";
    private static final String ECLIPSELINK_READ_ONLY = "eclipselink.read-only";

    private JpaStreamSupport() {
    }

    /**
     * Executes {@link TypedQuery#getResultStream()} within a try-with-resources block
     * and passes the {@link Stream} to the given consumer, guaranteeing closure of
     * the underlying database cursor.
     * @param <T> the element type
     * @param query the typed query
     * @param consumer the stream consumer
     */
    public static <T> void consumeStream(@NonNull TypedQuery<T> query, @NonNull Consumer<Stream<T>> consumer) {
        Assert.notNull(query, "query must not be null");
        Assert.notNull(consumer, "consumer must not be null");
        try (Stream<T> stream = query.getResultStream()) {
            consumer.accept(stream);
        }
    }

    /**
     * Executes {@link TypedQuery#getResultStream()} within a try-with-resources block
     * and transforms the {@link Stream} via {@code mapper}, guaranteeing closure of
     * the underlying database cursor.
     * @param <T> the element type
     * @param <R> the mapped result type
     * @param query the typed query
     * @param mapper the stream mapping function
     * @return the mapped result
     */
    public static <T, R> R mapStream(@NonNull TypedQuery<T> query, @NonNull Function<Stream<T>, R> mapper) {
        Assert.notNull(query, "query must not be null");
        Assert.notNull(mapper, "mapper must not be null");
        try (Stream<T> stream = query.getResultStream()) {
            return mapper.apply(stream);
        }
    }

    /**
     * Applies provider-appropriate read-only and JDBC fetch size hints to the
     * given JPA {@link Query} for memory-efficient streaming.
     * @param query the JPA query
     * @param fetchSize the JDBC fetch size (must be at least 1)
     */
    public static void applyReadOnlyStreamHints(@NonNull Query query, int fetchSize) {
        Assert.notNull(query, "query must not be null");
        Assert.isTrue(fetchSize >= 1, "fetchSize must be at least 1");

        String className = query.getClass().getName();
        if (className.startsWith("org.hibernate.")) {
            query.setHint(HIBERNATE_FETCH_SIZE, fetchSize);
            query.setHint(HIBERNATE_READ_ONLY, Boolean.TRUE);
            query.setHint(HIBERNATE_CACHEABLE, Boolean.FALSE);
        } else if (className.startsWith("org.eclipse.persistence.")) {
            query.setHint(ECLIPSELINK_FETCH_SIZE, fetchSize);
            query.setHint(ECLIPSELINK_READ_ONLY, "true");
        }
    }

}
