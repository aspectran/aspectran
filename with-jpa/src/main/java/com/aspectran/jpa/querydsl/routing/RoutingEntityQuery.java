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
package com.aspectran.jpa.querydsl.routing;

import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.jpa.EntityManagerAdvice;
import com.aspectran.jpa.querydsl.AbstractEntityQuery;
import com.aspectran.utils.Assert;
import com.querydsl.jpa.JPQLQueryFactory;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.NonNull;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Advanced {@link EntityManager} and {@link JPQLQueryFactory} (Querydsl) agent
 * that routes operations between primary and replica aspects based on the
 * method name patterns.
 *
 * <p>This implementation includes Querydsl-specific method patterns (select*, from*, query*)
 * in its default read-only routing configuration.</p>
 *
 * <p>Created: 2026. 4. 5.</p>
 */
public class RoutingEntityQuery extends AbstractEntityQuery implements InitializableBean {

    /** Method name patterns that are treated as read-only by default. */
    private static final String[] DEFAULT_READONLY_METHOD_PATTERNS = {
            "find*",
            "getReference*",
            "select*",
            "from*",
            "query*"
    };

    private final String primaryAspectId;

    private final String replicaAspectId;

    private String replicaEntityManagerFactoryBeanId;

    private String[] replicaEntityManagerFactoryBeanIds;

    private boolean fallbackToPrimaryOnReplicaUnavailable = true;

    private final AtomicInteger replicaCounter = new AtomicInteger();

    private String[] readOnlyMethodPatterns;

    /**
     * Instantiates a new RoutingEntityQuery.
     * @param primaryAspectId the ID for the primary aspect rule
     * @param replicaAspectId the ID for the replica aspect rule
     */
    public RoutingEntityQuery(String primaryAspectId, String replicaAspectId) {
        Assert.notNull(primaryAspectId, "primaryAspectId must not be null");
        Assert.notNull(replicaAspectId, "replicaAspectId must not be null");
        this.primaryAspectId = primaryAspectId;
        this.replicaAspectId = replicaAspectId;
    }

    /**
     * Returns the ID for the primary aspect rule.
     * @return the primary aspect ID
     */
    public String getPrimaryAspectId() {
        return primaryAspectId;
    }

    /**
     * Returns the ID for the replica aspect rule.
     * @return the replica aspect ID
     */
    public String getReplicaAspectId() {
        return replicaAspectId;
    }

    /**
     * Returns the bean ID of the {@link jakarta.persistence.EntityManagerFactory}
     * used for the replica aspect.
     * @return the replica EntityManagerFactory bean ID, or {@code null} to fall back
     *         to {@link #getEntityManagerFactoryBeanId()}
     */
    public String getReplicaEntityManagerFactoryBeanId() {
        return replicaEntityManagerFactoryBeanId;
    }

    /**
     * Sets the bean ID of the {@link jakarta.persistence.EntityManagerFactory}
     * to use for the replica aspect.
     * @param replicaEntityManagerFactoryBeanId the replica EntityManagerFactory bean ID
     */
    public void setReplicaEntityManagerFactoryBeanId(String replicaEntityManagerFactoryBeanId) {
        checkNotInitialized();
        this.replicaEntityManagerFactoryBeanId = replicaEntityManagerFactoryBeanId;
    }

    /**
     * Returns the pool of replica {@link jakarta.persistence.EntityManagerFactory} bean IDs
     * used for round-robin read load balancing.
     * @return the replica bean IDs, or {@code null}
     */
    public String[] getReplicaEntityManagerFactoryBeanIds() {
        return (replicaEntityManagerFactoryBeanIds != null ? replicaEntityManagerFactoryBeanIds.clone() : null);
    }

    /**
     * Sets multiple replica {@link jakarta.persistence.EntityManagerFactory} bean IDs
     * for round-robin load balancing and failover.
     * @param replicaEntityManagerFactoryBeanIds the replica bean IDs
     */
    public void setReplicaEntityManagerFactoryBeanIds(String... replicaEntityManagerFactoryBeanIds) {
        checkNotInitialized();
        this.replicaEntityManagerFactoryBeanIds = (replicaEntityManagerFactoryBeanIds != null ?
                replicaEntityManagerFactoryBeanIds.clone() : null);
    }

