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
import com.aspectran.jpa.querydsl.EntityQuery;
import com.aspectran.jpa.test.common.model.QVet;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.test.routing.dao.JpaTestDao;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@AspectranTest(
    rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
    profiles = {"h2", "hibernate"},
    basePackages = {
            "com.aspectran.jpa.test"
    }
)
class HibernateJpaRoutingTest {

    @Test
    void testIntelligentRouting(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            JpaTestDao intelligentDao = activity.getBean("intelligentDao");

            // 1. Insert a vet (Triggers intelligentTxAspect - Writable)
            Vet vet = new Vet();
            vet.setFirstName("Intelligent");
            vet.setLastName("User");
            intelligentDao.insertVet(vet);
            assertNotNull(vet.getId());

            // 2. Get the vet (Triggers intelligentReadOnlyTxAspect - ReadOnly)
            // It reuses the open writable session (Intelligent Routing).
            // Therefore, the uncommitted record should be visible.
            Vet foundVet = intelligentDao.getVet(vet.getId());
            System.out.println("Found vet in Intelligent session (reused): " + (foundVet != null));
            assertNotNull(foundVet, "Record should be visible as it reuses the same transaction session");
            assertEquals("Intelligent", foundVet.getFirstName());

            return null;
        });
    }

    @Test
    void testReadOnlySession(@NonNull ActivityTester tester) throws ActivityPerformException {
        // 1. Initial count
        Integer initialCount = tester.perform(activity -> {
            JpaTestDao intelligentDao = activity.getBean("intelligentDao");
            return intelligentDao.getVetList().size();
        });

        // 2. Attempt a write operation in a Read-Only session
        tester.perform(activity -> {
            JpaTestDao readOnlyDao = activity.getBean("readOnlyDao");

            Vet vet = new Vet();
            vet.setFirstName("Should Not");
            vet.setLastName("Persist");

            assertThrows(IllegalStateException.class, () -> readOnlyDao.insertVet(vet));
            return null;
        });

        // 3. Verify that the vet count has not increased (enforced even on H2)
        tester.perform(activity -> {
            JpaTestDao intelligentDao = activity.getBean("intelligentDao");
            assertEquals(initialCount, intelligentDao.getVetList().size(),
                    "Vet count should not have increased after a Read-Only session");
            return null;
        });
    }

    @Test
    void testReadBeforeWriteRouting(@NonNull ActivityTester tester) throws ActivityPerformException {
        Integer persistedId = tester.perform(activity -> {
            JpaTestDao intelligentDao = activity.getBean("intelligentDao");
            EntityManagerProvider provider = activity.getBean("intelligentRoutingEntityManager");

            // 1. Read first via find* (triggers replicaAdvice with readOnly = true)
            Vet first = intelligentDao.getVet(1);
            assertNotNull(first);
            assertTrue(provider.getEntityManagerAdvice().isReadOnly());

            // 2. Write in the same activity (must route to primaryAdvice, NOT replicaAdvice)
            Vet vet = new Vet();
            vet.setFirstName("Primary");
            vet.setLastName("AfterRead");
            intelligentDao.insertVet(vet);
            assertNotNull(vet.getId());
            assertFalse(provider.getEntityManagerAdvice().isReadOnly());

            return vet.getId();
        });

        // Verify persisted in a new activity
        tester.perform(activity -> {
            JpaTestDao singleDao = activity.getBean("singleDao");
            Vet found = singleDao.getVet(persistedId);
            assertNotNull(found);
            assertEquals("Primary", found.getFirstName());
            return null;
        });
    }

    @Test
    void testCloseAndIsOpen(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            EntityManager em = activity.getBean("singleEntityManager");
            EntityManagerProvider provider = activity.getBean("singleEntityManager");

            // Trigger an advice via a read/write-excluded or primary method? Wait:
            // On DefaultEntityManagerAgent, all EntityManager methods are advised.
            assertFalse(em.isOpen(), "isOpen() should be false before EntityManager is lazily opened");
            assertFalse(provider.getEntityManagerAdvice().isOpen());

            Vet vet = em.find(Vet.class, 1);
            assertNotNull(vet);
            assertTrue(em.isOpen());

            em.close();
            assertTrue(provider.getEntityManagerAdvice().isArbitrarilyClosed());
            assertFalse(em.isOpen());
            return null;
        });
    }

    @Test
    void testCriteriaBuilderAndMetamodelFirst(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            EntityManager em = activity.getBean("intelligentRoutingEntityManager");

            // Calling getCriteriaBuilder() and getMetamodel() first must not fail or open an EM
            CriteriaBuilder cb = em.getCriteriaBuilder();
            assertNotNull(cb);
            assertNotNull(em.getMetamodel().entity(Vet.class));

            CriteriaQuery<Vet> cq = cb.createQuery(Vet.class);
            Root<Vet> root = cq.from(Vet.class);
            cq.select(root);
            List<Vet> vets = em.createQuery(cq).getResultList();
            assertFalse(vets.isEmpty());
            return null;
        });
    }

    @Test
    void testRoutingEntityQuery(@NonNull ActivityTester tester) throws ActivityPerformException {
        Integer persistedId = tester.perform(activity -> {
            EntityQuery entityQuery = activity.getBean("intelligentRoutingEntityQuery");
            EntityManagerProvider provider = activity.getBean("intelligentRoutingEntityQuery");

            // 1. Querydsl select -> routed to replicaAdvice (readOnly = true)
            QVet qVet = QVet.vet;
            List<Vet> vets = entityQuery.selectFrom(qVet).fetch();
            assertFalse(vets.isEmpty());
            assertTrue(provider.getEntityManagerAdvice().isReadOnly());

            // 2. Persist in the same activity -> routed to primaryAdvice (readOnly = false)
            Vet vet = new Vet();
            vet.setFirstName("Querydsl");
            vet.setLastName("Router");
            entityQuery.persist(vet);
            assertNotNull(vet.getId());
            assertFalse(provider.getEntityManagerAdvice().isReadOnly());

            return vet.getId();
        });

        tester.perform(activity -> {
            EntityQuery entityQuery = activity.getBean("intelligentRoutingEntityQuery");
            QVet qVet = QVet.vet;
            Vet found = entityQuery.selectFrom(qVet)
                    .where(qVet.id.eq(persistedId))
                    .fetchOne();
            assertNotNull(found);
            assertEquals("Querydsl", found.getFirstName());
            return null;
        });
    }

    @Test
    void testSingleTransaction(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            JpaTestDao singleDao = activity.getBean("singleDao");

            Vet vet = new Vet();
            vet.setFirstName("Jane");
            vet.setLastName("Doe");
            singleDao.insertVet(vet);
            assertNotNull(vet.getId());

            Vet foundVet = singleDao.getVet(vet.getId());
            assertNotNull(foundVet);
            assertEquals("Jane", foundVet.getFirstName());

            return null;
        });
    }

    @Test
    void testRollbackOnException(@NonNull ActivityTester tester) throws ActivityPerformException {
        // 1. Initial count
        Integer initialCount = tester.perform(activity -> {
            JpaTestDao singleDao = activity.getBean("singleDao");
            return singleDao.getVetList().size();
        });

        // 2. Attempt to insert both in one transaction (should fail and rollback)
        try {
            tester.perform(activity -> {
                JpaTestDao singleDao = activity.getBean("singleDao");

                Vet goodVet = new Vet();
                goodVet.setFirstName("Good");
                goodVet.setLastName("Vet");

                Vet badVet = new Vet(); // lastName is null -> triggers validation/DB exception

                // This should throw an exception that bubbles up to CoreActivity
                singleDao.insertVets(goodVet, badVet);
                return null;
            });
            fail("Should have thrown an ActivityPerformException");
        } catch (ActivityPerformException e) {
            // Expected rollback
        }

        // 3. Verify rollback
        tester.perform(activity -> {
            JpaTestDao singleDao = activity.getBean("singleDao");
            assertEquals(initialCount, singleDao.getVetList().size());
            return null;
        });
    }

}
