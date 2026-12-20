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
import com.aspectran.utils.ClassUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.jspecify.annotations.NonNull;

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
        return entityManagerAdvice;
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
    protected EntityManagerAdvice resolveRoutingEntityManagerAdvice(@NonNull String primaryAspectId,
                                                                    @NonNull String replicaAspectId,
                                                                    boolean primaryPreferred) {
        Activity currentActivity = getAvailableActivity();
        checkTransactional(currentActivity);

        EntityManagerAdvice primaryAdvice = currentActivity.getAvailableAdvice(primaryAspectId);
        if (primaryAdvice != null && primaryAdvice.isOpen()) {
            return primaryAdvice;
        }

        EntityManagerAdvice replicaAdvice = currentActivity.getAvailableAdvice(replicaAspectId);
        if (isReadOnlyHint(currentActivity) && replicaAdvice != null) {
            return replicaAdvice;
        }

        if (!primaryPreferred && replicaAdvice != null && replicaAdvice.isOpen()) {
            return replicaAdvice;
        }

        if (primaryAdvice != null) {
            return primaryAdvice;
        }

        if (replicaAdvice != null) {
            return replicaAdvice;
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

    /**
     * Registers an {@link EntityManagerAdvice} aspect if not already present in the registry.
     * @param txAspectId the aspect ID
     * @param factoryBeanId the {@link EntityManagerFactory} bean ID
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerEntityManagerAdvice(@NonNull String txAspectId,
                                               String factoryBeanId,
                                               boolean readOnly,
                                               String[] includePatterns,
                                               String[] excludePatterns) {
        if (!getAspectRuleRegistry().contains(txAspectId)) {
            EntityManagerAdviceRegister register = new EntityManagerAdviceRegister(getActivityContext());
            register.setTxAspectId(txAspectId);
            register.setEntityManagerFactoryBeanId(factoryBeanId);
            register.setTargetBeanId(targetBeanId);
            register.setTargetBeanClass(getTargetBeanClass());
            register.setReadOnly(readOnly);
            register.setIncludeMethodNamePatterns(includePatterns);
            register.setExcludeMethodNamePatterns(excludePatterns);
            register.register();
        }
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
