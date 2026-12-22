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

import com.aspectran.core.component.bean.BeanInstance;
import com.aspectran.core.component.bean.ablility.DisposableBean;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.type.ScopeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for bean scope implementations.
 *
 * <p>Created: 2026. 10. 05</p>
 */
class ScopeTest {

    private static final List<String> destroyLog = new ArrayList<>();

    @BeforeEach
    void setUp() {
        destroyLog.clear();
    }

    @Test
    void testRequestScope() {
        Scope scope = new RequestScope();
        assertEquals(ScopeType.REQUEST, scope.getScopeType());
        assertFalse(scope instanceof ConcurrentScope);

        BeanRule rule = new BeanRule();
        rule.setId("testBean");
        SampleBean bean = new SampleBean("testBean");
        BeanInstance instance = BeanInstance.forProduct(bean);

        scope.putBeanInstance(rule, instance);
        assertTrue(scope.containsBeanRule(rule));
        assertTrue(scope.hasInstance(bean));
        assertSame(instance, scope.getBeanInstance(rule));
        assertSame(rule, scope.getBeanRuleByInstance(bean));
    }

    @Test
    void testSingletonScopeBasic() {
        SingletonScope scope = new SingletonScope();
        assertEquals(ScopeType.SINGLETON, scope.getScopeType());
        assertNotNull(scope.getScopeLock());

        BeanRule rule = new BeanRule();
        rule.setId("singletonBean");
        SampleBean bean = new SampleBean("singletonBean");
        BeanInstance instance = BeanInstance.forProduct(bean);

        scope.putBeanInstance(rule, instance);
        assertTrue(scope.containsBeanRule(rule));
        assertTrue(scope.hasInstance(bean));

        BeanRule otherRule = new BeanRule();
        otherRule.setId("otherBean");
        assertFalse(scope.containsAnyBeanRule(new BeanRule[] { otherRule }));
        assertTrue(scope.containsAnyBeanRule(new BeanRule[] { otherRule, rule }));

        scope.publishBeanInstance(rule, instance);
        assertTrue(scope.containsAnyBeanRule(new BeanRule[] { otherRule, rule }));
    }

    @Test
    void testSingletonScopeFastLookupCache() throws Exception {
        SingletonScope scope = new SingletonScope();
        BeanRule rule = new BeanRule();
        rule.setId("fastBean");
        SampleBean bean = new SampleBean("fastBean");
        BeanInstance instance = BeanInstance.forProduct(bean);

        // putBeanInstance alone must NOT expose a partially initialized bean in the fast cache
        scope.putBeanInstance(rule, instance);
        assertNull(scope.getBeanInstanceFast(rule));

        // Explicit publish makes it available via lock-free fast lookup
        scope.publishBeanInstance(rule, instance);
        assertSame(instance, scope.getBeanInstanceFast(rule));

        // Single-bean destroy clears both the scope map and the fast lookup cache
        scope.destroy(bean);
        assertNull(scope.getBeanInstanceFast(rule));
        assertNull(scope.getBeanInstance(rule));
        assertEquals(List.of("destroyed:fastBean"), destroyLog);

        // Full scope destroy also clears the fast lookup cache
        BeanRule rule2 = new BeanRule();
        rule2.setId("fastBean2");
        SampleBean bean2 = new SampleBean("fastBean2");
        BeanInstance instance2 = BeanInstance.forProduct(bean2);
        scope.putBeanInstance(rule2, instance2);
        scope.publishBeanInstance(rule2, instance2);
        assertSame(instance2, scope.getBeanInstanceFast(rule2));

        scope.destroy();
        assertNull(scope.getBeanInstanceFast(rule2));
        assertEquals(List.of("destroyed:fastBean", "destroyed:fastBean2"), destroyLog);
    }

    @Test
    void testSingleBeanDestroySuccess() throws Exception {
        SingletonScope scope = new SingletonScope();
        BeanRule rule = new BeanRule();
        rule.setId("bean1");
        SampleBean bean = new SampleBean("bean1");
        BeanInstance instance = BeanInstance.forProduct(bean);

        scope.putBeanInstance(rule, instance);
        assertTrue(scope.hasInstance(bean));

        scope.destroy(bean);
        assertFalse(scope.hasInstance(bean));
        assertNull(scope.getBeanInstance(rule));
        assertEquals(List.of("destroyed:bean1"), destroyLog);
    }

    @Test
    void testSingleBeanDestroyFailureStillRemovesFromScope() {
        SingletonScope scope = new SingletonScope();
        BeanRule rule = new BeanRule();
        rule.setId("failingBean");
        FailingBean bean = new FailingBean("failingBean");
        BeanInstance instance = BeanInstance.forProduct(bean);

        scope.putBeanInstance(rule, instance);
        assertTrue(scope.hasInstance(bean));

        assertThrows(RuntimeException.class, () -> scope.destroy(bean));
        // Even if destroy fails with exception, the bean must be removed from the scope
        assertFalse(scope.hasInstance(bean));
        assertNull(scope.getBeanInstance(rule));
    }

