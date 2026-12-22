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
package com.aspectran.core.component.bean;

import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.builder.HybridActivityContextBuilder;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.type.ScopeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Concurrency and lifecycle tests for the lock-free singleton fast-path in
 * {@link AbstractBeanRegistry} and {@link com.aspectran.core.component.bean.scope.SingletonScope}.
 *
 * <p>Created: 2026-12-21</p>
 */
class SingletonFastPathTest {

    @Test
    @Timeout(10)
    void testPublishedSingletonIsReadableWithoutBlockingDuringLazyWriteLock() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule eagerRule = new BeanRule();
            eagerRule.setId("eagerBean");
            eagerRule.setBeanClass(EagerBean.class);
            eagerRule.setScopeType(ScopeType.SINGLETON);
            ruleRegistry.addBeanRule(eagerRule);

            BeanRule lazyRule = new BeanRule();
            lazyRule.setId("lazyBean");
            lazyRule.setBeanClass(BlockingLazyBean.class);
            lazyRule.setScopeType(ScopeType.SINGLETON);
            lazyRule.setLazyInit(true);
            ruleRegistry.addBeanRule(lazyRule);

            // Publish eagerBean first
            EagerBean eagerInstance = beanRegistry.getBean("eagerBean");
            assertTrue(beanRegistry.hasSingleton(eagerInstance));
            assertTrue(beanRegistry.hasSingleton(EagerBean.class));
            assertTrue(beanRegistry.hasSingleton(EagerBean.class, "eagerBean"));
            assertFalse(beanRegistry.hasSingleton(EagerBean.class, "otherBean"));
            assertFalse(beanRegistry.hasSingleton(BlockingLazyBean.class));

            BlockingLazyBean.reset();

            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                // Thread 1 starts initializing lazyBean and holds SingletonScope.writeLock()
                Future<BlockingLazyBean> lazyFuture = executor.submit(() -> beanRegistry.getBean("lazyBean"));
                assertTrue(BlockingLazyBean.startedLatch.await(5, TimeUnit.SECONDS),
                        "Lazy bean should start initialization");

                // Thread 2 reads already-published eagerBean without blocking on the writeLock
                Future<EagerBean> eagerFuture = executor.submit(() -> beanRegistry.getBean("eagerBean"));
                EagerBean readDuringWriteLock = eagerFuture.get(2, TimeUnit.SECONDS);
                assertSame(eagerInstance, readDuringWriteLock);

