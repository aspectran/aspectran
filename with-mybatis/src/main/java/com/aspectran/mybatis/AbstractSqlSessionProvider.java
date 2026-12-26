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

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.component.bean.NoSuchBeanException;
import com.aspectran.core.component.bean.NoUniqueBeanException;
import com.aspectran.mybatis.routing.TenantContext;
import com.aspectran.mybatis.tx.TransactionContext;
import com.aspectran.mybatis.tx.TransactionContext.TransactionScope;
import com.aspectran.utils.ClassUtils;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Base support class for MyBatis {@link SqlSession} agents.
 *
 * <p>This class manages the configuration for and access to a MyBatis
 * {@link SqlSession} and its corresponding {@link SqlSessionAdvice}
 * registered via Aspectran's AOP framework.</p>
 *
 * <p>Subclasses provide concrete logic for resolving the appropriate
 * transactional context, allowing for single-aspect transactions or
 * multi-aspect routing (e.g., read-write and read-only aspects).</p>
 *
 * <p>Created: 2025-04-23</p>
 */
public abstract class AbstractSqlSessionProvider extends AbstractSqlSessionAgent {

    private static final Logger logger = LoggerFactory.getLogger(AbstractSqlSessionProvider.class);

    private String sqlSessionFactoryBeanId;

    private String targetBeanId;

    private ExecutorType executorType;

    private TransactionIsolationLevel isolationLevel;

    private boolean autoCommit;

    private boolean readOnly;

    private boolean readOnlyRollbackOnClose;

    private int timeoutSeconds = -1;

    private boolean initialized;

    /**
     * Returns the bean ID of the {@link SqlSessionFactory} associated with this provider.
     * @return the bean ID of the SqlSessionFactory
     */
    public String getSqlSessionFactoryBeanId() {
        return sqlSessionFactoryBeanId;
    }

    /**
     * Sets the bean ID of the {@link SqlSessionFactory} to use for the advice.
     * @param sqlSessionFactoryBeanId the bean ID of the SqlSessionFactory
     */
    public void setSqlSessionFactoryBeanId(String sqlSessionFactoryBeanId) {
        checkNotInitialized();
        this.sqlSessionFactoryBeanId = sqlSessionFactoryBeanId;
    }

    /**
     * Returns the ID of the target bean to which the SqlSession advice will be applied.
     * @return the target bean ID
     */
    public String getTargetBeanId() {
        return targetBeanId;
    }

    /**
     * Sets the ID of the target bean to which the SqlSession advice will be applied.
     * @param targetBeanId the target bean ID
     */
    public void setTargetBeanId(String targetBeanId) {
        checkNotInitialized();
        this.targetBeanId = targetBeanId;
    }

    /**
     * Returns the target bean class to which the SqlSession advice will be applied.
     * @return the target bean class
     */
    public Class<?> getTargetBeanClass() {
        return ClassUtils.getUserClass(getClass());
    }

    /**
     * Returns the default {@link ExecutorType} for the advice.
     * @return the executor type
     */
    public ExecutorType getExecutorType() {
        return executorType;
    }

    /**
     * Sets the default {@link ExecutorType} for the advice.
     * @param executorType the executor type
     */
    public void setExecutorType(ExecutorType executorType) {
        checkNotInitialized();
        this.executorType = executorType;
    }

    /**
     * Sets the default {@link ExecutorType} by name (for example, {@code "SIMPLE"},
     * {@code "REUSE"}, or {@code "BATCH"}).
     * @param executorType the executor type name
     */
    public void setExecutorType(String executorType) {
        checkNotInitialized();
        if (executorType != null) {
            setExecutorType(ExecutorType.valueOf(executorType.trim().toUpperCase(Locale.ROOT)));
        }
    }

    /**
     * Sets the default {@link ExecutorType} for the advice.
     * <p>Supported executor types are:</p>
     * <ul>
     *   <li>{@code SIMPLE} - This executor type does nothing special. It creates a new
     *       PreparedStatement for each execution.</li>
     *   <li>{@code REUSE} - This executor type reuses PreparedStatements.</li>
     *   <li>{@code BATCH} - This executor type batches all update statements and
     *       reuses PreparedStatements. It is suitable for executing a large number
     *       of update statements in a single batch.</li>
     * </ul>
     * @param executorType the executor type name
     */
    public void setExecutorTypeAsString(String executorType) {
        setExecutorType(executorType);
    }