    @Test
    void testDestroyAllWithReverseOrderAndLazyDestroy() {
        SingletonScope scope = new SingletonScope();

        // Bean 1 (non-lazy)
        BeanRule rule1 = new BeanRule();
        rule1.setId("bean1");
        SampleBean bean1 = new SampleBean("bean1");
        scope.putBeanInstance(rule1, BeanInstance.forProduct(bean1));

        // Bean 2 (lazy-destroy)
        BeanRule rule2 = new BeanRule();
        rule2.setId("lazyBean2");
        rule2.setLazyDestroy(true);
        SampleBean bean2 = new SampleBean("lazyBean2");
        scope.putBeanInstance(rule2, BeanInstance.forProduct(bean2));

        // Bean 3 (non-lazy)
        BeanRule rule3 = new BeanRule();
        rule3.setId("bean3");
        SampleBean bean3 = new SampleBean("bean3");
        scope.putBeanInstance(rule3, BeanInstance.forProduct(bean3));

        // Bean 4 (lazy-destroy)
        BeanRule rule4 = new BeanRule();
        rule4.setId("lazyBean4");
        rule4.setLazyDestroy(true);
        SampleBean bean4 = new SampleBean("lazyBean4");
        scope.putBeanInstance(rule4, BeanInstance.forProduct(bean4));

        scope.destroy();

        // Expected:
        // Step 1: non-lazy destroyed in reverse creation order -> bean3, bean1
        // Step 2: lazy destroyed in reverse creation order -> lazyBean4, lazyBean2
        List<String> expected = List.of(
                "destroyed:bean3",
                "destroyed:bean1",
                "destroyed:lazyBean4",
                "destroyed:lazyBean2"
        );
        assertEquals(expected, destroyLog);

        assertFalse(scope.hasInstance(bean1));
        assertFalse(scope.hasInstance(bean2));
        assertFalse(scope.hasInstance(bean3));
        assertFalse(scope.hasInstance(bean4));
    }

    @Test
    void testDestroyAllContinuesOnError() {
        SingletonScope scope = new SingletonScope();

        BeanRule rule1 = new BeanRule();
        rule1.setId("bean1");
        SampleBean bean1 = new SampleBean("bean1");
        scope.putBeanInstance(rule1, BeanInstance.forProduct(bean1));

        BeanRule rule2 = new BeanRule();
        rule2.setId("failingBean");
        FailingBean bean2 = new FailingBean("failingBean");
        scope.putBeanInstance(rule2, BeanInstance.forProduct(bean2));

        BeanRule rule3 = new BeanRule();
        rule3.setId("bean3");
        SampleBean bean3 = new SampleBean("bean3");
        scope.putBeanInstance(rule3, BeanInstance.forProduct(bean3));

        // Should not throw, logs error and continues
        scope.destroy();

        List<String> expected = List.of(
                "destroyed:bean3",
                "destroyed:bean1"
        );
        assertEquals(expected, destroyLog);
        assertFalse(scope.hasInstance(bean1));
        assertFalse(scope.hasInstance(bean2));
        assertFalse(scope.hasInstance(bean3));
    }

    @Test
    void testSessionScopeMatchingRule() {
        SessionScope scope = new SessionScope();
        assertEquals(ScopeType.SESSION, scope.getScopeType());
        assertNotNull(scope.getScopeLock());

        // Rule with ID
        BeanRule ruleWithId = new BeanRule();
        ruleWithId.setId("sessionBean");
        SampleBean bean1 = new SampleBean("sessionBean");
        BeanInstance instance1 = BeanInstance.forProduct(bean1);
        scope.putBeanInstance(ruleWithId, instance1);

        // Another rule instance with the same ID (e.g. from different classloader / deserialized)
        BeanRule duplicateRuleWithId = new BeanRule();
        duplicateRuleWithId.setId("sessionBean");
        assertTrue(scope.containsBeanRule(duplicateRuleWithId));
        assertSame(instance1, scope.getBeanInstance(duplicateRuleWithId));

        // Rule without ID (matched by class name)
        BeanRule ruleWithoutId = new BeanRule();
        ruleWithoutId.setBeanClass(SampleBean.class);
        SampleBean bean2 = new SampleBean("noIdBean");
        BeanInstance instance2 = BeanInstance.forProduct(bean2);
        scope.putBeanInstance(ruleWithoutId, instance2);

        BeanRule duplicateRuleWithoutId = new BeanRule();
        duplicateRuleWithoutId.setBeanClass(SampleBean.class);
        assertTrue(scope.containsBeanRule(duplicateRuleWithoutId));
        assertSame(instance2, scope.getBeanInstance(duplicateRuleWithoutId));
    }

    @Test
    void testSessionScopeValueUnbound() {
        SessionScope scope = new SessionScope();
        BeanRule rule = new BeanRule();
        rule.setId("sessionBean");
        SampleBean bean = new SampleBean("sessionBean");
        scope.putBeanInstance(rule, BeanInstance.forProduct(bean));

        assertTrue(scope.hasInstance(bean));
        scope.valueUnbound(null, "test", scope);

        assertFalse(scope.hasInstance(bean));
        assertEquals(List.of("destroyed:sessionBean"), destroyLog);
    }

