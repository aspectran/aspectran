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
import com.aspectran.core.context.ActivityContext;
import com.aspectran.jpa.EntityManagerAdvice;
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Coordination helper that tracks active {@link EntityManagerAdvice} instances,
 * lightweight {@link TransactionScope} boundaries, and {@link JpaTransactionTemplate}
 * state on the current thread or {@link Activity}.
 */
public final class TransactionContext {

    static final String TX_CONTEXT_SETTING = TransactionContext.class.getName();

    private static final String ADVICES_SETTING = EntityManagerAdvice.class.getName() + ".ADVICES";

    private static final Map<ActivityContext, Map<String, Function<Activity, EntityManagerAdvice>>> adviceFactories =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ThreadLocal<Deque<TransactionScope>> scopeStack = new ThreadLocal<>();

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

    boolean isRollbackOnlyState() {
        return rollbackOnly;
    }

    void setRollbackOnlyState() {
        this.rollbackOnly = true;
    }

    void checkTimeout() {
        if (deadlineNanos > 0L && System.nanoTime() > deadlineNanos) {
            throw new IllegalStateException("Transaction timed out after " + timeoutSeconds + " seconds");
        }
    }

    /**
     * Registers an {@link EntityManagerAdvice} factory for the given aspect ID and context
     * so lightweight {@link TransactionScope} boundaries can create advices without
     * spinning up an {@code InstantActivity}.
     * @param context the activity context
     * @param txAspectId the transaction aspect ID
     * @param factory the factory function producing an {@link EntityManagerAdvice}
     */
    public static void registerAdviceFactory(@NonNull ActivityContext context,
                                             @NonNull String txAspectId,
                                             @NonNull Function<Activity, EntityManagerAdvice> factory) {
        Assert.notNull(context, "context must not be null");
        Assert.hasLength(txAspectId, "txAspectId must not be null or empty");
        Assert.notNull(factory, "factory must not be null");
        Map<String, Function<Activity, EntityManagerAdvice>> map;
        synchronized (adviceFactories) {
            map = adviceFactories.computeIfAbsent(context, k -> new ConcurrentHashMap<>());
        }
        map.put(txAspectId, factory);
    }

    @Nullable
    static Function<Activity, EntityManagerAdvice> getAdviceFactory(@Nullable ActivityContext context,
                                                                    @NonNull String txAspectId) {
        if (context == null) {
            return null;
        }
        Map<String, Function<Activity, EntityManagerAdvice>> map;
        synchronized (adviceFactories) {
            map = adviceFactories.get(context);
        }
        return (map != null ? map.get(txAspectId) : null);
    }

    /**
     * Returns whether an {@link EntityManagerAdvice} factory is registered for the given
     * aspect ID in the specified context.
     * @param context the activity context
     * @param txAspectId the transaction aspect ID
     * @return {@code true} if a factory is registered
     */
    public static boolean hasAdviceFactory(@Nullable ActivityContext context, @NonNull String txAspectId) {
        return (getAdviceFactory(context, txAspectId) != null);
    }

    /**
     * Returns the innermost active {@link TransactionScope} bound to the current thread,
     * or {@code null} if none is active.
     * @return the current {@link TransactionScope}, or {@code null}
     */
    @Nullable
    public static TransactionScope currentScope() {
        Deque<TransactionScope> stack = scopeStack.get();
        return (stack != null && !stack.isEmpty() ? stack.peek() : null);
    }

    @NonNull
    static TransactionScope pushScope(@NonNull ActivityContext activityContext,
                                      @Nullable Activity activity,
                                      boolean transactional,
                                      boolean readOnly,
                                      int timeoutSeconds) {
        TransactionScope scope = new TransactionScope(
                activityContext, activity, transactional, readOnly, timeoutSeconds);
        Deque<TransactionScope> stack = scopeStack.get();
        if (stack == null) {
            stack = new ArrayDeque<>(4);
            scopeStack.set(stack);
        }
        stack.push(scope);
        return scope;
    }

