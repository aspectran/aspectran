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
package com.aspectran.jpa;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.component.bean.NoSuchBeanException;
import com.aspectran.core.component.bean.NoUniqueBeanException;
import com.aspectran.jpa.routing.TenantContext;
import com.aspectran.jpa.tx.TransactionContext;
import com.aspectran.jpa.tx.TransactionContext.TransactionScope;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Base support class for JPA {@link EntityManager} agents.
 *
 * <p>This class manages the configuration for and access to a JPA
 * {@link EntityManager} and its corresponding {@link EntityManagerAdvice}
 * registered via Aspectran's AOP framework.</p>
 *
 * <p>Subclasses provide concrete logic for resolving the appropriate
 * transactional context, allowing for single-aspect transactions or
 * multi-aspect routing (e.g., primary and replica aspects).</p>
 *
 * <p>Created: 2025-04-24</p>
 */
public abstract class AbstractEntityManagerProvider extends AbstractEntityManagerAgent {

    private static final Logger logger = LoggerFactory.getLogger(AbstractEntityManagerProvider.class);

    /**
     * Method name patterns for JPA query creation that can be routed to a replica
     * when a read-only transactional hint is active.
     */
    protected static final String[] QUERY_METHOD_PATTERNS = {
            "createQuery*",
            "createNamedQuery*",
            "createNativeQuery*",
            "createNamedStoredProcedureQuery*",
            "createStoredProcedureQuery*"
    };

    /** Method name patterns for management that do not require transactional advice. */
    protected static final String[] MANAGEMENT_METHOD_PATTERNS = {
            "getCriteria*",
            "getCache*Mode",
            "getEntityGraph*",
            "getEntityManagerFactory",
            "getMetamodel",
            "getTransaction",
            "getDelegate",
            "getProperties",
            "getFlushMode",
            "set*",
            "is*",
            "close",
            "flush",
            "clear",
            "detach",
            "contains",
            "unwrap",
            "createEntityGraph"
    };

    private String entityManagerFactoryBeanId;

    private String targetBeanId;

    private boolean readOnly;

    private boolean initialized;

    /**
     * Returns the bean ID of the {@link jakarta.persistence.EntityManagerFactory}
     * associated with this provider.
     * @return the bean ID of the EntityManagerFactory
     */
    public String getEntityManagerFactoryBeanId() {
        return entityManagerFactoryBeanId;
    }

    /**
     * Sets the bean ID of the {@link jakarta.persistence.EntityManagerFactory}
     * to use for the advice.
     * @param entityManagerFactoryBeanId the bean ID of the EntityManagerFactory
     */
    public void setEntityManagerFactoryBeanId(String entityManagerFactoryBeanId) {
        checkNotInitialized();
        this.entityManagerFactoryBeanId = entityManagerFactoryBeanId;
    }

    /**
     * Returns the ID of the target bean to which the EntityManager advice will be applied.
     * @return the target bean ID
     */
    public String getTargetBeanId() {
        return targetBeanId;
    }

    /**
     * Sets the ID of the target bean to which the EntityManager advice will be applied.
     * @param targetBeanId the target bean ID
     */
    public void setTargetBeanId(String targetBeanId) {
        checkNotInitialized();
        this.targetBeanId = targetBeanId;
    }

    /**
     * Returns the target bean class to which the EntityManager advice will be applied.
     * @return the target bean class
     */
    public Class<?> getTargetBeanClass() {
        return ClassUtils.getUserClass(getClass());
    }

    /**
     * Returns whether read-only mode is enabled for the advice.
     * @return {@code true} if read-only mode is enabled, {@code false} otherwise
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Sets whether to enable read-only mode for the advice.
     * @param readOnly {@code true} to enable read-only mode, {@code false} otherwise
     */
    public void setReadOnly(boolean readOnly) {
        checkNotInitialized();
        this.readOnly = readOnly;
    }

    /**
     * Returns the current EntityManager bound to this advisor/context.
     * @return the active EntityManager
     */
    @Override
    public EntityManager getEntityManager() {
        return getEntityManagerAdvice().getEntityManager();
    }

