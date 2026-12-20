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
package com.aspectran.jpa.test.routing;

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.jpa.EntityManagerProvider;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.test.routing.dao.JpaTestDao;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.jpa.tx.TransactionDefinition;
import com.aspectran.jpa.tx.TransactionPropagation;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test"
        }
)
class JpaTransactionTemplateTest {

    private @NonNull JpaTransactionTemplate createTemplate(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());
        return template;
    }

    @Test
    void testRequiredCommitsAtTemplateBoundary(@NonNull ActivityTester tester) throws ActivityPerformException {
        JpaTransactionTemplate template = createTemplate(tester);

        tester.perform(activity -> {
            JpaTestDao singleDao = activity.getBean("singleDao");

            // 1. Insert inside REQUIRED template -> commits immediately when execute() finishes
            Integer vetId = template.execute(status -> {
                assertTrue(status.isNewTransaction());
                assertFalse(status.isReadOnly());

                Vet vet = new Vet();
                vet.setFirstName("Immediate");
                vet.setLastName("Commit");
                singleDao.insertVet(vet);
                status.flush();
                return vet.getId();
            });
            assertNotNull(vetId);

            // 2. Verify committed data is visible from an independent REQUIRES_NEW transaction
            // while still inside the same outer Activity
            Vet committed = template.execute(TransactionDefinition.requiresNew(), status -> {
                assertTrue(status.isNewTransaction());
                return singleDao.getVet(vetId);
            });
            assertNotNull(committed);
            assertEquals("Immediate", committed.getFirstName());
            return null;
        });
    }

    @Test
    void testNestedRequiredAndSetRollbackOnly(@NonNull ActivityTester tester) throws ActivityPerformException {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        Integer initialCount = template.execute(TransactionDefinition.readOnly(),
                status -> singleDao.getVetList().size());

        template.executeWithoutResult(outerStatus -> {
            assertTrue(outerStatus.isNewTransaction());
            Vet vet = new Vet();
            vet.setFirstName("Nested");
            vet.setLastName("Rollback");
            singleDao.insertVet(vet);

            template.executeWithoutResult(innerStatus -> {
                assertFalse(innerStatus.isNewTransaction());
                innerStatus.setRollbackOnly();
                assertTrue(innerStatus.isRollbackOnly());
            });

            assertTrue(outerStatus.isRollbackOnly());
        });

        Integer finalCount = template.execute(TransactionDefinition.readOnly(),
                status -> singleDao.getVetList().size());
        assertEquals(initialCount, finalCount);
    }

    @Test
    void testRequiresNewCommitsIndependentlyOnOuterRollback(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        final Integer[] ids = new Integer[2];

        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(outerStatus -> {
                    Vet outerVet = new Vet();
                    outerVet.setFirstName("Outer");
                    outerVet.setLastName("RolledBack");
                    singleDao.insertVet(outerVet);
                    ids[0] = outerVet.getId();

                    // Independent transaction should remain committed even if outer fails
                    ids[1] = template.execute(TransactionDefinition.requiresNew(), innerStatus -> {
                        assertTrue(innerStatus.isNewTransaction());
                        Vet auditVet = new Vet();
                        auditVet.setFirstName("Audit");
                        auditVet.setLastName("Committed");
                        singleDao.insertVet(auditVet);
                        return auditVet.getId();
                    });

                    throw new IllegalStateException("Force outer rollback");
                }));

        template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
            assertNull(singleDao.getVet(ids[0]), "Outer entity should have been rolled back");
            Vet persistedAudit = singleDao.getVet(ids[1]);
            assertNotNull(persistedAudit, "REQUIRES_NEW entity should remain committed");
            assertEquals("Audit", persistedAudit.getFirstName());
        });
    }

    @Test
    void testMandatoryAndNeverPropagations(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        TransactionDefinition mandatory = TransactionDefinition.builder()
                .propagation(TransactionPropagation.MANDATORY)
                .build();
        TransactionDefinition never = TransactionDefinition.builder()
                .propagation(TransactionPropagation.NEVER)
                .build();

        // MANDATORY fails without active transaction
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(mandatory, status -> singleDao.getVetList()));

        // NEVER succeeds without active transaction, fails inside active transaction
        Boolean emptyOutside = template.execute(never, status -> {
            assertFalse(status.isNewTransaction());
            assertTrue(status.isReadOnly());
            return singleDao.getVetList().isEmpty();
        });
        assertEquals(Boolean.FALSE, emptyOutside);

        template.executeWithoutResult(outer -> {
            Boolean emptyInside = template.execute(mandatory, status -> {
                assertFalse(status.isNewTransaction());
                return singleDao.getVetList().isEmpty();
            });
            assertEquals(Boolean.FALSE, emptyInside);
            assertThrows(IllegalStateException.class, () ->
                    template.executeWithoutResult(never, status -> singleDao.getVetList()));
        });
    }

    @Test
    void testSupportsAndNotSupportedPropagations(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao intelligentDao = tester.getActivityContext().getBeanRegistry().getBean("intelligentDao");
        EntityManagerProvider provider = tester.getActivityContext().getBeanRegistry().getBean("intelligentRoutingEntityManager");

        TransactionDefinition supports = TransactionDefinition.builder()
                .propagation(TransactionPropagation.SUPPORTS)
                .build();
        TransactionDefinition notSupported = TransactionDefinition.builder()
                .propagation(TransactionPropagation.NOT_SUPPORTED)
                .build();

        // SUPPORTS without outer tx -> non-transactional read-only
        template.executeWithoutResult(supports, status -> {
            assertFalse(status.isNewTransaction());
            assertTrue(status.isReadOnly());
            assertFalse(intelligentDao.getVetList().isEmpty());
            assertTrue(provider.getEntityManagerAdvice().isReadOnly());
        });

        // SUPPORTS with outer writable tx -> joins outer tx
        template.executeWithoutResult(outer -> {
            template.executeWithoutResult(supports, status -> {
                assertFalse(status.isNewTransaction());
                assertFalse(status.isReadOnly());
                assertFalse(intelligentDao.getVetList().isEmpty());
                assertFalse(provider.getEntityManagerAdvice().isReadOnly());
            });

            // NOT_SUPPORTED inside outer writable tx -> suspends outer tx and runs read-only
            template.executeWithoutResult(notSupported, status -> {
                assertFalse(status.isNewTransaction());
                assertTrue(status.isReadOnly());
                assertFalse(intelligentDao.getVetList().isEmpty());
                assertTrue(provider.getEntityManagerAdvice().isReadOnly());

                Vet vet = new Vet();
                vet.setFirstName("Blocked");
                vet.setLastName("Write");
                assertThrows(IllegalStateException.class, () -> intelligentDao.insertVet(vet));
            });
        });
    }

    @Test
    void testNoRollbackForRule(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        TransactionDefinition def = TransactionDefinition.builder()
                .noRollbackFor(CustomBusinessException.class)
                .build();

        final Integer[] savedId = new Integer[1];
        assertThrows(CustomBusinessException.class, () ->
                template.executeWithoutResult(def, status -> {
                    Vet vet = new Vet();
                    vet.setFirstName("NoRollback");
                    vet.setLastName("Commit");
                    singleDao.insertVet(vet);
                    savedId[0] = vet.getId();
                    throw new CustomBusinessException("Business warning");
                }));

        Vet found = template.execute(TransactionDefinition.readOnly(),
                status -> singleDao.getVet(savedId[0]));
        assertNotNull(found, "Transaction should commit for exceptions listed in noRollbackFor");
        assertEquals("NoRollback", found.getFirstName());
    }

    @Test
    void testTimeoutRollsBack(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        TransactionDefinition timedOutDef = TransactionDefinition.builder()
                .timeoutSeconds(1)
                .build();

        final Integer[] savedId = new Integer[1];
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(timedOutDef, status -> {
                    Vet vet = new Vet();
                    vet.setFirstName("Timed");
                    vet.setLastName("Out");
                    singleDao.insertVet(vet);
                    savedId[0] = vet.getId();
                    try {
                        TimeUnit.MILLISECONDS.sleep(1100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));

        Vet found = template.execute(TransactionDefinition.readOnly(),
                status -> singleDao.getVet(savedId[0]));
        assertNull(found, "Timed-out transaction should be rolled back");
    }

    @Test
    void testBackgroundThreadExecutionWithoutOuterActivity(@NonNull ActivityTester tester) throws Exception {
        JpaTransactionTemplate template = createTemplate(tester);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");
        AtomicBoolean succeeded = new AtomicBoolean(false);

        CompletableFuture<Integer> future = CompletableFuture.supplyAsync(() ->
                template.execute(status -> {
                    assertTrue(status.isNewTransaction());
                    Vet vet = new Vet();
                    vet.setFirstName("Async");
                    vet.setLastName("Worker");
                    singleDao.insertVet(vet);
                    succeeded.set(true);
                    return vet.getId();
                }));

        Integer id = future.get(10, TimeUnit.SECONDS);
        assertTrue(succeeded.get());
        assertNotNull(id);

        Vet found = template.execute(TransactionDefinition.readOnly(),
                status -> singleDao.getVet(id));
        assertNotNull(found);
        assertEquals("Async", found.getFirstName());
    }

    private static class CustomBusinessException extends RuntimeException {
        CustomBusinessException(String message) {
            super(message);
        }
    }

}
