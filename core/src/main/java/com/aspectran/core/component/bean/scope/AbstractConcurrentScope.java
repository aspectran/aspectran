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
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Abstract base implementation of {@link ConcurrentScope} for thread-safe scopes
 * (such as {@link SingletonScope} and {@link SessionScope}) that may be accessed
 * concurrently by multiple threads.
 * <p>Provides:
 * <ul>
 *   <li>A lock-free fast-path lookup cache ({@code fastLookupCache}) for fully initialized beans.</li>
 *   <li>Per-bean {@link ReentrantLock} creation locks with cross-thread wait-for cycle
 *       detection so creating one bean never blocks or deadlocks unrelated beans.</li>
 *   <li>A storage {@link ReadWriteLock} solely protecting internal map mutations.</li>
 * </ul>
 * Subclasses may customize key normalization by overriding {@link #resolveLookupKey(BeanRule)}
 * and the {@code *Internal} / lifecycle hook methods.</p>
 *
 * <p>Created: 2026-12-22</p>
 */
public abstract class AbstractConcurrentScope extends AbstractScope implements ConcurrentScope {

    private final ReadWriteLock scopeLock = new ReentrantReadWriteLock();

    private final ConcurrentMap<Object, BeanInstance> fastLookupCache = new ConcurrentHashMap<>();

    private final ConcurrentMap<Object, CreationLock> creationLocks = new ConcurrentHashMap<>();

    private final ConcurrentMap<Thread, Object> waitingFor = new ConcurrentHashMap<>();

    protected AbstractConcurrentScope() {
    }

    @Override
    @NonNull
    public ReadWriteLock getScopeLock() {
        return scopeLock;
    }

    /**
     * Resolves the canonical key used to index fast-path cache entries and
     * per-bean creation locks for the given {@link BeanRule}.
     * <p>The default implementation returns {@code beanRule} itself.</p>
     * @param beanRule the bean rule
     * @return the canonical lookup key (must be non-null and suitable as a map key)
     */
    @NonNull
    protected Object resolveLookupKey(@NonNull BeanRule beanRule) {
        return beanRule;
    }

    @Override
    @Nullable
    public BeanInstance getBeanInstanceFast(@NonNull BeanRule beanRule) {
        return fastLookupCache.get(resolveLookupKey(beanRule));
    }

    @Override
    public void publishBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        Assert.notNull(beanRule, "beanRule must not be null");
        Assert.notNull(beanInstance, "beanInstance must not be null");
        scopeLock.readLock().lock();
        try {
            if (containsBeanRuleInternal(beanRule)) {
                fastLookupCache.put(resolveLookupKey(beanRule), beanInstance);
            }
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Override
    @NonNull
    public ReentrantLock lockForCreation(@NonNull BeanRule beanRule) {
        Assert.notNull(beanRule, "beanRule must not be null");
        Object key = resolveLookupKey(beanRule);
        CreationLock lock = creationLocks.computeIfAbsent(key, k -> new CreationLock());
        if (lock.tryLock()) {
            return lock;
        }
        Thread currentThread = Thread.currentThread();
        waitingFor.put(currentThread, key);
        try {
            detectDeadlock(key, beanRule, currentThread);
            lock.lock();
            return lock;
        } finally {
            waitingFor.remove(currentThread, key);
        }
    }

    private void detectDeadlock(
            @NonNull Object targetKey, @NonNull BeanRule targetRule, @NonNull Thread currentThread) {
        Object currKey = targetKey;
        Set<Thread> visited = null;
        while (currKey != null) {
            CreationLock lock = creationLocks.get(currKey);
            Thread owner = (lock != null ? lock.getOwner() : null);
            if (owner == null) {
                return;
            }
            if (owner == currentThread) {
                throw new BeanCreationException(targetRule,
                        "Deadlock detected while waiting to create " +
                                getScopeType().toString().toLowerCase() +
                                "-scoped bean (concurrent circular dependency across threads)");
            }
            if (visited == null) {
                visited = new HashSet<>(4);
            }
            if (!visited.add(owner)) {
                return;
            }
            currKey = waitingFor.get(owner);
        }
    }

    @Override
    @Nullable
    public final BeanInstance getBeanInstance(@NonNull BeanRule beanRule) {
        scopeLock.readLock().lock();
        try {
            return getBeanInstanceInternal(beanRule);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Nullable
    protected BeanInstance getBeanInstanceInternal(@NonNull BeanRule beanRule) {
        return super.getBeanInstance(beanRule);
    }

    @Override
    public final void putBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        scopeLock.writeLock().lock();
        try {
            putBeanInstanceInternal(beanRule, beanInstance);
        } finally {
            scopeLock.writeLock().unlock();
        }
    }

    protected void putBeanInstanceInternal(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        super.putBeanInstance(beanRule, beanInstance);
    }

    @Override
    @Nullable
    public BeanRule getBeanRuleByInstance(@NonNull Object bean) {
        scopeLock.readLock().lock();
        try {
            return super.getBeanRuleByInstance(bean);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Override
    public boolean hasInstance(@NonNull Object bean) {
        scopeLock.readLock().lock();
        try {
            return super.hasInstance(bean);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Override
    public final boolean containsBeanRule(@NonNull BeanRule beanRule) {
        scopeLock.readLock().lock();
        try {
            return containsBeanRuleInternal(beanRule);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    protected boolean containsBeanRuleInternal(@NonNull BeanRule beanRule) {
        return super.containsBeanRule(beanRule);
    }

    /**
     * Hook invoked under {@code scopeLock.writeLock()} right before a single bean
     * is removed from the backing map.
     * @param beanRule the bean rule being removed
     */
    protected void onBeanRemoved(@NonNull BeanRule beanRule) {
    }

    /**
     * Hook invoked under {@code scopeLock.writeLock()} right before all beans
     * in the scope are destroyed and cleared.
     */
    protected void onScopeCleared() {
    }

    @Override
    public void destroy(@NonNull Object bean) throws Exception {
        scopeLock.writeLock().lock();
        try {
            BeanRule beanRule = super.getBeanRuleByInstance(bean);
            if (beanRule != null) {
                fastLookupCache.remove(resolveLookupKey(beanRule));
                onBeanRemoved(beanRule);
            }
            super.destroy(bean);
        } finally {
            scopeLock.writeLock().unlock();
        }
    }

    @Override
    public void destroy() {
        scopeLock.writeLock().lock();
        try {
            fastLookupCache.clear();
            creationLocks.clear();
            waitingFor.clear();
            onScopeCleared();
            super.destroy();
        } finally {
            scopeLock.writeLock().unlock();
        }
    }

    private static final class CreationLock extends ReentrantLock {

        @Serial
        private static final long serialVersionUID = 8560177391387287950L;

        @Override
        @Nullable
        protected Thread getOwner() {
            return super.getOwner();
        }

    }

}