    static void popScope(@NonNull TransactionScope scope) {
        Deque<TransactionScope> stack = scopeStack.get();
        if (stack != null) {
            if (stack.peek() == scope) {
                stack.pop();
            } else {
                stack.remove(scope);
            }
            if (stack.isEmpty()) {
                scopeStack.remove();
            }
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
            if (txContext.isRollbackOnlyState()) {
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

    /**
     * Tracks an externally created {@link EntityManagerAdvice} (for example, from a
     * user-defined custom aspect) on the given {@link Activity} if not already tracked,
     * and propagates any pending rollback-only state from an active {@link TransactionContext}.
     * @param activity the current activity, may be {@code null}
     * @param advice the {@link EntityManagerAdvice} instance to track
     */
    public static void trackAdviceIfAbsent(@Nullable Activity activity, @NonNull EntityManagerAdvice advice) {
        if (activity == null) {
            return;
        }
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices == null) {
            advices = new ArrayList<>(4);
            activity.putSetting(ADVICES_SETTING, advices);
        }
        if (!advices.contains(advice)) {
            advices.add(advice);
            TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
            if (txContext != null && txContext.isRollbackOnlyState()) {
                advice.setRollbackOnly();
            }
        }
    }

    /**
     * Returns whether the current execution context is effectively read-only,
     * checking the active {@link TransactionScope} first and then any transactional
     * hint on the given {@link Activity}.
     * @param activity the current activity, may be {@code null}
     * @return {@code true} if read-only
     */
    public static boolean isCurrentReadOnly(@Nullable Activity activity) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            return scope.isReadOnly();
        }
        if (activity != null) {
            HintParameters hint = activity.peekHint("transactional");
            return (hint != null && hint.getBoolean("readOnly", false));
        }
        return false;
    }