    /**
     * Returns the transaction isolation level for the advice.
     * @return the transaction isolation level
     */
    public TransactionIsolationLevel getIsolationLevel() {
        return isolationLevel;
    }

    /**
     * Sets the transaction isolation level for the advice.
     * @param isolationLevel the transaction isolation level
     */
    public void setIsolationLevel(TransactionIsolationLevel isolationLevel) {
        checkNotInitialized();
        this.isolationLevel = isolationLevel;
    }

    /**
     * Sets the transaction isolation level by name (for example, {@code "READ_COMMITTED"}).
     * @param isolationLevel the isolation level name
     */
    public void setIsolationLevel(String isolationLevel) {
        checkNotInitialized();
        if (isolationLevel != null) {
            setIsolationLevel(TransactionIsolationLevel.valueOf(isolationLevel.trim().toUpperCase(Locale.ROOT)));
        }
    }

    /**
     * Sets the transaction isolation level for the advice.
     * <p>Supported isolation levels are:</p>
     * <ul>
     *   <li>{@code NONE} - Transactions are not supported.</li>
     *   <li>{@code READ_UNCOMMITTED} - Dirty reads, non-repeatable reads and phantom reads can occur.
     *       This level allows a transaction to read data that is being modified by another transaction
     *       but has not yet been committed.</li>
     *   <li>{@code READ_COMMITTED} - Dirty reads are prevented; non-repeatable reads and phantom reads can occur.
     *       This level only allows reading data that has been committed.</li>
     *   <li>{@code REPEATABLE_READ} - Dirty reads and non-repeatable reads are prevented; phantom reads can occur.
     *       This level ensures that if a row is read twice within the same transaction, the results are the same.</li>
     *   <li>{@code SERIALIZABLE} - Dirty reads, non-repeatable reads and phantom reads are prevented.
     *       This is the highest isolation level, which ensures that transactions are executed in a way
     *       that is equivalent to serial execution.</li>
     * </ul>
     * @param isolationLevel the isolation level name
     */
    public void setIsolationLevelAsString(String isolationLevel) {
        setIsolationLevel(isolationLevel);
    }

    /**
     * Returns whether auto-commit is enabled for the advice.
     * @return true if auto-commit is enabled, false otherwise
     */
    public boolean isAutoCommit() {
        return autoCommit;
    }

    /**
     * Sets whether to enable auto-commit for the advice.
     * @param autoCommit true to enable auto-commit, false otherwise
     */
    public void setAutoCommit(boolean autoCommit) {
        checkNotInitialized();
        this.autoCommit = autoCommit;
    }

    /**
     * Returns whether read-only mode is enabled for the advice.
     * @return true if read-only mode is enabled, false otherwise
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Sets whether to enable read-only mode for the advice.
     * @param readOnly true to enable read-only mode, false otherwise
     */
    public void setReadOnly(boolean readOnly) {
        checkNotInitialized();
        this.readOnly = readOnly;
    }

    /**
     * Returns whether to force a rollback when closing a read-only session.
     * @return true to force rollback on close, false otherwise
     */
    public boolean isReadOnlyRollbackOnClose() {
        return readOnlyRollbackOnClose;
    }

    /**
     * Sets whether to force a rollback when closing a read-only session.
     * @param readOnlyRollbackOnClose true to force rollback on close, false otherwise
     */
    public void setReadOnlyRollbackOnClose(boolean readOnlyRollbackOnClose) {
        checkNotInitialized();
        this.readOnlyRollbackOnClose = readOnlyRollbackOnClose;
    }

    /**
     * Returns the transaction timeout in seconds, or {@code -1} if no timeout is configured.
     * @return the timeout in seconds
     */
    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    /**
     * Sets the transaction timeout in seconds.
     * @param timeoutSeconds the timeout in seconds, or {@code -1} for no timeout
     */
    public void setTimeoutSeconds(int timeoutSeconds) {
        checkNotInitialized();
        this.timeoutSeconds = timeoutSeconds;
    }