    /**
     * Returns whether to fall back to the primary {@link jakarta.persistence.EntityManagerFactory}
     * when all configured replicas are closed or unavailable.
     * @return {@code true} to fall back to primary (default), {@code false} otherwise
     */
    public boolean isFallbackToPrimaryOnReplicaUnavailable() {
        return fallbackToPrimaryOnReplicaUnavailable;
    }

    /**
     * Sets whether to fall back to the primary {@link jakarta.persistence.EntityManagerFactory}
     * when all configured replicas are closed or unavailable.
     * @param fallbackToPrimaryOnReplicaUnavailable {@code true} to fall back to primary
     */
    public void setFallbackToPrimaryOnReplicaUnavailable(boolean fallbackToPrimaryOnReplicaUnavailable) {
        checkNotInitialized();
        this.fallbackToPrimaryOnReplicaUnavailable = fallbackToPrimaryOnReplicaUnavailable;
    }

    /**
     * Returns the method name patterns routed to the replica aspect.
     * @return the read-only method name patterns, or {@code null} if using defaults
     */
    public String[] getReadOnlyMethodPatterns() {
        return (readOnlyMethodPatterns != null ? readOnlyMethodPatterns.clone() : null);
    }

    /**
     * Sets custom method name patterns to route to the replica aspect.
     * @param readOnlyMethodPatterns the read-only method name patterns
     */
    public void setReadOnlyMethodPatterns(String... readOnlyMethodPatterns) {
        checkNotInitialized();
        this.readOnlyMethodPatterns = (readOnlyMethodPatterns != null ? readOnlyMethodPatterns.clone() : null);
    }

    @Override
    @NonNull
    public EntityManagerAdvice getEntityManagerAdvice() {
        return resolveRoutingEntityManagerAdvice(primaryAspectId, replicaAspectId, false);
    }

    @Override
    protected EntityManagerAdvice getTransactionalEntityManagerAdvice() {
        return resolveRoutingEntityManagerAdvice(primaryAspectId, replicaAspectId, true);
    }

    @Override
    public void initialize() {
        String[] readOnlyPatterns = (readOnlyMethodPatterns != null && readOnlyMethodPatterns.length > 0 ?
                readOnlyMethodPatterns : DEFAULT_READONLY_METHOD_PATTERNS);
        String[] excludePatterns = combinePatterns(readOnlyPatterns, MANAGEMENT_METHOD_PATTERNS);

        registerEntityManagerAdvice(primaryAspectId, getEntityManagerFactoryBeanId(),
                isReadOnly(), null, excludePatterns);

        String[] replicaIncludePatterns = combinePatterns(readOnlyPatterns, QUERY_METHOD_PATTERNS);
        if (replicaEntityManagerFactoryBeanIds != null && replicaEntityManagerFactoryBeanIds.length > 0) {
            String[] poolIds = replicaEntityManagerFactoryBeanIds.clone();
            registerEntityManagerAdvice(replicaAspectId,
                    activity -> resolveReplicaEntityManagerFactory(
                            getEntityManagerFactoryBeanId(), poolIds, replicaCounter,
                            fallbackToPrimaryOnReplicaUnavailable),
                    true, replicaIncludePatterns, null);
        } else if (replicaEntityManagerFactoryBeanId != null && fallbackToPrimaryOnReplicaUnavailable) {
            String[] singlePool = new String[] { replicaEntityManagerFactoryBeanId };
            registerEntityManagerAdvice(replicaAspectId,
                    activity -> resolveReplicaEntityManagerFactory(
                            getEntityManagerFactoryBeanId(), singlePool, replicaCounter, true),
                    true, replicaIncludePatterns, null);
        } else {
            String replicaFactoryBeanId = (replicaEntityManagerFactoryBeanId != null ?
                    replicaEntityManagerFactoryBeanId : getEntityManagerFactoryBeanId());
            registerEntityManagerAdvice(replicaAspectId, replicaFactoryBeanId,
                    true, replicaIncludePatterns, null);
        }

        setInitialized(true);
    }

}
