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
package com.aspectran.mybatis.mapper;

import com.aspectran.core.component.bean.ablility.InitializableFactoryBean;
import com.aspectran.mybatis.SqlSessionProvider;
import com.aspectran.utils.Assert;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.jspecify.annotations.NonNull;

/**
 * {@link com.aspectran.core.component.bean.ablility.FactoryBean} that creates a
 * thread-safe, Aspectran-advised MyBatis mapper proxy for a single mapper interface.
 *
 * <p>The created mapper delegates all calls through the configured
 * {@link SqlSessionProvider} (typically a {@link com.aspectran.mybatis.DefaultSqlSessionAgent}
 * or {@link com.aspectran.mybatis.routing.RoutingSqlSessionAgent}) without
 * eagerly opening a database connection during startup.</p>
 *
 * @param <T> the mapper interface type
 */
public class MapperFactoryBean<T> implements InitializableFactoryBean<T> {

    private SqlSessionProvider sqlSessionProvider;

    private Class<T> mapperInterface;

    private boolean addToConfig = true;

    private T mapperProxy;

    public MapperFactoryBean() {
    }

    public MapperFactoryBean(Class<T> mapperInterface) {
        this.mapperInterface = mapperInterface;
    }

    /**
     * Returns the {@link SqlSessionProvider} supplying the {@link SqlSession} proxy.
     * @return the sql session provider
     */
    public SqlSessionProvider getSqlSessionProvider() {
        return sqlSessionProvider;
    }

    /**
     * Sets the {@link SqlSessionProvider} (must also implement {@link SqlSession})
     * used to back created mapper proxies.
     * @param sqlSessionProvider the sql session provider agent
     */
    public void setSqlSessionProvider(SqlSessionProvider sqlSessionProvider) {
        this.sqlSessionProvider = sqlSessionProvider;
    }

    /**
     * Returns the MyBatis mapper interface type.
     * @return the mapper interface
     */
    public Class<T> getMapperInterface() {
        return mapperInterface;
    }

    /**
     * Sets the MyBatis mapper interface type.
     * @param mapperInterface the mapper interface
     */
    public void setMapperInterface(Class<T> mapperInterface) {
        this.mapperInterface = mapperInterface;
    }

    /**
     * Returns whether to register {@link #getMapperInterface()} on the
     * {@link Configuration} if not already present.
     * @return {@code true} to register automatically (default), {@code false} otherwise
     */
    public boolean isAddToConfig() {
        return addToConfig;
    }

    /**
     * Sets whether to register {@link #getMapperInterface()} on the
     * {@link Configuration} if not already present.
     * @param addToConfig {@code true} to register automatically, {@code false} otherwise
     */
    public void setAddToConfig(boolean addToConfig) {
        this.addToConfig = addToConfig;
    }

    @Override
    public void initialize() {
        Assert.notNull(sqlSessionProvider, "sqlSessionProvider must not be null");
        Assert.notNull(mapperInterface, "mapperInterface must not be null");
        this.mapperProxy = getMapper(sqlSessionProvider, mapperInterface, addToConfig);
    }

    @Override
    public T getObject() {
        return mapperProxy;
    }

    /**
     * Creates an Aspectran-advised MyBatis mapper proxy for the given
     * {@code mapperInterface} backed by {@code sqlSessionProvider}.
     * @param <T> the mapper interface type
     * @param sqlSessionProvider the AOP-advised {@link SqlSessionProvider}
     * @param mapperInterface the mapper interface class
     * @return the thread-safe mapper proxy
     */
    public static <T> T getMapper(@NonNull SqlSessionProvider sqlSessionProvider,
                                    @NonNull Class<T> mapperInterface) {
        return getMapper(sqlSessionProvider, mapperInterface, true);
    }

    /**
     * Creates an Aspectran-advised MyBatis mapper proxy for the given
     * {@code mapperInterface} backed by {@code sqlSessionProvider}.
     * @param <T> the mapper interface type
     * @param sqlSessionProvider the AOP-advised {@link SqlSessionProvider}
     * @param mapperInterface the mapper interface class
     * @param addToConfig whether to register the mapper in MyBatis configuration if absent
     * @return the thread-safe mapper proxy
     */
    public static <T> T getMapper(@NonNull SqlSessionProvider sqlSessionProvider,
                                    @NonNull Class<T> mapperInterface,
                                    boolean addToConfig) {
        Assert.notNull(sqlSessionProvider, "sqlSessionProvider must not be null");
        Assert.notNull(mapperInterface, "mapperInterface must not be null");
        Assert.isTrue(mapperInterface.isInterface(), "mapperInterface must be an interface");
        Assert.isInstanceOf(SqlSession.class, sqlSessionProvider,
                "sqlSessionProvider must implement org.apache.ibatis.session.SqlSession");

        Configuration configuration = sqlSessionProvider.getSqlSessionFactory().getConfiguration();
        if (addToConfig && !configuration.hasMapper(mapperInterface)) {
            configuration.addMapper(mapperInterface);
        }
        return configuration.getMapper(mapperInterface, (SqlSession) sqlSessionProvider);
    }

}
