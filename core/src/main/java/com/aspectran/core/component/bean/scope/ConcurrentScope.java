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
package com.aspectran.core.component.bean.scope;

import com.aspectran.core.component.bean.BeanCreationException;
import com.aspectran.core.component.bean.BeanInstance;
import com.aspectran.core.context.rule.BeanRule;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Extension of {@link Scope} for thread-safe scopes that support lock-free
 * fast-path reads of published beans and per-bean creation locking with
 * deadlock detection.
 *
 * <p>Created: 2026-12-22</p>
 */
public interface ConcurrentScope extends Scope {

    /**
     * Returns the storage lock protecting this scope's internal structures.
     * @return the scope lock (never {@code null})
     */
    @NonNull
    ReadWriteLock getScopeLock();

    /**
     * Performs a lock-free lookup for a fully initialized scoped bean instance.
     * @param beanRule the bean rule to look up
     * @return the cached bean instance, or {@code null} if not yet published
     */
    @Nullable
    BeanInstance getBeanInstanceFast(@NonNull BeanRule beanRule);

    /**
     * Publishes a fully initialized bean instance to the lock-free lookup cache.
     * Must only be called after instantiation, autowiring, and initialization have completed.
     * @param beanRule the bean rule
     * @param beanInstance the fully initialized bean instance
     */
    void publishBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance);

    /**
     * Acquires the per-bean creation lock for the specified {@link BeanRule},
     * detecting cross-thread wait-for cycles before blocking.
     * @param beanRule the bean rule being created or looked up
     * @return the acquired reentrant lock, which the caller must release via
     *         {@link #unlockForCreation(BeanRule, ReentrantLock)} in a {@code finally} block
     * @throws BeanCreationException if acquiring the lock would create a cross-thread deadlock cycle
     */
    @NonNull
    ReentrantLock lockForCreation(@NonNull BeanRule beanRule);

    /**
     * Releases the per-bean creation lock previously acquired via
     * {@link #lockForCreation(BeanRule)} and cleans up any unreferenced lock state.
     * @param beanRule the bean rule associated with the lock
     * @param lock the reentrant lock to release
     */
    default void unlockForCreation(@NonNull BeanRule beanRule, @NonNull ReentrantLock lock) {
        lock.unlock();
    }

}
