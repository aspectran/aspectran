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
package com.aspectran.mybatis.tx;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.activity.InstantActivitySupport;
import com.aspectran.mybatis.exception.MyBatisDataAccessException;
import com.aspectran.mybatis.exception.MyBatisExceptionTranslator;
import com.aspectran.mybatis.tx.TransactionContext.TransactionScope;
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.UndeclaredThrowableException;
import java.util.function.Consumer;

/**
 * Template class that simplifies programmatic MyBatis transaction boundary and
 * propagation management within Aspectran applications.
 *
 * <p>Unlike request-scoped AOP advice (which commits or rolls back only
 * at the end of an {@link Activity}), {@code SqlSessionTransactionTemplate} establishes
 * lightweight service-level or block-level transaction boundaries backed by
 * {@link TransactionScope} without instantiating a new {@code InstantActivity}.
 * This prevents long-lived database connection holding before external I/O and
 * enables independent transactions via {@link TransactionPropagation#REQUIRES_NEW}.</p>
 */
public class SqlSessionTransactionTemplate extends InstantActivitySupport {

    private static final HintParameters READ_ONLY_HINT = createReadOnlyHint();

    private TransactionDefinition defaultDefinition = TransactionDefinition.defaults();

    @Nullable
    private MyBatisExceptionTranslator exceptionTranslator;

    /**
     * Returns the default {@link TransactionDefinition} used by
     * {@link #execute(TransactionCallback)}.
     * @return the default transaction definition
     */
    public TransactionDefinition getDefaultDefinition() {
        return defaultDefinition;
    }

    /**
     * Sets the default {@link TransactionDefinition} used by
     * {@link #execute(TransactionCallback)}.
     * @param defaultDefinition the default transaction definition
     */
    public void setDefaultDefinition(@NonNull TransactionDefinition defaultDefinition) {
        Assert.notNull(defaultDefinition, "defaultDefinition must not be null");
        this.defaultDefinition = defaultDefinition;
    }

    /**
     * Returns the {@link MyBatisExceptionTranslator} configured on this template, if any.
     * @return the exception translator, or {@code null}
     */
    @Nullable
    public MyBatisExceptionTranslator getExceptionTranslator() {
        return exceptionTranslator;
    }

    /**
     * Sets an optional {@link MyBatisExceptionTranslator} used to translate
     * MyBatis/JDBC exceptions (including commit-time failures) into
     * {@link MyBatisDataAccessException}.
     * @param exceptionTranslator the exception translator
     */
    public void setExceptionTranslator(@Nullable MyBatisExceptionTranslator exceptionTranslator) {
        this.exceptionTranslator = exceptionTranslator;
    }

    /**
     * Marks the active transaction scope or current activity transaction as rollback-only.
     */
    public void setRollbackOnly() {
        TransactionContext.setRollbackOnly(getActivityContext());
    }