    /**
     * Returns whether a transaction is currently active in the current
     * {@link TransactionScope} or on the given {@link Activity}.
     * @param activity the current activity, may be {@code null}
     * @return {@code true} if a writable transaction is active
     */
    public static boolean isTransactionActive(@Nullable Activity activity) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            return scope.isTransactional();
        }
        return isActivityTransactionActive(activity);
    }

    static boolean isActivityTransactionActive(@Nullable Activity activity) {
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

    /**
     * Returns whether the current transaction scope (if active) is marked rollback-only.
     * @return {@code true} if marked rollback-only
     */
    public static boolean isRollbackOnly() {
        TransactionScope scope = currentScope();
        if (scope != null) {
            return scope.isRollbackOnly();
        }
        return false;
    }

    /**
     * Returns whether the current transaction scope or given {@link Activity}
     * is marked rollback-only.
     * @param activity the current activity, may be {@code null}
     * @return {@code true} if marked rollback-only
     */
    public static boolean isRollbackOnly(@Nullable Activity activity) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            return scope.isRollbackOnly();
        }
        return isActivityRollbackOnly(activity);
    }

    static boolean isActivityRollbackOnly(@Nullable Activity activity) {
        if (activity == null) {
            return false;
        }
        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null && txContext.isRollbackOnlyState()) {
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

    /**
     * Marks the active {@link TransactionScope} on the current thread as rollback-only.
     * @return {@code true} if an active {@link TransactionScope} was marked, {@code false} otherwise
     */
    public static boolean setRollbackOnly() {
        TransactionScope scope = currentScope();
        if (scope != null) {
            scope.markRollbackOnly();
            return true;
        }
        return false;
    }

    /**
     * Marks the active {@link TransactionScope} or the active transaction on the
     * current {@link Activity} in the given {@link ActivityContext} as rollback-only.
     * @param context the activity context, may be {@code null}
     */
    public static void setRollbackOnly(@Nullable ActivityContext context) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            scope.markRollbackOnly();
            return;
        }
        if (context != null && context.hasCurrentActivity()) {
            markRollbackOnly(context.getCurrentActivity());
        }
    }

    /**
     * Marks the active transaction on the given {@link Activity} (and any active
     * {@link TransactionScope}) as rollback-only so that commit performs a rollback instead.
     * @param activity the current activity, may be {@code null}
     */
    public static void markRollbackOnly(@Nullable Activity activity) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            scope.markRollbackOnly();
            return;
        }
        markActivityRollbackOnly(activity);
    }

    static void markActivityRollbackOnly(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        TransactionContext txContext = activity.getSetting(TX_CONTEXT_SETTING);
        if (txContext != null) {
            txContext.setRollbackOnlyState();
        }
        List<EntityManagerAdvice> advices = activity.getSetting(ADVICES_SETTING);
        if (advices != null) {
            for (EntityManagerAdvice advice : advices) {
                advice.setRollbackOnly();
            }
        }
    }

    static void flush(@Nullable Activity activity) {
        TransactionScope scope = currentScope();
        if (scope != null) {
            scope.flushAll();
            return;
        }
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

    /**
     * Lightweight, thread-scoped transaction boundary that manages {@link EntityManagerAdvice}
     * instances without creating an {@code InstantActivity}.
     */
    public static final class TransactionScope {

        private final ActivityContext activityContext;

        @Nullable
        private final Activity activity;

        private final boolean transactional;

        private final boolean readOnly;

        private final int timeoutSeconds;

        private final long deadlineNanos;

        private boolean rollbackOnly;

        @Nullable
        private Map<String, EntityManagerAdvice> advices;

        TransactionScope(@NonNull ActivityContext activityContext,
                         @Nullable Activity activity,
                         boolean transactional,
                         boolean readOnly,
                         int timeoutSeconds) {
            this.activityContext = activityContext;
            this.activity = activity;
            this.transactional = transactional;
            this.readOnly = readOnly;
            this.timeoutSeconds = timeoutSeconds;
            this.deadlineNanos = (timeoutSeconds > 0 ?
                    System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds) : 0L);
        }

        @NonNull
        public ActivityContext getActivityContext() {
            return activityContext;
        }

        @Nullable
        public Activity getActivity() {
            return activity;
        }

        public boolean isTransactional() {
            return transactional;
        }

        public boolean isReadOnly() {
            return readOnly;
        }

        public boolean isRollbackOnly() {
            if (rollbackOnly) {
                return true;
            }
            if (advices != null) {
                for (EntityManagerAdvice advice : advices.values()) {
                    if (advice.isRollbackOnly()) {
                        return true;
                    }
                }
            }
            return false;
        }

        public void markRollbackOnly() {
            this.rollbackOnly = true;
            if (advices != null) {
                for (EntityManagerAdvice advice : advices.values()) {
                    advice.setRollbackOnly();
                }
            }
        }

        void checkTimeout() {
            if (deadlineNanos > 0L && System.nanoTime() > deadlineNanos) {
                throw new IllegalStateException("Transaction timed out after " + timeoutSeconds + " seconds");
            }
        }

        @Nullable
        public EntityManagerAdvice findAdvice(@NonNull String txAspectId) {
            return (advices != null ? advices.get(txAspectId) : null);
        }

        @NonNull
        public EntityManagerAdvice getOrCreateAdvice(@NonNull String txAspectId) {
            if (advices != null) {
                EntityManagerAdvice existing = advices.get(txAspectId);
                if (existing != null) {
                    return existing;
                }
            }
            Function<Activity, EntityManagerAdvice> factory = getAdviceFactory(activityContext, txAspectId);
            if (factory == null) {
                throw new IllegalArgumentException("Aspect '" + txAspectId +
                        "' handling EntityManagerAdvice is not registered");
            }
            EntityManagerAdvice advice = factory.apply(activity);
            if (readOnly && !advice.isReadOnly()) {
                advice.setReadOnly(true);
            }
            if (timeoutSeconds > 0) {
                advice.setTimeoutSeconds(timeoutSeconds);
            } else if (activity != null) {
                HintParameters txHint = activity.peekHint("transactional");
                if (txHint != null) {
                    int timeout = txHint.getInt("timeout", -1);
                    if (timeout > 0) {
                        advice.setTimeoutSeconds(timeout);
                    }
                }
            }
            if (rollbackOnly) {
                advice.setRollbackOnly();
            }
            if (advices == null) {
                advices = new LinkedHashMap<>(4);
            }
            advices.put(txAspectId, advice);
            return advice;
        }

        void commitAll() {
            checkTimeout();
            if (advices == null || advices.isEmpty()) {
                return;
            }
            RuntimeException firstEx = null;
            for (EntityManagerAdvice advice : advices.values()) {
                try {
                    advice.commit();
                } catch (RuntimeException ex) {
                    if (firstEx == null) {
                        firstEx = ex;
                    }
                }
            }
            if (firstEx != null) {
                throw firstEx;
            }
        }

        void rollbackAll() {
            if (advices == null || advices.isEmpty()) {
                return;
            }
            RuntimeException firstEx = null;
            for (EntityManagerAdvice advice : advices.values()) {
                try {
                    advice.rollback();
                } catch (RuntimeException ex) {
                    if (firstEx == null) {
                        firstEx = ex;
                    }
                }
            }
            if (firstEx != null) {
                throw firstEx;
            }
        }

        void closeAll() {
            if (advices == null || advices.isEmpty()) {
                return;
            }
            for (EntityManagerAdvice advice : advices.values()) {
                try {
                    advice.close();
                } catch (RuntimeException ignored) {
                    // Best-effort cleanup for all advices in this scope
                }
            }
        }

        void flushAll() {
            if (advices == null || advices.isEmpty()) {
                return;
            }
            for (EntityManagerAdvice advice : advices.values()) {
                if (advice.isOpen() && !advice.isReadOnly() && !advice.isArbitrarilyClosed()) {
                    advice.getEntityManager().flush();
                }
            }
        }

    }

}
