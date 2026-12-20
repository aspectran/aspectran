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
package com.aspectran.mybatis.batch;

import com.aspectran.utils.Assert;
import org.apache.ibatis.cursor.Cursor;
import org.jspecify.annotations.NonNull;

import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Helper utilities for safely consuming MyBatis {@link Cursor} results without
 * leaking underlying JDBC {@link java.sql.ResultSet} resources.
 */
public final class MyBatisStreamSupport {

    private MyBatisStreamSupport() {
    }

    /**
     * Consumes the given {@link Cursor} inside a {@code try-with-resources} block,
     * guaranteeing closure of the underlying cursor.
     * @param <T> the element type
     * @param cursor the MyBatis cursor
     * @param consumer consumer reading elements from the cursor
     */
    public static <T> void consumeCursor(@NonNull Cursor<T> cursor, @NonNull Consumer<Cursor<T>> consumer) {
        Assert.notNull(consumer, "consumer must not be null");
        mapCursor(cursor, c -> {
            consumer.accept(c);
            return null;
        });
    }

    /**
     * Transforms elements from the given {@link Cursor} inside a {@code try-with-resources}
     * block, guaranteeing closure of the underlying cursor.
     * @param <T> the element type
     * @param <R> the mapped result type
     * @param cursor the MyBatis cursor
     * @param mapper function mapping the cursor to a result
     * @return the mapped result
     */
    public static <T, R> R mapCursor(@NonNull Cursor<T> cursor, @NonNull Function<Cursor<T>, R> mapper) {
        Assert.notNull(cursor, "cursor must not be null");
        Assert.notNull(mapper, "mapper must not be null");
        try (Cursor<T> c = cursor) {
            return mapper.apply(c);
        }
    }

    /**
     * Exposes the given {@link Cursor} as a sequential {@link Stream} inside a
     * {@code try-with-resources} block, guaranteeing closure of the cursor.
     * @param <T> the element type
     * @param cursor the MyBatis cursor
     * @param consumer consumer processing the stream
     */
    public static <T> void consumeStream(@NonNull Cursor<T> cursor, @NonNull Consumer<Stream<T>> consumer) {
        Assert.notNull(consumer, "consumer must not be null");
        mapStream(cursor, stream -> {
            consumer.accept(stream);
            return null;
        });
    }

    /**
     * Exposes the given {@link Cursor} as a sequential {@link Stream} inside a
     * {@code try-with-resources} block and returns the mapped result, guaranteeing
     * closure of the cursor.
     * @param <T> the element type
     * @param <R> the mapped result type
     * @param cursor the MyBatis cursor
     * @param mapper mapping function applied to the stream
     * @return the mapped result
     */
    public static <T, R> R mapStream(@NonNull Cursor<T> cursor, @NonNull Function<Stream<T>, R> mapper) {
        Assert.notNull(cursor, "cursor must not be null");
        Assert.notNull(mapper, "mapper must not be null");
        try (Cursor<T> c = cursor;
             Stream<T> stream = StreamSupport.stream(Spliterators.spliteratorUnknownSize(c.iterator(), 0), false)) {
            return mapper.apply(stream);
        }
    }

}
