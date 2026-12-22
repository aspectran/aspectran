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

import com.aspectran.core.activity.InstantActivity;
import com.aspectran.core.adapter.AbstractSessionAdapter;
import com.aspectran.core.adapter.DefaultSessionAdapter;
import com.aspectran.core.adapter.SessionAdapter;
import com.aspectran.core.component.bean.scope.SessionScope;
import com.aspectran.core.component.session.DefaultSessionManager;
import com.aspectran.core.component.session.Session;
import com.aspectran.core.component.session.SessionAgent;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.builder.HybridActivityContextBuilder;
import com.aspectran.core.context.config.SessionManagerConfig;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.type.ScopeType;
import com.aspectran.utils.ExceptionUtils;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Collections;
import java.util.Enumeration;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Concurrency and deadlock detection tests for {@link com.aspectran.core.component.bean.scope.SessionScope}
 * in {@link AbstractBeanRegistry}.
 *
 * <p>Created: 2026-12-22</p>
 */
class SessionScopeConcurrencyTest {

    @Test
    @Timeout(10)
    void testPublishedSessionBeanReadableWithoutBlockingDuringOtherSessionBeanInit() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        DefaultSessionManager sessionManager = createSessionManager(context);
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule eagerRule = new BeanRule();
            eagerRule.setId("sessionEagerBean");
            eagerRule.setBeanClass(EagerSessionBean.class);
            eagerRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(eagerRule);

            BeanRule lazyRule = new BeanRule();
            lazyRule.setId("sessionLazyBean");
            lazyRule.setBeanClass(BlockingSessionBean.class);
            lazyRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(lazyRule);

            SessionAdapter sessionAdapter = new DefaultSessionAdapter(new SessionAgent(sessionManager));
            EagerSessionBean eagerInstance = runInSession(context, sessionAdapter,
                    () -> beanRegistry.getBean("sessionEagerBean"));
            assertNotNull(eagerInstance);

            BlockingSessionBean.reset();

            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<BlockingSessionBean> lazyFuture = executor.submit(() ->
                        runInSession(context, sessionAdapter, () -> beanRegistry.getBean("sessionLazyBean")));
                assertTrue(BlockingSessionBean.startedLatch.await(5, TimeUnit.SECONDS),
                        "Session bean initialization should start");

                Future<EagerSessionBean> eagerFuture = executor.submit(() ->
                        runInSession(context, sessionAdapter, () -> beanRegistry.getBean("sessionEagerBean")));
                EagerSessionBean readDuringInit = eagerFuture.get(2, TimeUnit.SECONDS);
                assertSame(eagerInstance, readDuringInit);