                // Allow lazyBean initialization to finish
                BlockingLazyBean.releaseLatch.countDown();
                BlockingLazyBean lazyInstance = lazyFuture.get(5, TimeUnit.SECONDS);
                assertTrue(beanRegistry.hasSingleton(lazyInstance));
                assertTrue(beanRegistry.hasSingleton(BlockingLazyBean.class, "lazyBean"));
            }

            // Destroy eagerBean and verify fast-path cache is cleared and re-creation returns a new instance
            beanRegistry.destroySingleton(eagerInstance);
            assertFalse(beanRegistry.hasSingleton(eagerInstance));
            assertFalse(beanRegistry.hasSingleton(EagerBean.class, "eagerBean"));

            EagerBean recreated = beanRegistry.getBean("eagerBean");
            assertNotSame(eagerInstance, recreated);
        } finally {
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testConcurrentLazySingletonCreationProducesSingleInstance() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule lazyRule = new BeanRule();
            lazyRule.setId("countingLazyBean");
            lazyRule.setBeanClass(CountingLazyBean.class);
            lazyRule.setScopeType(ScopeType.SINGLETON);
            lazyRule.setLazyInit(true);
            ruleRegistry.addBeanRule(lazyRule);

            CountingLazyBean.instanceCount.set(0);

            int threads = 16;
            CountDownLatch startGate = new CountDownLatch(1);
            Set<CountingLazyBean> observed = ConcurrentHashMap.newKeySet();

            try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
                CountDownLatch done = new CountDownLatch(threads);
                for (int i = 0; i < threads; i++) {
                    executor.submit(() -> {
                        try {
                            startGate.await();
                            observed.add(beanRegistry.getBean("countingLazyBean"));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            done.countDown();
                        }
                    });
                }
                startGate.countDown();
                assertTrue(done.await(5, TimeUnit.SECONDS));
            }

            assertEquals(1, CountingLazyBean.instanceCount.get());
            assertEquals(1, observed.size());
        } finally {
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testChildThreadCanCreateUnrelatedLazySingletonDuringParentInit() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule parentRule = new BeanRule();
            parentRule.setId("lazyParent");
            parentRule.setBeanClass(SpawningParentBean.class);
            parentRule.setScopeType(ScopeType.SINGLETON);
            parentRule.setLazyInit(true);
            ruleRegistry.addBeanRule(parentRule);

            BeanRule childRule = new BeanRule();
            childRule.setId("lazyChild");
            childRule.setBeanClass(EagerBean.class);
            childRule.setScopeType(ScopeType.SINGLETON);
            childRule.setLazyInit(true);
            ruleRegistry.addBeanRule(childRule);

            SpawningParentBean.beanRegistry = beanRegistry;
            SpawningParentBean parent = beanRegistry.getBean("lazyParent");
            assertNotNull(parent.childFromSpawnedThread);
            assertSame(parent.childFromSpawnedThread, beanRegistry.getBean("lazyChild"));
        } finally {
            SpawningParentBean.beanRegistry = null;
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testConcurrentCircularLazySingletonsDetectDeadlock() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule ruleA = new BeanRule();
            ruleA.setId("circularA");
            ruleA.setBeanClass(CircularBeanA.class);
            ruleA.setScopeType(ScopeType.SINGLETON);
            ruleA.setLazyInit(true);
            ruleRegistry.addBeanRule(ruleA);

            BeanRule ruleB = new BeanRule();
            ruleB.setId("circularB");
            ruleB.setBeanClass(CircularBeanB.class);
            ruleB.setScopeType(ScopeType.SINGLETON);
            ruleB.setLazyInit(true);
            ruleRegistry.addBeanRule(ruleB);

            CircularHelper.reset(beanRegistry);

            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<?> f1 = executor.submit(() -> beanRegistry.getBean("circularA"));
                Future<?> f2 = executor.submit(() -> beanRegistry.getBean("circularB"));

                int deadlockExceptions = 0;
                for (Future<?> f : new Future<?>[] { f1, f2 }) {
                    try {
                        f.get(5, TimeUnit.SECONDS);
                    } catch (ExecutionException e) {
                        if (e.getCause() instanceof BeanCreationException) {
                            deadlockExceptions++;
                        }
                    }
                }
                assertTrue(deadlockExceptions >= 1,
                        "At least one thread must fail fast with BeanCreationException on AB-BA cycle");
            }
        } finally {
            CircularHelper.beanRegistry = null;
            builder.destroy();
        }
    }

    public static class EagerBean {
    }

    public static class SpawningParentBean {
        static volatile BeanRegistry beanRegistry;
        final EagerBean childFromSpawnedThread;

        public SpawningParentBean() throws Exception {
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<EagerBean> future = executor.submit(() -> beanRegistry.getBean("lazyChild"));
                this.childFromSpawnedThread = future.get(5, TimeUnit.SECONDS);
            }
        }
    }

    static class CircularHelper {
        static volatile BeanRegistry beanRegistry;
        static volatile CountDownLatch readyLatch;

        static void reset(BeanRegistry registry) {
            beanRegistry = registry;
            readyLatch = new CountDownLatch(2);
        }

        static void awaitBothStarted() throws InterruptedException {
            readyLatch.countDown();
            if (!readyLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for both circular beans to start");
            }
        }
    }

    public static class CircularBeanA {
        public CircularBeanA() throws Exception {
            CircularHelper.awaitBothStarted();
            CircularHelper.beanRegistry.getBean("circularB");
        }
    }

    public static class CircularBeanB {
        public CircularBeanB() throws Exception {
            CircularHelper.awaitBothStarted();
            CircularHelper.beanRegistry.getBean("circularA");
        }
    }

    public static class BlockingLazyBean {
        static volatile CountDownLatch startedLatch = new CountDownLatch(1);
        static volatile CountDownLatch releaseLatch = new CountDownLatch(1);

        static void reset() {
            startedLatch = new CountDownLatch(1);
            releaseLatch = new CountDownLatch(1);
        }

        public BlockingLazyBean() {
            startedLatch.countDown();
            try {
                if (!releaseLatch.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting for releaseLatch");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        }
    }

    public static class CountingLazyBean {
        static final AtomicInteger instanceCount = new AtomicInteger();

        public CountingLazyBean() {
            instanceCount.incrementAndGet();
        }
    }

}
