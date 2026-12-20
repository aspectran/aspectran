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

import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.mybatis.AbstractSqlSessionProvider;
import com.aspectran.mybatis.SqlSessionAdvice;
import com.aspectran.utils.Assert;
import org.apache.ibatis.session.SqlSession;
import org.jspecify.annotations.NonNull;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Advanced {@link SqlSession} agent that routes operations between primary
 * (read-write) and replica (read-only) aspects based on method name patterns.
 *
 * <p>This implementation allows for optimized database access by directing
 * read-only operations to a separate transactional context, which can be
 * configured against a read-replica {@link org.apache.ibatis.session.SqlSessionFactory}
 * via {@link #setReplicaSqlSessionFactoryBeanId(String)}, or across a pool of
 * read replicas with round-robin selection and failover via
 * {@link #setReplicaSqlSessionFactoryBeanIds(String...)}.</p>
 *
 * <p>Created: 2026. 4. 5.</p>
 */
public class RoutingSqlSessionAgent extends AbstractSqlSessionProvider implements InitializableBean {

    /** Method name patterns that are treated as read-only by default. */
    private static final String[] DEFAULT_READONLY_METHOD_PATTERNS = { "select*" };

    /** Method name patterns for management that do not require transactional advice. */
    private static final String[] MANAGEMENT_METHOD_PATTERNS = {
            "getMapper",
            "getConfiguration",
            "getConnection",
            "commit",
            "rollback",
            "close",
            "flushStatements",
            "clearCache"
    };

    private final String primaryAspectId;

    private final String replicaAspectId;

    private String replicaSqlSessionFactoryBeanId;

    private String[] replicaSqlSessionFactoryBeanIds;

    private boolean fallbackToPrimaryOnReplicaUnavailable = true;

    private String[] readOnlyMethodPatterns;

    private final AtomicInteger replicaCounter = new AtomicInteger(0);

    /**
     * Instantiates a new RoutingSqlSessionAgent.
     * @param primaryAspectId the ID for the primary aspect rule
     * @param replicaAspectId the ID for the replica aspect rule
     */
    public RoutingSqlSessionAgent(String primaryAspectId, String replicaAspectId) {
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
     * Returns the bean ID of the {@link org.apache.ibatis.session.SqlSessionFactory}
     * used for the replica aspect.
     * @return the replica SqlSessionFactory bean ID, or {@code null} to fall back
     *         to {@link #getSqlSessionFactoryBeanId()}
     */
    public String getReplicaSqlSessionFactoryBeanId() {
        return replicaSqlSessionFactoryBeanId;
    }

    /**
     * Sets the bean ID of the {@link org.apache.ibatis.session.SqlSessionFactory}
     * to use for the replica aspect.
     * @param replicaSqlSessionFactoryBeanId the replica SqlSessionFactory bean ID
     */
    public void setReplicaSqlSessionFactoryBeanId(String replicaSqlSessionFactoryBeanId) {
        checkNotInitialized();
        this.replicaSqlSessionFactoryBeanId = replicaSqlSessionFactoryBeanId;
    }

    /**
     * Returns the pool of replica {@link org.apache.ibatis.session.SqlSessionFactory}
     * bean IDs used for round-robin read load balancing.
     * @return the replica bean IDs, or {@code null}
     */
    public String[] getReplicaSqlSessionFactoryBeanIds() {
        return (replicaSqlSessionFactoryBeanIds != null ? replicaSqlSessionFactoryBeanIds.clone() : null);
    }

    /**
     * Sets multiple replica {@link org.apache.ibatis.session.SqlSessionFactory} bean IDs
     * for round-robin load balancing and failover.
     * @param replicaSqlSessionFactoryBeanIds the replica bean IDs
     */
    public void setReplicaSqlSessionFactoryBeanIds(String... replicaSqlSessionFactoryBeanIds) {
        checkNotInitialized();
        this.replicaSqlSessionFactoryBeanIds = (replicaSqlSessionFactoryBeanIds != null ?
                replicaSqlSessionFactoryBeanIds.clone() : null);
    }

    /**
     * Returns whether to fall back to the primary {@link org.apache.ibatis.session.SqlSessionFactory}
     * when all configured replicas are closed or unavailable.
     * @return {@code true} to fall back to primary (default), {@code false} otherwise
     */
    public boolean isFallbackToPrimaryOnReplicaUnavailable() {
        return fallbackToPrimaryOnReplicaUnavailable;
    }

    /**
     * Sets whether to fall back to the primary {@link org.apache.ibatis.session.SqlSessionFactory}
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

    /**
     * Retrieves the {@link SqlSessionAdvice} from the current activity context
     * for read or management operations, preferring an already-open primary advice
     * for read-your-own-writes consistency, followed by a replica advice.
     * @return the SqlSessionAdvice found in the current activity
     */
    @Override
    @NonNull
    public SqlSessionAdvice getSqlSessionAdvice() {
        return resolveRoutingSqlSessionAdvice(primaryAspectId, replicaAspectId, false);
    }

    /**
     * Retrieves the {@link SqlSessionAdvice} for transactional write operations,
     * preferring an unopened primary advice over an already-open replica advice.
     * @return the transactional SqlSessionAdvice
     */
    @Override
    @NonNull
    protected SqlSessionAdvice getTransactionalSqlSessionAdvice() {
        return resolveRoutingSqlSessionAdvice(primaryAspectId, replicaAspectId, true);
    }

    /**
     * Initializes the provider. If the aspects specified by {@code primaryAspectId}
     * or {@code replicaAspectId} are not already registered in the aspect rule registry,
     * this method automatically creates and registers them using the current configuration.
     */
    @Override
    public void initialize() {
        String[] readOnlyPatterns = (readOnlyMethodPatterns != null && readOnlyMethodPatterns.length > 0 ?
                readOnlyMethodPatterns : DEFAULT_READONLY_METHOD_PATTERNS);
        String[] excludePatterns = combinePatterns(readOnlyPatterns, MANAGEMENT_METHOD_PATTERNS);

        registerSqlSessionAdvice(primaryAspectId, getSqlSessionFactoryBeanId(),
                isReadOnly(), null, excludePatterns);

        if (replicaSqlSessionFactoryBeanIds != null && replicaSqlSessionFactoryBeanIds.length > 0) {
            String[] poolIds = replicaSqlSessionFactoryBeanIds.clone();
            registerSqlSessionAdvice(replicaAspectId,
                    activity -> resolveReplicaSqlSessionFactory(
                            getSqlSessionFactoryBeanId(), poolIds, replicaCounter,
                            fallbackToPrimaryOnReplicaUnavailable),
                    true, readOnlyPatterns, null);
        } else if (replicaSqlSessionFactoryBeanId != null && fallbackToPrimaryOnReplicaUnavailable) {
            String[] singlePool = new String[] { replicaSqlSessionFactoryBeanId };
            registerSqlSessionAdvice(replicaAspectId,
                    activity -> resolveReplicaSqlSessionFactory(
                            getSqlSessionFactoryBeanId(), singlePool, replicaCounter, true),
                    true, readOnlyPatterns, null);
        } else {
            String replicaFactoryBeanId = (replicaSqlSessionFactoryBeanId != null ?
                    replicaSqlSessionFactoryBeanId : getSqlSessionFactoryBeanId());
            registerSqlSessionAdvice(replicaAspectId, replicaFactoryBeanId,
                    true, readOnlyPatterns, null);
        }

        setInitialized(true);
    }

}