    /**
     * Returns the {@link SqlSessionFactory} associated with this provider.
     * @return the SqlSessionFactory
     */
    @Override
    public SqlSessionFactory getSqlSessionFactory() {
        return resolveSqlSessionFactoryByBeanId(sqlSessionFactoryBeanId);
    }

    /**
     * Resolves a {@link SqlSessionFactory} by optional bean ID, wrapping resolution
     * exceptions in a descriptive {@link IllegalStateException}.
     * @param beanId the target {@link SqlSessionFactory} bean ID, or {@code null} for unique lookup
     * @return the resolved {@link SqlSessionFactory}
     */
    @NonNull
    protected SqlSessionFactory resolveSqlSessionFactoryByBeanId(@Nullable String beanId) {
        try {
            return getBeanRegistry().getBean(SqlSessionFactory.class, beanId);
        } catch (NoSuchBeanException e) {
            StringBuilder msg = new StringBuilder();
            msg.append("Failed to resolve SqlSessionFactory");
            if (beanId != null) {
                msg.append(" with bean id '").append(beanId).append("'");
            } else {
                msg.append("; No SqlSessionFactory bean found");
            }
            throw new IllegalStateException(msg.toString(), e);
        } catch (NoUniqueBeanException e) {
            String msg = "Failed to resolve SqlSessionFactory" +
                    "; No unique SqlSessionFactory bean found. If multiple SqlSessionFactory beans are defined, " +
                    "please specify a sqlSessionFactoryBeanId";
            throw new IllegalStateException(msg, e);
        }
    }

    /**
     * Resolves an available replica {@link SqlSessionFactory} from the configured replica
     * pool using round-robin selection with automatic failover to healthy replicas and
     * optional fallback to the primary {@link SqlSessionFactory}.
     * @param primaryFactoryBeanId the primary {@link SqlSessionFactory} bean ID
     * @param replicaBeanIds the replica {@link SqlSessionFactory} bean IDs
     * @param counter atomic round-robin counter
     * @param fallbackToPrimary whether to fall back to the primary factory when all replicas are unavailable
     * @return an available {@link SqlSessionFactory}
     */
    @NonNull
    protected SqlSessionFactory resolveReplicaSqlSessionFactory(
            @Nullable String primaryFactoryBeanId,
            String @NonNull [] replicaBeanIds,
            @NonNull AtomicInteger counter,
            boolean fallbackToPrimary) {
        int startIndex = Math.floorMod(counter.getAndIncrement(), replicaBeanIds.length);
        for (int i = 0; i < replicaBeanIds.length; i++) {
            int idx = (startIndex + i) % replicaBeanIds.length;
            String candidateId = replicaBeanIds[idx];
            if (candidateId == null) {
                continue;
            }
            try {
                SqlSessionFactory candidate = getBeanRegistry().getBean(SqlSessionFactory.class, candidateId);
                if (isSqlSessionFactoryAvailable(candidate)) {
                    return candidate;
                }
                if (logger.isWarnEnabled()) {
                    logger.warn("Replica SqlSessionFactory '{}' is not available; failing over to next candidate",
                            candidateId);
                }
            } catch (Exception e) {
                if (logger.isWarnEnabled()) {
                    logger.warn("Failed to resolve replica SqlSessionFactory '{}'; failing over to next candidate",
                            candidateId, e);
                }
            }
        }

        if (fallbackToPrimary) {
            if (logger.isWarnEnabled()) {
                logger.warn("No replica SqlSessionFactory is available; falling back to primary SqlSessionFactory '{}'",
                        primaryFactoryBeanId);
            }
            return resolveSqlSessionFactoryByBeanId(primaryFactoryBeanId);
        }

        throw new IllegalStateException("No available replica SqlSessionFactory found in replica pool");
    }

