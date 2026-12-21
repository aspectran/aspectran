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
import com.aspectran.core.context.rule.type.ScopeType;
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * A {@link Scope} implementation that stores one shared instance per bean
 * definition for the lifetime of the application.
 * <p>This scope is thread-safe and uses a lock-free fast-path lookup cache
 * for fully initialized singletons, per-bean creation locks with cycle
 * detection so initializing one singleton never blocks or deadlocks unrelated
 * singletons, and a storage {@link ReadWriteLock} solely to protect internal
 * map mutations.</p>
 */
public final class SingletonScope extends AbstractScope {

    private final ReadWriteLock scopeLock = new ReentrantReadWriteLock();

    private final ConcurrentMap<BeanRule, BeanInstance> fastLookupCache = new ConcurrentHashMap<>();

    private final ConcurrentMap<BeanRule, CreationLock> creationLocks = new ConcurrentHashMap<>();

    private final ConcurrentMap<Thread, BeanRule> waitingFor = new ConcurrentHashMap<>();

    public SingletonScope() {
    }

    @Override
    @NonNull
    public ScopeType getScopeType() {
        return ScopeType.SINGLETON;
    }

    @Override
    @NonNull
    public ReadWriteLock getScopeLock() {
        return scopeLock;
    }

    /**
     * Performs a lock-free lookup for a fully initialized singleton bean instance.
     * @param beanRule the bean rule to look up
     * @return the cached bean instance, or {@code null} if not yet published
     */
    @Nullable
    public BeanInstance getBeanInstanceFast(@NonNull BeanRule beanRule) {
        return fastLookupCache.get(beanRule);
    }

    /**
     * Publishes a fully initialized singleton bean instance to the lock-free lookup cache.
     * Must only be called after instantiation, autowiring, and initialization have completed.
     * @param beanRule the bean rule
     * @param beanInstance the fully initialized bean instance
     */
    public void publishBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        Assert.notNull(beanRule, "beanRule must not be null");
        Assert.notNull(beanInstance, "beanInstance must not be null");
        fastLookupCache.put(beanRule, beanInstance);
    }

    /**
     * Acquires the per-bean creation lock for the specified {@link BeanRule},
     * detecting cross-thread wait-for cycles before blocking.
     * @param beanRule the bean rule being created or looked up
     * @return the acquired reentrant lock, which the caller must unlock in a {@code finally} block
     * @throws BeanCreationException if acquiring the lock would create a cross-thread deadlock cycle
     */
    @NonNull
    public ReentrantLock lockForCreation(@NonNull BeanRule beanRule) {
        Assert.notNull(beanRule, "beanRule must not be null");
        CreationLock lock = creationLocks.computeIfAbsent(beanRule, k -> new CreationLock());
        if (lock.tryLock()) {
            return lock;
        }
        Thread currentThread = Thread.currentThread();
        waitingFor.put(currentThread, beanRule);
        try {
            detectDeadlock(beanRule, currentThread);
            lock.lock();
            return lock;
        } finally {
            waitingFor.remove(currentThread, beanRule);
        }
    }

    private void detectDeadlock(@NonNull BeanRule targetRule, @NonNull Thread currentThread) {
        BeanRule currRule = targetRule;
        Set<Thread> visited = null;
        while (currRule != null) {
            CreationLock lock = creationLocks.get(currRule);
            Thread owner = (lock != null ? lock.getOwner() : null);
            if (owner == null) {
                return;
            }
            if (owner == currentThread) {
                throw new BeanCreationException(targetRule,
                        "Deadlock detected while waiting to create singleton bean (concurrent circular dependency across threads)");
            }
            if (visited == null) {
                visited = new HashSet<>(4);
            }
            if (!visited.add(owner)) {
                return;
            }
            currRule = waitingFor.get(owner);
        }
    }

    @Override
    @Nullable
    public BeanInstance getBeanInstance(@NonNull BeanRule beanRule) {
        scopeLock.readLock().lock();
        try {
            return super.getBeanInstance(beanRule);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Override
    public void putBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        scopeLock.writeLock().lock();
        try {
            super.putBeanInstance(beanRule, beanInstance);
        } finally {
            scopeLock.writeLock().unlock();
        }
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
    public boolean containsBeanRule(@NonNull BeanRule beanRule) {
        scopeLock.readLock().lock();
        try {
            return super.containsBeanRule(beanRule);
        } finally {
            scopeLock.readLock().unlock();
        }
    }

    @Override
    public void destroy(@NonNull Object bean) throws Exception {
        scopeLock.writeLock().lock();
        try {
            BeanRule beanRule = super.getBeanRuleByInstance(bean);
            if (beanRule != null) {
                fastLookupCache.remove(beanRule);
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
            super.destroy();
        } finally {
            scopeLock.writeLock().unlock();
        }
    }

    private static final class CreationLock extends ReentrantLock {

        @Override
        @Nullable
        protected Thread getOwner() {
            return super.getOwner();
        }

    }

}
