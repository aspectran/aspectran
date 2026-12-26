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
package com.aspectran.mybatis.routing;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.mybatis.AbstractSqlSessionProvider;
import com.aspectran.mybatis.SqlSessionAdvice;
import com.aspectran.mybatis.tx.TransactionContext;
import com.aspectran.mybatis.tx.TransactionContext.TransactionScope;
import com.aspectran.utils.Assert;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link org.apache.ibatis.session.SqlSession} agent that dynamically routes operations
 * across N target {@link SqlSessionFactory} beans based on a runtime routing key
 * resolved per {@link Activity} (for example, database-per-tenant multi-tenancy,
 * sharding, or domain-specific database separation).
 *
 * <p>By default, routing keys are resolved in the following order:</p>
 * <ol>
 *   <li>{@code @Hint(type = "transactional", value = "target: <key>")} or {@code "tenant: <key>"}</li>
 *   <li>{@code @Hint(type = "routing", value = "key: <key>")}</li>
 *   <li>{@link TenantContext#getCurrentTenant()}</li>
 * </ol>
 */
public class MultiDataSourceSqlSessionAgent extends AbstractSqlSessionProvider implements InitializableBean {

    private final String txAspectId;

    private Map<Object, String> targetSqlSessionFactoryBeanIds = new LinkedHashMap<>();

    private RoutingKeyResolver routingKeyResolver = AbstractSqlSessionProvider::resolveDefaultRoutingKey;

    private boolean lenientFallback = true;

    /**
     * Instantiates a new {@code MultiDataSourceSqlSessionAgent}.
     * @param txAspectId the ID of the aspect that manages {@link SqlSessionAdvice}
     */
    public MultiDataSourceSqlSessionAgent(String txAspectId) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        this.txAspectId = txAspectId;
    }

    /**
     * Returns the ID of the aspect that provides the {@link SqlSessionAdvice}.
     * @return the aspect ID
     */
    public String getTxAspectId() {
        return txAspectId;
    }

    /**
     * Returns an unmodifiable view of the mapping from routing keys to
     * {@link SqlSessionFactory} bean IDs.
     * @return the target SqlSessionFactory bean ID map
     */
    public Map<Object, String> getTargetSqlSessionFactoryBeanIds() {
        return Collections.unmodifiableMap(targetSqlSessionFactoryBeanIds);
    }

    /**
     * Sets the mapping from routing keys (e.g., tenant IDs) to
     * {@link SqlSessionFactory} bean IDs.
     * @param targetSqlSessionFactoryBeanIds the target bean ID map
     */
    public void setTargetSqlSessionFactoryBeanIds(@NonNull Map<?, String> targetSqlSessionFactoryBeanIds) {
        checkNotInitialized();
        Assert.notNull(targetSqlSessionFactoryBeanIds, "targetSqlSessionFactoryBeanIds must not be null");
        this.targetSqlSessionFactoryBeanIds = new LinkedHashMap<>(targetSqlSessionFactoryBeanIds);
    }

    /**
     * Registers a single routing key to {@link SqlSessionFactory} bean ID mapping.
     * @param key the routing key
     * @param sqlSessionFactoryBeanId the target SqlSessionFactory bean ID
     */
    public void addTargetSqlSessionFactory(@NonNull Object key, @NonNull String sqlSessionFactoryBeanId) {
        checkNotInitialized();
        Assert.notNull(key, "key must not be null");
        Assert.hasText(sqlSessionFactoryBeanId, "sqlSessionFactoryBeanId must not be null or empty");
        this.targetSqlSessionFactoryBeanIds.put(key, sqlSessionFactoryBeanId);
    }

    /**
     * Returns the configured {@link RoutingKeyResolver}.
     * @return the routing key resolver
     */
    public RoutingKeyResolver getRoutingKeyResolver() {
        return routingKeyResolver;
    }

    /**
     * Sets a custom {@link RoutingKeyResolver} to determine the target routing key
     * for each activity.
     * @param routingKeyResolver the routing key resolver
     */
    public void setRoutingKeyResolver(@NonNull RoutingKeyResolver routingKeyResolver) {
        checkNotInitialized();
        Assert.notNull(routingKeyResolver, "routingKeyResolver must not be null");
        this.routingKeyResolver = routingKeyResolver;
    }

    /**
     * Returns whether unmapped or null routing keys fall back to the default
     * {@link #getSqlSessionFactoryBeanId()}.
     * @return {@code true} if lenient fallback is enabled (default), {@code false} otherwise
     */
    public boolean isLenientFallback() {
        return lenientFallback;
    }

    /**
     * Sets whether to fall back to the default {@link #getSqlSessionFactoryBeanId()}
     * when the resolved routing key is {@code null} or not present in the target map.
     * @param lenientFallback {@code true} to allow fallback, {@code false} to throw
     */
    public void setLenientFallback(boolean lenientFallback) {
        checkNotInitialized();
        this.lenientFallback = lenientFallback;
    }

    /**
     * Retrieves the {@link SqlSessionAdvice} from the current activity context.
     * @return the SqlSessionAdvice found in the current activity
     */
    @Override
    @NonNull
    public SqlSessionAdvice getSqlSessionAdvice() {
        return resolveSqlSessionAdvice(txAspectId);
    }

    @Override
    public SqlSessionFactory getSqlSessionFactory() {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            SqlSessionAdvice advice = scope.findAdvice(txAspectId);
            if (advice != null) {
                return advice.getSqlSessionFactory();
            }
            return resolveFactoryForActivity(scope.getActivity());
        }
        if (hasCurrentActivity()) {
            Activity activity = getCurrentActivity();
            SqlSessionAdvice advice = activity.getAvailableAdvice(txAspectId);
            if (advice != null) {
                return advice.getSqlSessionFactory();
            }
            return resolveFactoryForActivity(activity);
        }
        return super.getSqlSessionFactory();
    }

    @Override
    public void initialize() {
        registerSqlSessionAdvice(txAspectId,
                this::resolveFactoryForActivity,
                isReadOnly(), null, null);
        setInitialized(true);
    }

    private @NonNull SqlSessionFactory resolveFactoryForActivity(@Nullable Activity activity) {
        Object routingKey = (activity != null ?
                routingKeyResolver.resolveRoutingKey(activity) :
                TenantContext.getCurrentTenant());
        return resolveTargetSqlSessionFactory(
                routingKey, targetSqlSessionFactoryBeanIds,
                getSqlSessionFactoryBeanId(), lenientFallback);
    }

}
