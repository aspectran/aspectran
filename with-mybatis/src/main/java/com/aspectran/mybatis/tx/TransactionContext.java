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
import com.aspectran.mybatis.SqlSessionAdvice;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Internal coordination helper that tracks active {@link SqlSessionAdvice}
 * instances and {@link SqlSessionTransactionTemplate} boundary state on an {@link Activity}.
 */
public final class TransactionContext {

    static final String TX_CONTEXT_SETTING = TransactionContext.class.getName();

    private static final String ADVICES_SETTING = SqlSessionAdvice.class.getName() + ".ADVICES";

    private final boolean transactional;

    private final boolean readOnly;

    private final int timeoutSeconds;

    @Nullable
    private final ExecutorType executorType;

    @Nullable
    private final TransactionIsolationLevel isolationLevel;

    private final long deadlineNanos;

    private boolean rollbackOnly;

    TransactionContext(boolean transactional,
                       boolean readOnly,
                       int timeoutSeconds,
                       @Nullable ExecutorType executorType,
                       @Nullable TransactionIsolationLevel isolationLevel) {
        this.transactional = transactional;
        this.readOnly = readOnly;
        this.timeoutSeconds = timeoutSeconds;
        this.executorType = executorType;
        this.isolationLevel = isolationLevel;
        this.deadlineNanos = (timeoutSeconds > 0 ?
                System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds) : 0L);
    }

    boolean isTransactional() {
        return transactional;
    }

    boolean isReadOnly() {
        return readOnly;
    }

    int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    @Nullable
    ExecutorType getExecutorType() {
        return executorType;
    }

    @Nullable
    TransactionIsolationLevel getIsolationLevel() {
        return isolationLevel;
    }

    boolean isRollbackOnly() {
        return rollbackOnly;
    }

    void setRollbackOnly() {
        this.rollbackOnly = true;
    }

    void checkTimeout() {
        if (deadlineNanos > 0L && System.nanoTime() > deadlineNanos) {
            throw new IllegalStateException("Transaction timed out after " + timeoutSeconds + " seconds");
        }
    }

    /**
     * Registers a newly created {@link SqlSessionAdvice} on the given activity
     * and applies any active transaction template or hint settings.
     * @param activity the current activity
     * @param advice the newly created {@link SqlSessionAdvice}
     */
    public static void onAdviceCreated(@Nullable Activity activity, @NonNull SqlSessionAdvice advice) {
        if (activity == null) {
            return;
        }

        List<SqlSessionAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices == null) {
            advices = new ArrayList<>(4);
            activity.putSetting(ADVICES_SETTING, advices);
        }
        advices.add(advice);

        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null) {
            if (txContext.isReadOnly() && !advice.isReadOnly()) {
                advice.setReadOnly(true);
            }
            if (txContext.getTimeoutSeconds() > 0) {
                advice.setTimeoutSeconds(txContext.getTimeoutSeconds());
            }
            if (txContext.getExecutorType() != null) {
                advice.setExecutorType(txContext.getExecutorType());
            }
            if (txContext.getIsolationLevel() != null) {
                advice.setIsolationLevel(txContext.getIsolationLevel());
            }
            if (txContext.isRollbackOnly()) {
                advice.setRollbackOnly();
            }
        } else {
            HintParameters txHint = activity.peekHint("transactional");
            if (txHint != null) {
                int timeout = txHint.getInt("timeout", -1);
                if (timeout > 0) {
                    advice.setTimeoutSeconds(timeout);
                }
            }
        }
    }

    static boolean isTransactionActive(@Nullable Activity activity) {
        if (activity == null || activity.getMode() == Activity.Mode.PROXY) {
            return false;
        }
        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null) {
            return txContext.isTransactional();
        }
        List<SqlSessionAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (SqlSessionAdvice advice : advices) {
                if (advice.isOpen() && !advice.isReadOnly()) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean isRollbackOnly(@Nullable Activity activity) {
        if (activity == null) {
            return false;
        }
        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null && txContext.isRollbackOnly()) {
            return true;
        }
        List<SqlSessionAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (SqlSessionAdvice advice : advices) {
                if (advice.isRollbackOnly()) {
                    return true;
                }
            }
        }
        return false;
    }

    static void markRollbackOnly(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null) {
            txContext.setRollbackOnly();
        }
        List<SqlSessionAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (SqlSessionAdvice advice : advices) {
                advice.setRollbackOnly();
            }
        }
    }

    static void flush(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        List<SqlSessionAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (SqlSessionAdvice advice : advices) {
                if (advice.isOpen() && !advice.isReadOnly() && !advice.isArbitrarilyClosed()) {
                    advice.getSqlSession().flushStatements();
                }
            }
        }
    }

}
