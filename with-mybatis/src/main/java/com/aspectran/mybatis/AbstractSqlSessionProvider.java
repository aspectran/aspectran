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
import com.aspectran.utils.ClassUtils;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.jspecify.annotations.NonNull;

import java.util.Locale;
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
        try {
            return getBeanRegistry().getBean(SqlSessionFactory.class, sqlSessionFactoryBeanId);
        } catch (NoSuchBeanException e) {
            StringBuilder msg = new StringBuilder();
            msg.append("Failed to resolve SqlSessionFactory ");
            if (sqlSessionFactoryBeanId != null) {
                msg.append(" with bean id '").append(sqlSessionFactoryBeanId).append("'");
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
        return sqlSessionAdvice;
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
    protected SqlSessionAdvice resolveRoutingSqlSessionAdvice(@NonNull String primaryAspectId,
                                                              @NonNull String replicaAspectId,
                                                              boolean primaryPreferred) {
        Activity currentActivity = getAvailableActivity();
        checkTransactional(currentActivity);

        SqlSessionAdvice primaryAdvice = currentActivity.getAvailableAdvice(primaryAspectId);
        if (primaryAdvice != null && primaryAdvice.isOpen()) {
            return primaryAdvice;
        }

        SqlSessionAdvice replicaAdvice = currentActivity.getAvailableAdvice(replicaAspectId);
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
     * Registers a {@link SqlSessionAdvice} aspect if not already present in the registry.
     * @param txAspectId the aspect ID
     * @param factoryBeanId the {@link SqlSessionFactory} bean ID
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerSqlSessionAdvice(@NonNull String txAspectId,
                                            String factoryBeanId,
                                            boolean readOnly,
                                            String[] includePatterns,
                                            String[] excludePatterns) {
        if (!getAspectRuleRegistry().contains(txAspectId)) {
            SqlSessionAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
            register.setSqlSessionFactoryBeanId(factoryBeanId);
            register.register();
        }
    }

    /**
     * Registers a {@link SqlSessionAdvice} aspect using a dynamic per-activity
     * {@link SqlSessionFactory} resolver if not already present in the registry.
     * @param txAspectId the aspect ID
     * @param factoryResolver dynamic resolver function for the target {@link SqlSessionFactory}
     * @param readOnly whether the advice is read-only
     * @param includePatterns method name patterns to include, or {@code null}
     * @param excludePatterns method name patterns to exclude, or {@code null}
     */
    protected void registerSqlSessionAdvice(@NonNull String txAspectId,
                                            @NonNull Function<Activity, SqlSessionFactory> factoryResolver,
                                            boolean readOnly,
                                            String[] includePatterns,
                                            String[] excludePatterns) {
        if (!getAspectRuleRegistry().contains(txAspectId)) {
            SqlSessionAdviceRegister register = createRegister(txAspectId, readOnly, includePatterns, excludePatterns);
            register.setSqlSessionFactoryResolver(factoryResolver);
            register.register();
        }
    }

    private SqlSessionAdviceRegister createRegister(String txAspectId,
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
