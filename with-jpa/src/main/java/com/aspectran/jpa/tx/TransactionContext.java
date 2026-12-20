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
package com.aspectran.jpa.tx;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.jpa.EntityManagerAdvice;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Internal coordination helper that tracks active {@link EntityManagerAdvice}
 * instances and {@link JpaTransactionTemplate} boundary state on an {@link Activity}.
 */
public final class TransactionContext {

    static final String TX_CONTEXT_SETTING = TransactionContext.class.getName();

    private static final String ADVICES_SETTING = EntityManagerAdvice.class.getName() + ".ADVICES";

    private final boolean transactional;

    private final boolean readOnly;

    private final int timeoutSeconds;

    private final long deadlineNanos;

    private boolean rollbackOnly;

    TransactionContext(boolean transactional, boolean readOnly, int timeoutSeconds) {
        this.transactional = transactional;
        this.readOnly = readOnly;
        this.timeoutSeconds = timeoutSeconds;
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
     * Registers a newly created {@link EntityManagerAdvice} on the given activity
     * and applies any active transaction template or hint settings.
     * @param activity the current activity
     * @param advice the newly created {@link EntityManagerAdvice}
     */
    public static void onAdviceCreated(@Nullable Activity activity, @NonNull EntityManagerAdvice advice) {
        if (activity == null) {
            return;
        }

        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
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
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (EntityManagerAdvice advice : advices) {
                if (advice.isTransactional() || (advice.isOpen() && !advice.isReadOnly())) {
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
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (EntityManagerAdvice advice : advices) {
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
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (EntityManagerAdvice advice : advices) {
                advice.setRollbackOnly();
            }
        }
    }

    static void flush(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (EntityManagerAdvice advice : advices) {
                if (advice.isOpen() && !advice.isReadOnly() && !advice.isArbitrarilyClosed()) {
                    advice.getEntityManager().flush();
                }
            }
        }
    }

}