    @Test
    void testSessionScopeFastLookupAndIndexCleanup() throws Exception {
        SessionScope scope = new SessionScope();
        BeanRule rule = new BeanRule();
        rule.setId("sessionFastBean");
        SampleBean bean = new SampleBean("sessionFastBean");
        BeanInstance instance = BeanInstance.forProduct(bean);

        // Before publishing, fast-path returns null
        scope.putBeanInstance(rule, instance);
        BeanRule duplicateRule = new BeanRule();
        duplicateRule.setId("sessionFastBean");
        assertNull(scope.getBeanInstanceFast(duplicateRule));

        // Publish exposes the bean via canonical key matching across distinct BeanRule instances
        scope.publishBeanInstance(rule, instance);
        assertSame(instance, scope.getBeanInstanceFast(duplicateRule));

        // Single-bean destroy removes entries from fast cache, index, and storage map
        scope.destroy(bean);
        assertNull(scope.getBeanInstanceFast(duplicateRule));
        assertFalse(scope.containsBeanRule(duplicateRule));
        assertNull(scope.getBeanInstance(duplicateRule));
        assertEquals(List.of("destroyed:sessionFastBean"), destroyLog);
    }

    @Test
    void testBeanRuleScopeKeyCachingAndInvalidation() {
        BeanRule rule1 = new BeanRule();
        rule1.setId("mySessionBean");
        BeanRule.ScopeKey key1 = rule1.getScopeKey();
        assertSame(key1, rule1.getScopeKey());

        BeanRule rule2 = new BeanRule();
        rule2.setId("mySessionBean");
        assertEquals(key1, rule2.getScopeKey());
        assertEquals(key1.hashCode(), rule2.getScopeKey().hashCode());

        rule1.setId("renamedSessionBean");
        BeanRule.ScopeKey renamedKey = rule1.getScopeKey();
        assertNotSame(key1, renamedKey);
        assertNotEquals(key1, renamedKey);

        BeanRule classRule = new BeanRule();
        classRule.setBeanClass(SampleBean.class);
        BeanRule.ScopeKey classKey = classRule.getScopeKey();
        assertSame(classKey, classRule.getScopeKey());
        assertNotEquals(classKey, renamedKey);

        classRule.setTargetBeanClass(FailingBean.class);
        assertNotSame(classKey, classRule.getScopeKey());
        assertNotEquals(classKey, classRule.getScopeKey());
    }

    @Test
    void testCreationLocksAreCleanedUpAfterUnlockAndContention() throws Exception {
        SessionScope scope = new SessionScope();
        BeanRule rule = new BeanRule();
        rule.setId("lockCleanupBean");

        assertEquals(0, scope.getCreationLockCount());

        // Reentrant acquisition and release on the same thread
        ReentrantLock outer = scope.lockForCreation(rule);
        assertEquals(1, scope.getCreationLockCount());
        ReentrantLock inner = scope.lockForCreation(rule);
        assertSame(outer, inner);
        assertEquals(1, scope.getCreationLockCount());

        scope.unlockForCreation(rule, inner);
        assertEquals(1, scope.getCreationLockCount());
        scope.unlockForCreation(rule, outer);
        assertEquals(0, scope.getCreationLockCount());

        // Concurrent contention keeps the lock until the last waiter unlocks
        CountDownLatch acquiredLatch = new CountDownLatch(1);
        CountDownLatch releaseLatch = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> holder = executor.submit(() -> {
                ReentrantLock lock = scope.lockForCreation(rule);
                try {
                    acquiredLatch.countDown();
                    releaseLatch.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    scope.unlockForCreation(rule, lock);
                }
            });

            assertTrue(acquiredLatch.await(5, TimeUnit.SECONDS));
            Future<?> waiter = executor.submit(() -> {
                ReentrantLock lock = scope.lockForCreation(rule);
                try {
                    assertEquals(1, scope.getCreationLockCount());
                } finally {
                    scope.unlockForCreation(rule, lock);
                }
            });

            // Wait briefly so waiter enters lock.lock() and increments activeCount
            Thread.sleep(50);
            releaseLatch.countDown();
            holder.get(5, TimeUnit.SECONDS);
            waiter.get(5, TimeUnit.SECONDS);
        }

        assertEquals(0, scope.getCreationLockCount());
    }

    private static class SampleBean implements DisposableBean {
        private final String name;

        SampleBean(String name) {
            this.name = name;
        }

        @Override
        public void destroy() {
            destroyLog.add("destroyed:" + name);
        }
    }

    private static class FailingBean implements DisposableBean {
        private final String name;

        FailingBean(String name) {
            this.name = name;
        }

        @Override
        public void destroy() {
            throw new RuntimeException("Forced destroy failure for " + name);
        }
    }

}