                BlockingSessionBean.releaseLatch.countDown();
                assertNotNull(lazyFuture.get(5, TimeUnit.SECONDS));
            }
        } finally {
            sessionManager.destroy();
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testConcurrentSameSessionBeanCreationProducesSingleInstance() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        DefaultSessionManager sessionManager = createSessionManager(context);
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule countingRule = new BeanRule();
            countingRule.setId("countingSessionBean");
            countingRule.setBeanClass(CountingSessionBean.class);
            countingRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(countingRule);

            CountingSessionBean.instanceCount.set(0);
            SessionAdapter sessionAdapter = new DefaultSessionAdapter(new SessionAgent(sessionManager));

            int threads = 16;
            CountDownLatch startGate = new CountDownLatch(1);
            Set<CountingSessionBean> observed = ConcurrentHashMap.newKeySet();

            try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
                CountDownLatch done = new CountDownLatch(threads);
                for (int i = 0; i < threads; i++) {
                    executor.submit(() -> {
                        try {
                            startGate.await();
                            CountingSessionBean bean = runInSession(context, sessionAdapter,
                                    () -> beanRegistry.getBean("countingSessionBean"));
                            observed.add(bean);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        } finally {
                            done.countDown();
                        }
                    });
                }
                startGate.countDown();
                assertTrue(done.await(5, TimeUnit.SECONDS));
            }

            assertEquals(1, CountingSessionBean.instanceCount.get());
            assertEquals(1, observed.size());
        } finally {
            sessionManager.destroy();
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testConcurrentDistinctAdaptersForSameSessionCreateSingleSessionScope() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        DefaultSessionManager sessionManager = createSessionManager(context);
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule countingRule = new BeanRule();
            countingRule.setId("countingSessionBean");
            countingRule.setBeanClass(CountingSessionBean.class);
            countingRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(countingRule);

            CountingSessionBean.instanceCount.set(0);
            Session sharedSession = sessionManager.createSession("shared-session-id");

            int threads = 16;
            CountDownLatch startGate = new CountDownLatch(1);
            Set<CountingSessionBean> observedBeans = ConcurrentHashMap.newKeySet();
            Set<SessionScope> observedScopes = ConcurrentHashMap.newKeySet();

            try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
                CountDownLatch done = new CountDownLatch(threads);
                for (int i = 0; i < threads; i++) {
                    executor.submit(() -> {
                        SessionAdapter perRequestAdapter = new DirectSessionAdapter(sharedSession);
                        try {
                            startGate.await();
                            CountingSessionBean bean = runInSession(context, perRequestAdapter, () -> {
                                observedScopes.add(perRequestAdapter.getSessionScope(true));
                                return beanRegistry.getBean("countingSessionBean");
                            });
                            observedBeans.add(bean);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        } finally {
                            done.countDown();
                        }
                    });
                }
                startGate.countDown();
                assertTrue(done.await(5, TimeUnit.SECONDS));
            }

            assertEquals(1, observedScopes.size());
            assertEquals(1, CountingSessionBean.instanceCount.get());
            assertEquals(1, observedBeans.size());
        } finally {
            sessionManager.destroy();
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testDifferentSessionsDoNotBlockEachOther() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        DefaultSessionManager sessionManager = createSessionManager(context);
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule blockingRule = new BeanRule();
            blockingRule.setId("sessionBlocking");
            blockingRule.setBeanClass(BlockingSessionBean.class);
            blockingRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(blockingRule);

            BeanRule fastRule = new BeanRule();
            fastRule.setId("sessionFast");
            fastRule.setBeanClass(EagerSessionBean.class);
            fastRule.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(fastRule);

            SessionAdapter session1 = new DefaultSessionAdapter(new SessionAgent(sessionManager));
            SessionAdapter session2 = new DefaultSessionAdapter(new SessionAgent(sessionManager));

            BlockingSessionBean.reset();

            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<BlockingSessionBean> f1 = executor.submit(() ->
                        runInSession(context, session1, () -> beanRegistry.getBean("sessionBlocking")));
                assertTrue(BlockingSessionBean.startedLatch.await(5, TimeUnit.SECONDS));

                Future<EagerSessionBean> f2 = executor.submit(() ->
                        runInSession(context, session2, () -> beanRegistry.getBean("sessionFast")));
                EagerSessionBean s2Bean = f2.get(2, TimeUnit.SECONDS);
                assertNotNull(s2Bean);

                BlockingSessionBean.releaseLatch.countDown();
                assertNotNull(f1.get(5, TimeUnit.SECONDS));

                EagerSessionBean s1Bean = runInSession(context, session1, () -> beanRegistry.getBean("sessionFast"));
                assertNotSame(s1Bean, s2Bean);
            }
        } finally {
            sessionManager.destroy();
            builder.destroy();
        }
    }

    @Test
    @Timeout(10)
    void testConcurrentCircularSessionBeansDetectDeadlock() throws Exception {
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        ActivityContext context = builder.build();
        DefaultSessionManager sessionManager = createSessionManager(context);
        try {
            DefaultBeanRegistry beanRegistry = (DefaultBeanRegistry) context.getBeanRegistry();
            BeanRuleRegistry ruleRegistry = beanRegistry.getBeanRuleRegistry();

            BeanRule ruleA = new BeanRule();
            ruleA.setId("sessionCircularA");
            ruleA.setBeanClass(SessionCircularA.class);
            ruleA.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(ruleA);

            BeanRule ruleB = new BeanRule();
            ruleB.setId("sessionCircularB");
            ruleB.setBeanClass(SessionCircularB.class);
            ruleB.setScopeType(ScopeType.SESSION);
            ruleRegistry.addBeanRule(ruleB);

            SessionAdapter sessionAdapter = new DefaultSessionAdapter(new SessionAgent(sessionManager));
            SessionCircularHelper.reset(beanRegistry);

            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<?> f1 = executor.submit(() ->
                        runInSession(context, sessionAdapter, () -> beanRegistry.getBean("sessionCircularA")));
                Future<?> f2 = executor.submit(() ->
                        runInSession(context, sessionAdapter, () -> beanRegistry.getBean("sessionCircularB")));

                int deadlockExceptions = 0;
                for (Future<?> f : new Future<?>[] { f1, f2 }) {
                    try {
                        f.get(5, TimeUnit.SECONDS);
                    } catch (ExecutionException e) {
                        if (ExceptionUtils.getRootCause(e) instanceof BeanCreationException) {
                            deadlockExceptions++;
                        }
                    }
                }
                assertTrue(deadlockExceptions >= 1,
                        "At least one thread must fail fast with BeanCreationException on AB-BA session bean cycle");
            }
        } finally {
            SessionCircularHelper.beanRegistry = null;
            sessionManager.destroy();
            builder.destroy();
        }
    }

    private <V> V runInSession(ActivityContext context, SessionAdapter sessionAdapter,
                               InstantActivityAction<V> action) throws Exception {
        InstantActivity activity = new InstantActivity(context);
        activity.setSessionAdapter(sessionAdapter);
        return activity.perform(action::run);
    }

    @NonNull
    private DefaultSessionManager createSessionManager(ActivityContext context) throws Exception {
        SessionManagerConfig config = new SessionManagerConfig();
        config.setRouteId("t0");
        DefaultSessionManager sessionManager = new DefaultSessionManager();
        sessionManager.setActivityContext(context);
        sessionManager.setSessionManagerConfig(config);
        sessionManager.initialize();
        return sessionManager;
    }

    @FunctionalInterface
    private interface InstantActivityAction<V> {
        V run() throws Exception;
    }

    public static class EagerSessionBean {
    }

    public static class CountingSessionBean {
        static final AtomicInteger instanceCount = new AtomicInteger();

        public CountingSessionBean() {
            instanceCount.incrementAndGet();
        }
    }

    public static class BlockingSessionBean {
        static volatile CountDownLatch startedLatch = new CountDownLatch(1);
        static volatile CountDownLatch releaseLatch = new CountDownLatch(1);

        static void reset() {
            startedLatch = new CountDownLatch(1);
            releaseLatch = new CountDownLatch(1);
        }

        public BlockingSessionBean() {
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

    static class SessionCircularHelper {
        static volatile BeanRegistry beanRegistry;
        static volatile CountDownLatch readyLatch;

        static void reset(BeanRegistry registry) {
            beanRegistry = registry;
            readyLatch = new CountDownLatch(2);
        }

        static void awaitBothStarted() throws InterruptedException {
            readyLatch.countDown();
            if (!readyLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for both circular session beans to start");
            }
        }
    }

    public static class SessionCircularA {
        public SessionCircularA() throws Exception {
            SessionCircularHelper.awaitBothStarted();
            SessionCircularHelper.beanRegistry.getBean("sessionCircularB");
        }
    }

    public static class SessionCircularB {
        public SessionCircularB() throws Exception {
            SessionCircularHelper.awaitBothStarted();
            SessionCircularHelper.beanRegistry.getBean("sessionCircularA");
        }
    }

    private static class DirectSessionAdapter extends AbstractSessionAdapter {
        private final Session session;

        DirectSessionAdapter(Session session) {
            super(session);
            this.session = session;
        }

        @Override
        public String getId() {
            return session.getId();
        }

        @Override
        public long getCreationTime() {
            return session.getCreationTime();
        }

        @Override
        public long getLastAccessedTime() {
            return session.getLastAccessedTime();
        }

        @Override
        public void setMaxInactiveInterval(int interval) {
            session.setMaxInactiveInterval(interval);
        }

        @Override
        public int getMaxInactiveInterval() {
            return session.getMaxInactiveInterval();
        }

        @Override
        public Enumeration<String> getAttributeNames() {
            return Collections.enumeration(session.getAttributeNames());
        }

        @Override
        public <T> T getAttribute(String name) {
            return session.getAttribute(name);
        }

        @Override
        public void setAttribute(String name, Object value) {
            session.setAttribute(name, value);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T setAttributeIfAbsent(String name, T value) {
            if (value != null) {
                return (T) session.setAttributeIfAbsent(name, value);
            }
            return getAttribute(name);
        }

        @Override
        public void removeAttribute(String name) {
            session.removeAttribute(name);
        }

        @Override
        public void invalidate() {
            session.invalidate();
        }

        @Override
        public boolean isValid() {
            return session.isValid();
        }

        @Override
        public boolean isNew() {
            return session.isNew();
        }

        @Override
        public String changeSessionId() {
            return session.getId();
        }
    }

}
