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
import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.activity.InstantActivity;
import com.aspectran.core.activity.InstantActivitySupport;
import com.aspectran.mybatis.exception.MyBatisDataAccessException;
import com.aspectran.mybatis.exception.MyBatisExceptionTranslator;
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.UndeclaredThrowableException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Template class that simplifies programmatic MyBatis transaction boundary and
 * propagation management within Aspectran applications.
 *
 * <p>Unlike default request-scoped AOP advice (which commits or rolls back only
 * at the end of an {@link Activity}), {@code SqlSessionTransactionTemplate} establishes
 * explicit service-level or block-level transaction boundaries backed by
 * {@link InstantActivity}. This prevents long-lived database connection holding
 * before external I/O and enables independent transactions via
 * {@link TransactionPropagation#REQUIRES_NEW}.</p>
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
        boolean existingTransaction = TransactionContext.isTransactionActive(currentActivity);

        return switch (definition.getPropagation()) {
            case MANDATORY -> {
                if (!existingTransaction) {
                    throw new IllegalStateException(
                            "No existing transaction found for transaction marked with propagation 'MANDATORY'");
                }
                yield joinExistingTransaction(currentActivity, definition, action);
            }
            case NEVER -> {
                if (existingTransaction) {
                    throw new IllegalStateException(
                            "Existing transaction found for transaction marked with propagation 'NEVER'");
                }
                yield executeInNewActivity(definition, false, action);
            }
            case REQUIRES_NEW -> executeInNewActivity(definition, true, action);
            case NOT_SUPPORTED -> executeInNewActivity(definition, false, action);
            case SUPPORTS -> {
                if (existingTransaction) {
                    yield joinExistingTransaction(currentActivity, definition, action);
                }
                yield executeInNewActivity(definition, false, action);
            }
            case REQUIRED -> {
                if (existingTransaction) {
                    yield joinExistingTransaction(currentActivity, definition, action);
                }
                yield executeInNewActivity(definition, true, action);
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
    private <T> T joinExistingTransaction(@NonNull Activity currentActivity,
                                          @NonNull TransactionDefinition definition,
                                          @NonNull TransactionCallback<T> action) {
        TransactionContext outerContext = currentActivity.getSetting(TransactionContext.TX_CONTEXT_SETTING);
        boolean effectiveReadOnly = definition.isReadOnly() ||
                (outerContext != null && outerContext.isReadOnly());
        DefaultTransactionStatus status =
                new DefaultTransactionStatus(currentActivity, false, effectiveReadOnly, outerContext);

        int pushedHintCount = 0;
        if (definition.isReadOnly() && (outerContext == null || !outerContext.isReadOnly())) {
            pushedHintCount = currentActivity.pushHint(READ_ONLY_HINT);
        }
        try {
            T result = action.doInTransaction(status);
            if (status.isRollbackOnly()) {
                TransactionContext.markRollbackOnly(currentActivity);
            }
            return result;
        } catch (Throwable ex) {
            if (status.isRollbackOnly() || definition.rollbackOn(ex)) {
                TransactionContext.markRollbackOnly(currentActivity);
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
    private <T> T executeInNewActivity(@NonNull TransactionDefinition definition,
                                         boolean transactional,
                                         @NonNull TransactionCallback<T> action) {
        InstantActivity instantActivity = new InstantActivity(getActivityContext());
        boolean effectiveReadOnly = (!transactional || definition.isReadOnly());
        TransactionContext txContext = new TransactionContext(
                transactional, effectiveReadOnly, definition.getTimeoutSeconds(),
                definition.getExecutorType(), definition.getIsolationLevel());
        instantActivity.putSetting(TransactionContext.TX_CONTEXT_SETTING, txContext);

        AtomicReference<Throwable> noRollbackException = new AtomicReference<>();
        T result;
        try {
            result = instantActivity.perform(() -> {
                DefaultTransactionStatus status =
                        new DefaultTransactionStatus(instantActivity, transactional, effectiveReadOnly, txContext);
                int pushedHintCount = 0;
                if (effectiveReadOnly) {
                    pushedHintCount = instantActivity.pushHint(READ_ONLY_HINT);
                }
                try {
                    T res = action.doInTransaction(status);
                    txContext.checkTimeout();
                    if (status.isRollbackOnly() || txContext.isRollbackOnly()) {
                        TransactionContext.markRollbackOnly(instantActivity);
                    }
                    return res;
                } catch (Throwable ex) {
                    if (!status.isRollbackOnly() && !txContext.isRollbackOnly() && !definition.rollbackOn(ex)) {
                        noRollbackException.set(ex);
                        return null;
                    }
                    TransactionContext.markRollbackOnly(instantActivity);
                    if (ex instanceof Exception e) {
                        throw e;
                    }
                    throw new UndeclaredThrowableException(ex);
                } finally {
                    if (pushedHintCount > 0) {
                        instantActivity.popHint(pushedHintCount);
                    }
                }
            });
        } catch (ActivityPerformException e) {
            Throwable cause = unwrapPerformException(e);
            rethrow(translateIfPossible(cause));
            return null; // unreachable
        }

        Throwable suppressedRollbackEx = noRollbackException.get();
        if (suppressedRollbackEx != null) {
            rethrow(translateIfPossible(suppressedRollbackEx));
        }
        return result;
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

    private static Throwable unwrapPerformException(@NonNull ActivityPerformException e) {
        Throwable cause = e.getCause();
        while (cause != null && (cause instanceof UndeclaredThrowableException ||
                cause instanceof ActivityPerformException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return (cause != null ? cause : e);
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

        private final Activity activity;

        private final boolean newTransaction;

        private final boolean readOnly;

        @Nullable
        private final TransactionContext transactionContext;

        private boolean rollbackOnly;

        DefaultTransactionStatus(@NonNull Activity activity,
                                 boolean newTransaction,
                                 boolean readOnly,
                                 @Nullable TransactionContext transactionContext) {
            this.activity = activity;
            this.newTransaction = newTransaction;
            this.readOnly = readOnly;
            this.transactionContext = transactionContext;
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
            return (rollbackOnly || (transactionContext != null && transactionContext.isRollbackOnly()) ||
                    TransactionContext.isRollbackOnly(activity));
        }

        @Override
        public void setRollbackOnly() {
            this.rollbackOnly = true;
            TransactionContext.markRollbackOnly(activity);
        }

        @Override
        public void flush() {
            TransactionContext.flush(activity);
        }

    }

}
