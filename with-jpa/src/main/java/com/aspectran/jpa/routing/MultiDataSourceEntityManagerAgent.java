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
package com.aspectran.jpa.routing;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.jpa.AbstractEntityManagerProvider;
import com.aspectran.jpa.EntityManagerAdvice;
import com.aspectran.jpa.tx.TransactionContext;
import com.aspectran.jpa.tx.TransactionContext.TransactionScope;
import com.aspectran.utils.Assert;
import jakarta.persistence.EntityManagerFactory;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link jakarta.persistence.EntityManager} agent that dynamically routes operations
 * across N target {@link EntityManagerFactory} beans based on a runtime routing key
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
public class MultiDataSourceEntityManagerAgent extends AbstractEntityManagerProvider implements InitializableBean {

    private final String txAspectId;

    private Map<Object, String> targetEntityManagerFactoryBeanIds = new LinkedHashMap<>();

    private RoutingKeyResolver routingKeyResolver = AbstractEntityManagerProvider::resolveDefaultRoutingKey;

    private boolean lenientFallback = true;

    /**
     * Instantiates a new {@code MultiDataSourceEntityManagerAgent}.
     * @param txAspectId the ID of the aspect that manages {@link EntityManagerAdvice}
     */
    public MultiDataSourceEntityManagerAgent(String txAspectId) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        this.txAspectId = txAspectId;
    }

    /**
     * Returns the ID of the aspect that provides the {@link EntityManagerAdvice}.
     * @return the aspect ID
     */
    public String getTxAspectId() {
        return txAspectId;
    }

    /**
     * Returns an unmodifiable view of the mapping from routing keys to
     * {@link EntityManagerFactory} bean IDs.
     * @return the target EntityManagerFactory bean ID map
     */
    public Map<Object, String> getTargetEntityManagerFactoryBeanIds() {
        return Collections.unmodifiableMap(targetEntityManagerFactoryBeanIds);
    }

    /**
     * Sets the mapping from routing keys (e.g., tenant IDs) to
     * {@link EntityManagerFactory} bean IDs.
     * @param targetEntityManagerFactoryBeanIds the target bean ID map
     */
    public void setTargetEntityManagerFactoryBeanIds(@NonNull Map<?, String> targetEntityManagerFactoryBeanIds) {
        checkNotInitialized();
        Assert.notNull(targetEntityManagerFactoryBeanIds, "targetEntityManagerFactoryBeanIds must not be null");
        this.targetEntityManagerFactoryBeanIds = new LinkedHashMap<>(targetEntityManagerFactoryBeanIds);
    }

    /**
     * Registers a single routing key to {@link EntityManagerFactory} bean ID mapping.
     * @param key the routing key
     * @param entityManagerFactoryBeanId the target EntityManagerFactory bean ID
     */
    public void addTargetEntityManagerFactory(@NonNull Object key, @NonNull String entityManagerFactoryBeanId) {
        checkNotInitialized();
        Assert.notNull(key, "key must not be null");
        Assert.hasText(entityManagerFactoryBeanId, "entityManagerFactoryBeanId must not be null or empty");
        this.targetEntityManagerFactoryBeanIds.put(key, entityManagerFactoryBeanId);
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
     * {@link #getEntityManagerFactoryBeanId()}.
     * @return {@code true} if lenient fallback is enabled (default), {@code false} otherwise
     */
    public boolean isLenientFallback() {
        return lenientFallback;
    }

    /**
     * Sets whether to fall back to the default {@link #getEntityManagerFactoryBeanId()}
     * when the resolved routing key is {@code null} or not present in the target map.
     * @param lenientFallback {@code true} to allow fallback, {@code false} to throw
     */
    public void setLenientFallback(boolean lenientFallback) {
        checkNotInitialized();
        this.lenientFallback = lenientFallback;
    }

    @Override
    @NonNull
    public EntityManagerAdvice getEntityManagerAdvice() {
        return resolveEntityManagerAdvice(txAspectId);
    }

    @Override
    public EntityManagerFactory getEntityManagerFactory() {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            EntityManagerAdvice advice = scope.findAdvice(txAspectId);
            if (advice != null) {
                return advice.getEntityManagerFactory();
            }
            return resolveFactoryForActivity(scope.getActivity());
        }
        if (hasCurrentActivity()) {
            Activity activity = getCurrentActivity();
            EntityManagerAdvice advice = activity.getAvailableAdvice(txAspectId);
            if (advice != null) {
                return advice.getEntityManagerFactory();
            }
            return resolveFactoryForActivity(activity);
        }
        return super.getEntityManagerFactory();
    }

    @Override
    public void initialize() {
        registerEntityManagerAdvice(txAspectId,
                this::resolveFactoryForActivity,
                isReadOnly(), null, null);
        setInitialized(true);
    }

    private EntityManagerFactory resolveFactoryForActivity(@Nullable Activity activity) {
        Object routingKey = (activity != null ?
                routingKeyResolver.resolveRoutingKey(activity) :
                TenantContext.getCurrentTenant());
        return resolveTargetEntityManagerFactory(
                routingKey, targetEntityManagerFactoryBeanIds,
                getEntityManagerFactoryBeanId(), lenientFallback);
    }

}