    /**
     * Returns the {@link jakarta.persistence.EntityManagerFactory} associated
     * with this provider.
     * @return the EntityManagerFactory
     */
    @Override
    public EntityManagerFactory getEntityManagerFactory() {
        try {
            return getBeanRegistry().getBean(EntityManagerFactory.class, entityManagerFactoryBeanId);
        } catch (NoSuchBeanException e) {
            StringBuilder msg = new StringBuilder();
            msg.append("Failed to resolve EntityManagerFactory");
            if (targetBeanId != null) {
                msg.append(" on bean '").append(targetBeanId).append("'");
            }
            if (entityManagerFactoryBeanId != null) {
                msg.append(" with bean id '").append(entityManagerFactoryBeanId).append("'");
            } else {
                msg.append("; No EntityManagerFactory bean found");
            }
            throw new IllegalStateException(msg.toString(), e);
        } catch (NoUniqueBeanException e) {
            throw new IllegalStateException("Failed to resolve EntityManagerFactory" +
                    "; No unique EntityManagerFactory bean found. If multiple EntityManagerFactory beans are defined, " +
                    "please specify an entityManagerFactoryBeanId", e);
        }
    }

    /**
     * Resolves the {@link EntityManagerAdvice} for a single transactional aspect ID.
     * @param txAspectId the aspect ID
     * @return the resolved {@link EntityManagerAdvice}
     */
    @NonNull
    protected EntityManagerAdvice resolveEntityManagerAdvice(@NonNull String txAspectId) {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            if (scope.getActivity() != null) {
                checkTransactional(scope.getActivity());
            }
            return scope.getOrCreateAdvice(txAspectId);
        }
        Activity currentActivity = getAvailableActivity();
        checkTransactional(currentActivity);
        EntityManagerAdvice entityManagerAdvice = currentActivity.getAvailableAdvice(txAspectId);
        if (entityManagerAdvice == null) {
            if (getAspectRuleRegistry().getAspectRule(txAspectId) == null) {
                throw new IllegalArgumentException("Aspect '" + txAspectId +
                        "' handling EntityManagerAdvice is not registered");
            }
            throw new IllegalStateException("No transactional context found for the current activity; " +
                    "ensure the activity is advised by aspect '" + txAspectId + "'");
        }
        return trackAndReturn(currentActivity, entityManagerAdvice);
    }

    /**
     * Resolves the {@link EntityManagerAdvice} for primary/replica routing.
     * <p>When {@code primaryPreferred} is {@code false} (read or management operations),
     * an already-open primary advice is reused, followed by a replica advice when a
     * read-only transactional hint is active or the replica advice is already open.
     * When {@code primaryPreferred} is {@code true} (transactional/write operations),
     * an unopened primary advice takes precedence over an already-open replica advice
     * unless a read-only transactional hint is active.</p>
     * @param primaryAspectId the primary aspect ID
     * @param replicaAspectId the replica aspect ID
     * @param primaryPreferred whether primary advice should be preferred over an already-open replica
     * @return the resolved {@link EntityManagerAdvice}
     */
    @NonNull
    protected EntityManagerAdvice resolveRoutingEntityManagerAdvice(
            @NonNull String primaryAspectId, @NonNull String replicaAspectId, boolean primaryPreferred) {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            Activity scopeActivity = scope.getActivity();
            if (scopeActivity != null) {
                checkTransactional(scopeActivity);
            }
            EntityManagerAdvice primaryAdvice = scope.findAdvice(primaryAspectId);
            if (primaryAdvice != null && primaryAdvice.isOpen()) {
                return primaryAdvice;
            }
            boolean readOnlyMode = scope.isReadOnly() || (scopeActivity != null && isReadOnlyHint(scopeActivity));
            if (readOnlyMode && TransactionContext.hasAdviceFactory(scope.getActivityContext(), replicaAspectId)) {
                return scope.getOrCreateAdvice(replicaAspectId);
            }
            EntityManagerAdvice replicaAdvice = scope.findAdvice(replicaAspectId);
            if (!primaryPreferred && replicaAdvice != null && replicaAdvice.isOpen()) {
                return replicaAdvice;
            }
            if (TransactionContext.hasAdviceFactory(scope.getActivityContext(), primaryAspectId)) {
                return scope.getOrCreateAdvice(primaryAspectId);
            }
            if (TransactionContext.hasAdviceFactory(scope.getActivityContext(), replicaAspectId)) {
                return scope.getOrCreateAdvice(replicaAspectId);
            }
            throw new IllegalStateException("No transactional context found for the current activity; " +
                    "ensure the activity is advised by aspect '" + primaryAspectId + "' or '" + replicaAspectId + "'");
        }

        Activity currentActivity = getAvailableActivity();
        checkTransactional(currentActivity);

        EntityManagerAdvice primaryAdvice = currentActivity.getAvailableAdvice(primaryAspectId);
        if (primaryAdvice != null && primaryAdvice.isOpen()) {
            return trackAndReturn(currentActivity, primaryAdvice);
        }

        EntityManagerAdvice replicaAdvice = currentActivity.getAvailableAdvice(replicaAspectId);
        if (isReadOnlyHint(currentActivity) && replicaAdvice != null) {
            return trackAndReturn(currentActivity, replicaAdvice);
        }

        if (!primaryPreferred && replicaAdvice != null && replicaAdvice.isOpen()) {
            return trackAndReturn(currentActivity, replicaAdvice);
        }

        if (primaryAdvice != null) {
            return trackAndReturn(currentActivity, primaryAdvice);
        }

        if (replicaAdvice != null) {
            return trackAndReturn(currentActivity, replicaAdvice);
        }

        throw new IllegalStateException("No transactional context found for the current activity; " +
                "ensure the activity is advised by aspect '" + primaryAspectId + "' or '" + replicaAspectId + "'");
    }

    /**
     * Returns whether a read-only {@code transactional} hint is active in the given activity.
     * @param activity the current activity
     * @return {@code true} if {@code @Hint(type = "transactional", value = "readOnly: true")}
     *         is active, {@code false} otherwise
     */
    protected boolean isReadOnlyHint(@NonNull Activity activity) {
        HintParameters hint = activity.peekHint("transactional");
        return (hint != null && hint.getBoolean("readOnly", false));
    }

    @NonNull
    private EntityManagerAdvice trackAndReturn(@NonNull Activity activity, @NonNull EntityManagerAdvice advice) {
        TransactionContext.trackAdviceIfAbsent(activity, advice);
        return advice;
    }

    /**
     * Registers an {@link EntityManagerAdvice} aspect if not already present in the registry,
     * and always registers transaction support for {@code @Transactional} and
     * {@code JpaTransactionTemplate}.
     * @param txAspectId the aspect ID
     * @param factoryBeanId the {@link EntityManagerFactory} bean ID
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerEntityManagerAdvice(
            @NonNull String txAspectId,
            String factoryBeanId,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        EntityManagerAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
        register.setEntityManagerFactoryBeanId(factoryBeanId);
        registerAspectOrSupport(register, txAspectId);
    }

    /**
     * Registers an {@link EntityManagerAdvice} aspect using a dynamic per-activity
     * {@link EntityManagerFactory} resolver if not already present in the registry,
     * and always registers transaction support for {@code @Transactional} and
     * {@code JpaTransactionTemplate}.
     * @param txAspectId the aspect ID
     * @param factoryResolver dynamic resolver function for the target {@link EntityManagerFactory}
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerEntityManagerAdvice(
            @NonNull String txAspectId,
            @NonNull Function<Activity, EntityManagerFactory> factoryResolver,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        EntityManagerAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
        register.setEntityManagerFactoryResolver(factoryResolver);
        registerAspectOrSupport(register, txAspectId);
    }

    @NonNull
    private EntityManagerAdviceRegister createRegister(
            String txAspectId,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        EntityManagerAdviceRegister register = new EntityManagerAdviceRegister(getActivityContext());
        register.setTxAspectId(txAspectId);
        register.setTargetBeanId(targetBeanId);
        register.setTargetBeanClass(getTargetBeanClass());
        register.setReadOnly(readOnly);
        register.setIncludeMethodNamePatterns(includePatterns);
        register.setExcludeMethodNamePatterns(excludePatterns);
        return register;
    }

    private void registerAspectOrSupport(@NonNull EntityManagerAdviceRegister register, @NonNull String txAspectId) {
        if (!getAspectRuleRegistry().contains(txAspectId)) {
            register.register();
        } else {
            register.registerTransactionSupport();
        }
    }

    /**
     * Resolves an available replica {@link EntityManagerFactory} using round-robin
     * selection across {@code replicaFactoryBeanIds}, optionally falling back to
     * {@code primaryFactoryBeanId} when no open replica factory is available.
     * @param primaryFactoryBeanId the primary {@link EntityManagerFactory} bean ID
     * @param replicaFactoryBeanIds candidate replica {@link EntityManagerFactory} bean IDs
     * @param roundRobinCounter counter used for round-robin selection
     * @param fallbackToPrimary whether to fall back to the primary factory if replicas are unavailable
     * @return the resolved {@link EntityManagerFactory}
     */
    protected EntityManagerFactory resolveReplicaEntityManagerFactory(
            @Nullable String primaryFactoryBeanId,
            String @NonNull [] replicaFactoryBeanIds,
            @NonNull AtomicInteger roundRobinCounter,
            boolean fallbackToPrimary) {
        int count = replicaFactoryBeanIds.length;
        int startIndex = (count > 1 ? (roundRobinCounter.getAndIncrement() & Integer.MAX_VALUE) % count : 0);
        for (int i = 0; i < count; i++) {
            String candidateId = replicaFactoryBeanIds[(startIndex + i) % count];
            try {
                EntityManagerFactory emf = getBeanRegistry().getBean(EntityManagerFactory.class, candidateId);
                if (emf != null && emf.isOpen()) {
                    return emf;
                }
                if (logger.isWarnEnabled()) {
                    logger.warn("Replica EntityManagerFactory '{}' is closed or unavailable", candidateId);
                }
            } catch (Exception e) {
                if (logger.isWarnEnabled()) {
                    logger.warn("Failed to resolve replica EntityManagerFactory '{}': {}", candidateId, e.getMessage());
                }
            }
        }
        if (fallbackToPrimary) {
            if (logger.isWarnEnabled()) {
                logger.warn("All configured replica EntityManagerFactories are unavailable; falling back to primary '{}'",
                        primaryFactoryBeanId);
            }
            return getBeanRegistry().getBean(EntityManagerFactory.class, primaryFactoryBeanId);
        }
        throw new IllegalStateException("No available replica EntityManagerFactory found");
    }

    /**
     * Resolves a routing key using standard hints ({@code transactional.target},
     * {@code transactional.tenant}, {@code routing.key}) or {@link TenantContext}.
     * @param activity the current activity
     * @return the resolved routing key, or {@code null}
     */
    @Nullable
    protected static Object resolveDefaultRoutingKey(@NonNull Activity activity) {
        HintParameters txHint = activity.peekHint("transactional");
        if (txHint != null) {
            String target = txHint.getString("target");
            if (target != null && !target.isEmpty()) {
                return target;
            }
            String tenant = txHint.getString("tenant");
            if (tenant != null && !tenant.isEmpty()) {
                return tenant;
            }
        }
        HintParameters routingHint = activity.peekHint("routing");
        if (routingHint != null) {
            String key = routingHint.getString("key");
            if (key != null && !key.isEmpty()) {
                return key;
            }
        }
        return TenantContext.getCurrentTenant();
    }

    /**
     * Resolves a target {@link EntityManagerFactory} from {@code targetFactoryBeanIds}
     * by routing key, falling back to {@code defaultFactoryBeanId} when lenient fallback is enabled.
     * @param routingKey the resolved routing key (may be {@code null})
     * @param targetFactoryBeanIds map of routing keys to {@link EntityManagerFactory} bean IDs
     * @param defaultFactoryBeanId the fallback {@link EntityManagerFactory} bean ID
     * @param lenientFallback whether to fall back to the default factory when the key is missing or unmapped
     * @return the resolved {@link EntityManagerFactory}
     */
    protected EntityManagerFactory resolveTargetEntityManagerFactory(
            @Nullable Object routingKey,
            @NonNull Map<?, String> targetFactoryBeanIds,
            @Nullable String defaultFactoryBeanId,
            boolean lenientFallback) {
        Assert.notNull(targetFactoryBeanIds, "targetFactoryBeanIds must not be null");
        String targetBeanId = (routingKey != null ? targetFactoryBeanIds.get(routingKey) : null);
        if (targetBeanId != null) {
            return getBeanRegistry().getBean(EntityManagerFactory.class, targetBeanId);
        }
        if (lenientFallback) {
            return getBeanRegistry().getBean(EntityManagerFactory.class, defaultFactoryBeanId);
        }
        throw new IllegalStateException("Cannot resolve EntityManagerFactory for routing key '" + routingKey + "'");
    }

    /**
     * Combines two method name pattern arrays into a single array.
     * @param first the first pattern array
     * @param second the second pattern array
     * @return the combined array
     */
    protected static String @NonNull [] combinePatterns(String @NonNull [] first, String @NonNull [] second) {
        String[] combined = new String[first.length + second.length];
        System.arraycopy(first, 0, combined, 0, first.length);
        System.arraycopy(second, 0, combined, first.length, second.length);
        return combined;
    }

    /**
     * Ensures that the provider is operating within a transactional context.
     * @param activity the current activity
     * @throws IllegalStateException if called during a non-transactional proxy-mode activity
     */
    protected void checkTransactional(@NonNull Activity activity) {
        if (activity.getMode() == Activity.Mode.PROXY) {
            throw new IllegalStateException("Cannot be executed on a non-transactional activity;" +
                    " needs to be wrapped in an instant activity.");
        }
    }

    /**
     * Sets whether this provider has been initialized.
     * @param initialized true if initialized, false otherwise
     */
    protected void setInitialized(boolean initialized) {
        this.initialized = initialized;
    }

    /**
     * Checks if this provider has not been initialized.
     * @throws IllegalStateException if the provider has already been initialized
     */
    protected void checkNotInitialized() {
        if (initialized) {
            throw new IllegalStateException(getClass().getSimpleName() +
                    " has already been initialized and cannot be modified");
        }
    }

}