    /**
     * Checks whether the given {@link SqlSessionFactory} and its underlying {@link DataSource}
     * appear open and available for use.
     * @param factory the SqlSessionFactory to check
     * @return {@code true} if available, {@code false} if null or closed
     */
    protected boolean isSqlSessionFactoryAvailable(@Nullable SqlSessionFactory factory) {
        if (factory == null) {
            return false;
        }
        Configuration configuration = factory.getConfiguration();
        Environment env = (configuration != null ? configuration.getEnvironment() : null);
        DataSource dataSource = (env != null ? env.getDataSource() : null);
        if (dataSource != null) {
            try {
                Method isClosedMethod = dataSource.getClass().getMethod("isClosed");
                if (Boolean.TRUE.equals(isClosedMethod.invoke(dataSource))) {
                    return false;
                }
            } catch (NoSuchMethodException ignored) {
                // DataSource does not expose an isClosed() check
            } catch (Exception e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to inspect DataSource closed state: {}", e.getMessage());
                }
            }
        }
        return true;
    }

    /**
     * Resolves a default routing key from the given {@link Activity} by inspecting
     * {@code @Hint("transactional")} ({@code target} or {@code tenant}),
     * {@code @Hint("routing")} ({@code key}), and finally {@link TenantContext#getCurrentTenant()}.
     * @param activity the current activity
     * @return the resolved routing key, or {@code null} if none is set
     */
    @Nullable
    public static Object resolveDefaultRoutingKey(@NonNull Activity activity) {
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
     * Resolves the target {@link SqlSessionFactory} for a routing key using the given
     * mapping table and fallback configuration.
     * @param routingKey the resolved routing key, or {@code null}
     * @param targetBeanIds map of routing keys to {@link SqlSessionFactory} bean IDs
     * @param defaultBeanId fallback bean ID when {@code lenientFallback} is {@code true}
     * @param lenientFallback whether to fall back to {@code defaultBeanId} when key is missing or unmapped
     * @return the resolved {@link SqlSessionFactory}
     */
    @NonNull
    protected SqlSessionFactory resolveTargetSqlSessionFactory(
            @Nullable Object routingKey,
            @NonNull Map<Object, String> targetBeanIds,
            @Nullable String defaultBeanId,
            boolean lenientFallback) {
        String beanId = (routingKey != null ? targetBeanIds.get(routingKey) : null);
        if (beanId == null && routingKey != null) {
            beanId = targetBeanIds.get(routingKey.toString());
        }
        if (beanId == null) {
            if (!lenientFallback) {
                throw new IllegalStateException("Cannot determine target SqlSessionFactory for routing key [" +
                        routingKey + "]");
            }
            beanId = defaultBeanId;
        }
        return resolveSqlSessionFactoryByBeanId(beanId);
    }

    /**
     * Returns the current SqlSession bound to this advisor/context.
     * @return the active SqlSession
     */
    @Override
    public SqlSession getSqlSession() {
        return getSqlSessionAdvice().getSqlSession();
    }

    /**
     * Resolves the {@link SqlSessionAdvice} for a single transactional aspect ID.
     * @param txAspectId the aspect ID
     * @return the resolved {@link SqlSessionAdvice}
     */
    @NonNull
    protected SqlSessionAdvice resolveSqlSessionAdvice(@NonNull String txAspectId) {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            if (scope.getActivity() != null) {
                checkTransactional(scope.getActivity());
            }
            return scope.getOrCreateAdvice(txAspectId);
        }
        Activity currentActivity = getAvailableActivity();
        checkTransactional(currentActivity);
        SqlSessionAdvice sqlSessionAdvice = currentActivity.getAvailableAdvice(txAspectId);
        if (sqlSessionAdvice == null) {
            if (getAspectRuleRegistry().getAspectRule(txAspectId) == null) {
                throw new IllegalArgumentException("Aspect '" + txAspectId +
                        "' handling SqlSessionAdvice is not registered");
            }
            throw new IllegalStateException("No transactional context found for the current activity; " +
                    "ensure the activity is advised by aspect '" + txAspectId + "'");
        }
        return trackAndReturn(currentActivity, sqlSessionAdvice);
    }

    /**
     * Resolves the {@link SqlSessionAdvice} for primary/replica routing.
     * <p>When {@code primaryPreferred} is {@code false} (read or management operations),
     * an already-open primary advice is reused, followed by a replica advice when a
     * read-only transactional hint is active or the replica advice is already open.
     * When {@code primaryPreferred} is {@code true} (transactional/write operations),
     * an unopened primary advice takes precedence over an already-open replica advice
     * unless a read-only transactional hint is active.</p>
     * @param primaryAspectId the primary aspect ID
     * @param replicaAspectId the replica aspect ID
     * @param primaryPreferred whether primary advice should be preferred over an already-open replica
     * @return the resolved {@link SqlSessionAdvice}
     */
    @NonNull
    protected SqlSessionAdvice resolveRoutingSqlSessionAdvice(
            @NonNull String primaryAspectId,
            @NonNull String replicaAspectId,
            boolean primaryPreferred) {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            Activity scopeActivity = scope.getActivity();
            if (scopeActivity != null) {
                checkTransactional(scopeActivity);
            }
            SqlSessionAdvice primaryAdvice = scope.findAdvice(primaryAspectId);
            if (primaryAdvice != null && primaryAdvice.isOpen()) {
                return primaryAdvice;
            }
            boolean readOnlyMode = scope.isReadOnly() || (scopeActivity != null && isReadOnlyHint(scopeActivity));
            if (readOnlyMode && TransactionContext.hasAdviceFactory(scope.getActivityContext(), replicaAspectId)) {
                return scope.getOrCreateAdvice(replicaAspectId);
            }
            SqlSessionAdvice replicaAdvice = scope.findAdvice(replicaAspectId);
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

        SqlSessionAdvice primaryAdvice = currentActivity.getAvailableAdvice(primaryAspectId);
        if (primaryAdvice != null && primaryAdvice.isOpen()) {
            return trackAndReturn(currentActivity, primaryAdvice);
        }

        SqlSessionAdvice replicaAdvice = currentActivity.getAvailableAdvice(replicaAspectId);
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
    private SqlSessionAdvice trackAndReturn(@NonNull Activity activity, @NonNull SqlSessionAdvice advice) {
        TransactionContext.trackAdviceIfAbsent(activity, advice);
        return advice;
    }

    /**
     * Registers a {@link SqlSessionAdvice} aspect if not already present in the registry,
     * and always registers transaction support for {@code @Transactional} and
     * {@code SqlSessionTransactionTemplate}.
     * @param txAspectId the aspect ID
     * @param factoryBeanId the {@link SqlSessionFactory} bean ID
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerSqlSessionAdvice(
            @NonNull String txAspectId,
            String factoryBeanId,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        SqlSessionAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
        register.setSqlSessionFactoryBeanId(factoryBeanId);
        registerAspectOrSupport(register, txAspectId);
    }

    /**
     * Registers a {@link SqlSessionAdvice} aspect using a dynamic per-activity
     * {@link SqlSessionFactory} resolver if not already present in the registry,
     * and always registers transaction support for {@code @Transactional} and
     * {@code SqlSessionTransactionTemplate}.
     * @param txAspectId the aspect ID
     * @param factoryResolver dynamic resolver function for the target {@link SqlSessionFactory}
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerSqlSessionAdvice(
            @NonNull String txAspectId,
            @NonNull Function<Activity, SqlSessionFactory> factoryResolver,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        SqlSessionAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
        register.setSqlSessionFactoryResolver(factoryResolver);
        registerAspectOrSupport(register, txAspectId);
    }

    private void registerAspectOrSupport(@NonNull SqlSessionAdviceRegister register, @NonNull String txAspectId) {
        if (!getAspectRuleRegistry().contains(txAspectId)) {
            register.register();
        } else {
            register.registerTransactionSupport();
        }
    }

    private @NonNull SqlSessionAdviceRegister createRegister(
            String txAspectId,
            boolean readOnly,
            String[] includePatterns,
            String[] excludePatterns) {
        SqlSessionAdviceRegister register = new SqlSessionAdviceRegister(getActivityContext());
        register.setTxAspectId(txAspectId);
        register.setTargetBeanId(targetBeanId);
        register.setTargetBeanClass(getTargetBeanClass());
        register.setExecutorType(executorType);
        register.setIsolationLevel(isolationLevel);
        register.setAutoCommit(autoCommit);
        register.setReadOnly(readOnly);
        register.setReadOnlyRollbackOnClose(readOnlyRollbackOnClose);
        register.setTimeoutSeconds(timeoutSeconds);
        register.setIncludeMethodNamePatterns(includePatterns);
        register.setExcludeMethodNamePatterns(excludePatterns);
        return register;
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