    /**
     * Returns whether the active transaction scope or current activity transaction
     * is marked rollback-only.
     * @return {@code true} if marked rollback-only
     */
    public boolean isRollbackOnly() {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            return scope.isRollbackOnly();
        }
        Activity currentActivity = (hasCurrentActivity() ? getCurrentActivity() : null);
        return TransactionContext.isRollbackOnly(currentActivity);
    }

    /**
     * Executes the given {@link TransactionCallback} using the {@link #getDefaultDefinition()
     * default transaction definition}.
     * @param <T> the result type
     * @param action the transactional callback
     * @return the result returned by the callback, or {@code null}
     */
    @Nullable
    public <T> T execute(@NonNull TransactionCallback<T> action) {
        return execute(defaultDefinition, action);
    }

    /**
     * Executes the given {@link TransactionCallback} according to the specified
     * {@link TransactionDefinition}.
     * @param <T> the result type
     * @param definition the transaction definition
     * @param action the transactional callback
     * @return the result returned by the callback, or {@code null}
     */
    @Nullable
    public <T> T execute(@NonNull TransactionDefinition definition, @NonNull TransactionCallback<T> action) {
        Assert.notNull(definition, "definition must not be null");
        Assert.notNull(action, "action must not be null");

        Activity currentActivity = (hasCurrentActivity() ? getCurrentActivity() : null);
        TransactionScope outerScope = TransactionContext.currentScope();
        boolean existingTransaction = (outerScope != null ?
                outerScope.isTransactional() :
                TransactionContext.isActivityTransactionActive(currentActivity));

        return switch (definition.getPropagation()) {
            case MANDATORY -> {
                if (!existingTransaction) {
                    throw new IllegalStateException(
                            "No existing transaction found for transaction marked with propagation 'MANDATORY'");
                }
                yield joinExistingTransaction(outerScope, currentActivity, definition, action);
            }
            case NEVER -> {
                if (existingTransaction) {
                    throw new IllegalStateException(
                            "Existing transaction found for transaction marked with propagation 'NEVER'");
                }
                yield executeInNewScope(currentActivity, definition, false, action);
            }
            case REQUIRES_NEW -> executeInNewScope(currentActivity, definition, true, action);
            case NOT_SUPPORTED -> executeInNewScope(currentActivity, definition, false, action);
            case SUPPORTS -> {
                if (existingTransaction) {
                    yield joinExistingTransaction(outerScope, currentActivity, definition, action);
                }
                yield executeInNewScope(currentActivity, definition, false, action);
            }
            case REQUIRED -> {
                if (existingTransaction) {
                    yield joinExistingTransaction(outerScope, currentActivity, definition, action);
                }
                yield executeInNewScope(currentActivity, definition, true, action);
            }
        };
    }

    /**
     * Executes a void action within a transaction boundary using the default definition.
     * @param action the action receiving {@link TransactionStatus}
     */
    public void executeWithoutResult(@NonNull Consumer<TransactionStatus> action) {
        executeWithoutResult(defaultDefinition, action);
    }

    /**
     * Executes a void action within a transaction boundary using the given definition.
     * @param definition the transaction definition
     * @param action the action receiving {@link TransactionStatus}
     */
    public void executeWithoutResult(@NonNull TransactionDefinition definition,
                                     @NonNull Consumer<TransactionStatus> action) {
        Assert.notNull(action, "action must not be null");
        execute(definition, status -> {
            action.accept(status);
            return null;
        });
    }

    @Nullable
    private <T> T joinExistingTransaction(@Nullable TransactionScope outerScope,
                                          @Nullable Activity currentActivity,
                                          @NonNull TransactionDefinition definition,
                                          @NonNull TransactionCallback<T> action) {
        TransactionContext outerContext = (currentActivity != null ?
                currentActivity.getSetting(TransactionContext.TX_CONTEXT_SETTING) : null);
        boolean outerReadOnly = (outerScope != null ?
                outerScope.isReadOnly() :
                (outerContext != null && outerContext.isReadOnly()));
        boolean effectiveReadOnly = definition.isReadOnly() || outerReadOnly;
        DefaultTransactionStatus status =
                new DefaultTransactionStatus(outerScope, currentActivity, false, effectiveReadOnly);

        int pushedHintCount = 0;
        if (definition.isReadOnly() && !outerReadOnly && currentActivity != null) {
            pushedHintCount = currentActivity.pushHint(READ_ONLY_HINT);
        }
        try {
            T result = action.doInTransaction(status);
            if (status.isRollbackOnly()) {
                markRollbackOnly(outerScope, currentActivity);
            }
            return result;
        } catch (Throwable ex) {
            if (status.isRollbackOnly() || definition.rollbackOn(ex)) {
                markRollbackOnly(outerScope, currentActivity);
            }
            rethrow(translateIfPossible(ex));
            return null; // unreachable
        } finally {
            if (pushedHintCount > 0) {
                currentActivity.popHint(pushedHintCount);
            }
        }
    }

    @Nullable
    private <T> T executeInNewScope(@Nullable Activity currentActivity,
                                    @NonNull TransactionDefinition definition,
                                    boolean transactional,
                                    @NonNull TransactionCallback<T> action) {
        boolean effectiveReadOnly = (!transactional || definition.isReadOnly());
        TransactionScope scope = TransactionContext.pushScope(
                getActivityContext(),
                currentActivity,
                transactional,
                effectiveReadOnly,
                definition.getTimeoutSeconds(),
                definition.getExecutorType(),
                definition.getIsolationLevel());

        DefaultTransactionStatus status =
                new DefaultTransactionStatus(scope, currentActivity, transactional, effectiveReadOnly);

        int pushedHintCount = 0;
        if (effectiveReadOnly && currentActivity != null) {
            pushedHintCount = currentActivity.pushHint(READ_ONLY_HINT);
        }

        try {
            T result = action.doInTransaction(status);
            if (status.isRollbackOnly() || scope.isRollbackOnly()) {
                scope.rollbackAll();
            } else {
                scope.commitAll();
            }
            return result;
        } catch (Throwable ex) {
            if (!status.isRollbackOnly() && !scope.isRollbackOnly() && !definition.rollbackOn(ex)) {
                scope.commitAll();
            } else {
                scope.rollbackAll();
            }
            rethrow(translateIfPossible(ex));
            return null; // unreachable
        } finally {
            if (pushedHintCount > 0) {
                currentActivity.popHint(pushedHintCount);
            }
            scope.closeAll();
            TransactionContext.popScope(scope);
        }
    }

    private static void markRollbackOnly(@Nullable TransactionScope scope, @Nullable Activity activity) {
        if (scope != null) {
            scope.markRollbackOnly();
        } else {
            TransactionContext.markRollbackOnly(activity);
        }
    }

    private @NonNull Throwable translateIfPossible(@NonNull Throwable ex) {
        if (exceptionTranslator != null && ex instanceof RuntimeException re) {
            MyBatisDataAccessException translated = exceptionTranslator.translateExceptionIfPossible(re);
            if (translated != null) {
                return translated;
            }
        }
        return ex;
    }

    private static void rethrow(@NonNull Throwable ex) {
        if (ex instanceof RuntimeException re) {
            throw re;
        }
        if (ex instanceof Error err) {
            throw err;
        }
        throw new UndeclaredThrowableException(ex);
    }

    private static @NonNull HintParameters createReadOnlyHint() {
        try {
            return new HintParameters("transactional", "readOnly: true", true);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize read-only transactional hint", e);
        }
    }

    private static final class DefaultTransactionStatus implements TransactionStatus {

        @Nullable
        private final TransactionScope scope;

        @Nullable
        private final Activity activity;

        private final boolean newTransaction;

        private final boolean readOnly;

        private boolean rollbackOnly;

        DefaultTransactionStatus(@Nullable TransactionScope scope,
                                 @Nullable Activity activity,
                                 boolean newTransaction,
                                 boolean readOnly) {
            this.scope = scope;
            this.activity = activity;
            this.newTransaction = newTransaction;
            this.readOnly = readOnly;
        }

        @Override
        public boolean isNewTransaction() {
            return newTransaction;
        }

        @Override
        public boolean isReadOnly() {
            return readOnly;
        }

        @Override
        public boolean isRollbackOnly() {
            if (rollbackOnly) {
                return true;
            }
            if (scope != null) {
                return scope.isRollbackOnly();
            }
            return TransactionContext.isRollbackOnly(activity);
        }

        @Override
        public void setRollbackOnly() {
            this.rollbackOnly = true;
            markRollbackOnly(scope, activity);
        }

        @Override
        public void flush() {
            if (scope != null) {
                scope.flushAll();
            } else {
                TransactionContext.flush(activity);
            }
        }

    }

}
