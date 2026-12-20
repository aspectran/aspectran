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
package com.aspectran.mybatis;

import com.aspectran.utils.Assert;
import org.apache.ibatis.session.SqlSession;
import org.jspecify.annotations.NonNull;

import java.lang.reflect.ParameterizedType;

/**
 * Convenience base class that provides easy access to MyBatis mapper proxies
 * with different {@link org.apache.ibatis.session.ExecutorType} strategies.
 *
 * <p>Subclasses can either inject a {@link SqlMapperProvider} for multi-executor
 * access ({@link #mapper()}, {@link #batchMapper()}, {@link #reuseMapper()}) or
 * pass a {@link SqlSession} directly when a single executor strategy (typically
 * {@code SIMPLE}) is sufficient, eliminating the need for a separate
 * {@code SqlMapperProvider} bean.</p>
 *
 * @param <T> the type of the mapper interface
 */
public abstract class SqlMapperAccess<T> {

    private final SqlMapperProvider mapperProvider;

    private final Class<T> mapperType;

    /**
     * Instantiates a new {@code SqlMapperAccess} using the given {@link SqlMapperProvider}.
     * <p>This constructor automatically resolves the mapper interface type from the generic
     * type parameter. If the generic type information is missing or the inheritance
     * structure is too complex for automatic resolution, please use
     * {@link #SqlMapperAccess(SqlMapperProvider, Class)} to specify the mapper type explicitly.</p>
     * @param mapperProvider the provider for MyBatis mappers
     */
    public SqlMapperAccess(@NonNull SqlMapperProvider mapperProvider) {
        Assert.notNull(mapperProvider, "mapperProvider must not be null");
        this.mapperProvider = mapperProvider;
        this.mapperType = resolveMapperType();
    }

    /**
     * Instantiates a new {@code SqlMapperAccess} using the given {@link SqlMapperProvider}
     * and explicit mapper interface class.
     * @param mapperProvider the provider for MyBatis mappers
     * @param mapperType the specific mapper interface to be accessed
     */
    public SqlMapperAccess(@NonNull SqlMapperProvider mapperProvider, @NonNull Class<T> mapperType) {
        Assert.notNull(mapperProvider, "mapperProvider must not be null");
        Assert.notNull(mapperType, "mapperType must not be null");
        this.mapperProvider = mapperProvider;
        this.mapperType = mapperType;
    }

    /**
     * Instantiates a new {@code SqlMapperAccess} backed directly by a single {@link SqlSession}
     * (typically a {@code SIMPLE} executor session agent such as {@link DefaultSqlSessionAgent},
     * {@link com.aspectran.mybatis.routing.RoutingSqlSessionAgent}, or
     * {@link com.aspectran.mybatis.routing.MultiDataSourceSqlSessionAgent}).
     * <p>This constructor automatically resolves the mapper interface type from the generic
     * type parameter. If automatic resolution is not possible, use
     * {@link #SqlMapperAccess(SqlSession, Class)} instead.</p>
     * @param sqlSession the {@link SqlSession} used to execute mapper operations
     */
    public SqlMapperAccess(@NonNull SqlSession sqlSession) {
        this(new MultiExecutorSqlMapperProvider(sqlSession));
    }

    /**
     * Instantiates a new {@code SqlMapperAccess} backed directly by a single {@link SqlSession}
     * and explicit mapper interface class.
     * @param sqlSession the {@link SqlSession} used to execute mapper operations
     * @param mapperType the specific mapper interface to be accessed
     */
    public SqlMapperAccess(@NonNull SqlSession sqlSession, @NonNull Class<T> mapperType) {
        this(new MultiExecutorSqlMapperProvider(sqlSession), mapperType);
    }

    @SuppressWarnings("unchecked")
    private Class<T> resolveMapperType() {
        return (Class<T>) ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0];
    }

    /**
     * Returns the underlying mapper provider.
     * @return the mapper provider
     */
    public SqlMapperProvider getMapperProvider() {
        return mapperProvider;
    }

    /**
     * Returns the {@link SqlSession} instance that uses the SIMPLE executor type.
     * @return the SqlSession with SIMPLE executor behavior
     */
    public SqlSession session() {
        return mapperProvider.session();
    }

    /**
     * Returns the {@link SqlSession} instance that uses the BATCH executor type.
     * @return the SqlSession with BATCH executor behavior
     */
    public SqlSession batchSession() {
        return mapperProvider.batchSession();
    }

    /**
     * Returns the {@link SqlSession} instance that uses the REUSE executor type.
     * @return the SqlSession with REUSE executor behavior
     */
    public SqlSession reuseSession() {
        return mapperProvider.reuseSession();
    }

    /**
     * Returns a mapper instance that is bound to the SIMPLE {@link SqlSession}.
     * @return a mapper instance
     */
    public T mapper() {
        return mapperProvider.mapper(mapperType);
    }

    /**
     * Returns a mapper instance that is bound to the BATCH {@link SqlSession}.
     * @return a mapper instance
     */
    public T batchMapper() {
        return mapperProvider.batchMapper(mapperType);
    }

    /**
     * Returns a mapper instance that is bound to the REUSE {@link SqlSession}.
     * @return a mapper instance
     */
    public T reuseMapper() {
        return mapperProvider.reuseMapper(mapperType);
    }

}
