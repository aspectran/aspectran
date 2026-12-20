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

import com.aspectran.utils.Assert;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Immutable definition of transaction properties (propagation, read-only,
 * timeout, executor type, isolation level, and rollback rules) used by
 * {@link SqlSessionTransactionTemplate}.
 */
public final class TransactionDefinition {

    private static final TransactionDefinition DEFAULT = builder().build();

    private static final TransactionDefinition READ_ONLY = builder().readOnly(true).build();

    private static final TransactionDefinition REQUIRES_NEW = builder().propagation(TransactionPropagation.REQUIRES_NEW).build();

    private final TransactionPropagation propagation;

    private final boolean readOnly;

    private final int timeoutSeconds;

    @Nullable
    private final ExecutorType executorType;

    @Nullable
    private final TransactionIsolationLevel isolationLevel;

    private final Set<Class<? extends Throwable>> rollbackFor;

    private final Set<Class<? extends Throwable>> noRollbackFor;

    private TransactionDefinition(@NonNull Builder builder) {
        this.propagation = builder.propagation;
        this.readOnly = builder.readOnly;
        this.timeoutSeconds = builder.timeoutSeconds;
        this.executorType = builder.executorType;
        this.isolationLevel = builder.isolationLevel;
        this.rollbackFor = (builder.rollbackFor != null ?
                Collections.unmodifiableSet(new LinkedHashSet<>(builder.rollbackFor)) : Collections.emptySet());
        this.noRollbackFor = (builder.noRollbackFor != null ?
                Collections.unmodifiableSet(new LinkedHashSet<>(builder.noRollbackFor)) : Collections.emptySet());
    }

    /**
     * Returns the default transaction definition ({@link TransactionPropagation#REQUIRED},
     * writable, no timeout).
     * @return the default definition
     */
    public static TransactionDefinition defaults() {
        return DEFAULT;
    }

    /**
     * Returns a read-only transaction definition with {@link TransactionPropagation#REQUIRED}.
     * @return a read-only definition
     */
    public static TransactionDefinition readOnly() {
        return READ_ONLY;
    }

    /**
     * Returns a writable transaction definition with {@link TransactionPropagation#REQUIRES_NEW}.
     * @return a {@code REQUIRES_NEW} definition
     */
    public static TransactionDefinition requiresNew() {
        return REQUIRES_NEW;
    }

    /**
     * Creates a new {@link Builder} initialized with default values.
     * @return a new builder
     */
    @NonNull
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns the propagation behavior.
     * @return the propagation behavior
     */
    public TransactionPropagation getPropagation() {
        return propagation;
    }

    /**
     * Returns whether to optimize/enforce the transaction as read-only.
     * @return {@code true} if read-only, {@code false} otherwise
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Returns the transaction timeout in seconds, or {@code -1} for no timeout.
     * @return the timeout in seconds
     */
    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    /**
     * Returns the optional {@link ExecutorType} override for this boundary, or {@code null}.
     * @return the executor type override, or {@code null}
     */
    @Nullable
    public ExecutorType getExecutorType() {
        return executorType;
    }

    /**
     * Returns the optional {@link TransactionIsolationLevel} override for this boundary, or {@code null}.
     * @return the isolation level override, or {@code null}
     */
    @Nullable
    public TransactionIsolationLevel getIsolationLevel() {
        return isolationLevel;
    }

    /**
     * Returns the exception classes that explicitly trigger rollback.
     * @return unmodifiable set of rollback exception classes
     */
    public Set<Class<? extends Throwable>> getRollbackFor() {
        return rollbackFor;
    }

    /**
     * Returns the exception classes that must not trigger rollback.
     * @return unmodifiable set of no-rollback exception classes
     */
    public Set<Class<? extends Throwable>> getNoRollbackFor() {
        return noRollbackFor;
    }

    /**
     * Determines whether the given exception should trigger a transaction rollback.
     * <p>Matches {@link #getNoRollbackFor()} and {@link #getRollbackFor()} by inheritance
     * depth (closest match wins). If neither matches explicitly, defaults to rolling
     * back on {@link RuntimeException} and {@link Error}.</p>
     * @param ex the thrown exception
     * @return {@code true} if the transaction should roll back, {@code false} otherwise
     */
    public boolean rollbackOn(@NonNull Throwable ex) {
        int rollbackDepth = findClosestMatchDepth(rollbackFor, ex.getClass());
        int noRollbackDepth = findClosestMatchDepth(noRollbackFor, ex.getClass());

        if (noRollbackDepth >= 0 && (rollbackDepth < 0 || noRollbackDepth <= rollbackDepth)) {
            return false;
        }
        if (rollbackDepth >= 0) {
            return true;
        }
        return (ex instanceof RuntimeException || ex instanceof Error);
    }

    private static int findClosestMatchDepth(@NonNull Set<Class<? extends Throwable>> types, Class<?> exClass) {
        int closest = -1;
        for (Class<? extends Throwable> candidate : types) {
            if (candidate.isAssignableFrom(exClass)) {
                int depth = 0;
                Class<?> current = exClass;
                while (current != null && current != candidate) {
                    current = current.getSuperclass();
                    depth++;
                }
                if (closest < 0 || depth < closest) {
                    closest = depth;
                }
            }
        }
        return closest;
    }

    /**
     * Builder for {@link TransactionDefinition}.
     */
    public static final class Builder {

        private TransactionPropagation propagation = TransactionPropagation.REQUIRED;

        private boolean readOnly;

        private int timeoutSeconds = -1;

        @Nullable
        private ExecutorType executorType;

        @Nullable
        private TransactionIsolationLevel isolationLevel;

        private Set<Class<? extends Throwable>> rollbackFor;

        private Set<Class<? extends Throwable>> noRollbackFor;

        private Builder() {
        }

        public Builder propagation(@NonNull TransactionPropagation propagation) {
            Assert.notNull(propagation, "propagation must not be null");
            this.propagation = propagation;
            return this;
        }

        public Builder readOnly(boolean readOnly) {
            this.readOnly = readOnly;
            return this;
        }

        public Builder timeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
            return this;
        }

        public Builder executorType(@Nullable ExecutorType executorType) {
            this.executorType = executorType;
            return this;
        }

        public Builder isolationLevel(@Nullable TransactionIsolationLevel isolationLevel) {
            this.isolationLevel = isolationLevel;
            return this;
        }

        @SafeVarargs
        public final Builder rollbackFor(Class<? extends Throwable>... exceptionClasses) {
            if (exceptionClasses != null) {
                if (this.rollbackFor == null) {
                    this.rollbackFor = new LinkedHashSet<>();
                }
                for (Class<? extends Throwable> exClass : exceptionClasses) {
                    if (exClass != null) {
                        this.rollbackFor.add(exClass);
                    }
                }
            }
            return this;
        }

        @SafeVarargs
        public final Builder noRollbackFor(Class<? extends Throwable>... exceptionClasses) {
            if (exceptionClasses != null) {
                if (this.noRollbackFor == null) {
                    this.noRollbackFor = new LinkedHashSet<>();
                }
                for (Class<? extends Throwable> exClass : exceptionClasses) {
                    if (exClass != null) {
                        this.noRollbackFor.add(exClass);
                    }
                }
            }
            return this;
        }

        @NonNull
        public TransactionDefinition build() {
            return new TransactionDefinition(this);
        }

    }

}
