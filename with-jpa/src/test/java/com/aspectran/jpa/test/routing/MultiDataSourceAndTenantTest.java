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
import com.aspectran.core.component.bean.annotation.Hint;
import com.aspectran.jpa.EntityManagerProvider;
import com.aspectran.jpa.querydsl.EntityQuery;
import com.aspectran.jpa.routing.TenantContext;
import com.aspectran.jpa.test.common.model.QVet;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.jpa.tx.TransactionDefinition;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/multi-ds-test-context.xml"
)
class MultiDataSourceAndTenantTest {

    @Test
    void testMultiTenantRoutingWithTenantContextAndHint(@NonNull ActivityTester tester) throws ActivityPerformException {
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        EntityManager multiEm = tester.getActivityContext().getBeanRegistry().getBean("multiTenantEm");
        EntityQuery multiQuery = tester.getActivityContext().getBeanRegistry().getBean("multiTenantQuery");

        // 1. Write to tenantA via TenantContext
        TenantContext.runWithTenant("tenantA", () ->
                template.executeWithoutResult(status -> {
                    Vet vet = new Vet();
                    vet.setFirstName("Alice");
                    vet.setLastName("TenantA");
                    multiEm.persist(vet);
                }));

        // 2. Write to tenantB via TenantContext
        TenantContext.runWithTenant("tenantB", () ->
                template.executeWithoutResult(status -> {
                    Vet vet = new Vet();
                    vet.setFirstName("Bob");
                    vet.setLastName("TenantB");
                    multiEm.persist(vet);
                }));

        // 3. Write to default DB (no tenant set)
        template.executeWithoutResult(status -> {
            Vet vet = new Vet();
            vet.setFirstName("Default");
            vet.setLastName("TenantDefault");
            multiEm.persist(vet);
        });

        // 4. Verify complete database isolation per tenant via MultiDataSourceEntityQuery
        TenantContext.runWithTenant("tenantA", () ->
                template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
                    List<Vet> vets = multiQuery.selectFrom(QVet.vet).fetch();
                    assertEquals(1, vets.size());
                    assertEquals("Alice", vets.getFirst().getFirstName());
                }));

        TenantContext.runWithTenant("tenantB", () ->
                template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
                    List<Vet> vets = multiQuery.selectFrom(QVet.vet).fetch();
                    assertEquals(1, vets.size());
                    assertEquals("Bob", vets.getFirst().getFirstName());
                }));

        // 5. Verify @Hint(type = "transactional", value = "target: tenantA") overrides without TenantContext
        tester.perform(activity -> {
            TenantHintService service = activity.getBean(TenantHintService.class);
            List<Vet> tenantAVets = service.findInTenantA();
            assertEquals(1, tenantAVets.size());
            assertEquals("Alice", tenantAVets.getFirst().getFirstName());
            return null;
        });

        // 6. Outside the hint-scoped activity, requests route back to the default EMF
        tester.perform(activity -> {
            List<Vet> defaultVets = multiQuery.selectFrom(QVet.vet).fetch();
            assertEquals(1, defaultVets.size());
            assertEquals("Default", defaultVets.getFirst().getFirstName());
            return null;
        });
    }

    @Test
    void testReplicaPoolRoundRobinAndPrimaryFallback(@NonNull ActivityTester tester) throws ActivityPerformException {
        EntityManagerFactory primaryEmf = tester.getActivityContext().getBeanRegistry().getBean("replicaPoolPrimaryEmf");
        EntityManagerFactory replica1Emf = tester.getActivityContext().getBeanRegistry().getBean("replica1Emf");
        EntityManagerFactory replica2Emf = tester.getActivityContext().getBeanRegistry().getBean("replica2Emf");

        EntityManager pooledEm = tester.getActivityContext().getBeanRegistry().getBean("pooledRoutingEm");
        EntityManagerProvider pooledProvider = tester.getActivityContext().getBeanRegistry().getBean("pooledRoutingEm");

        // 1. Round-robin across replica1Emf and replica2Emf
        Set<EntityManagerFactory> seenReplicas = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            tester.perform(activity -> {
                pooledEm.find(Vet.class, 1);
                EntityManagerFactory used = pooledProvider.getEntityManagerAdvice().getEntityManagerFactory();
                assertTrue(pooledProvider.getEntityManagerAdvice().isReadOnly());
                seenReplicas.add(used);
                return null;
            });
        }
        assertTrue(seenReplicas.contains(replica1Emf));
        assertTrue(seenReplicas.contains(replica2Emf));
        assertFalse(seenReplicas.contains(primaryEmf));

        // 2. Close replica1Emf -> requests transparently fail over to replica2Emf
        replica1Emf.close();
        for (int i = 0; i < 3; i++) {
            tester.perform(activity -> {
                pooledEm.find(Vet.class, 1);
                assertSame(replica2Emf, pooledProvider.getEntityManagerAdvice().getEntityManagerFactory());
                return null;
            });
        }

        // 3. Close replica2Emf too -> requests transparently fall back to primaryEmf
        replica2Emf.close();
        tester.perform(activity -> {
            pooledEm.find(Vet.class, 1);
            assertSame(primaryEmf, pooledProvider.getEntityManagerAdvice().getEntityManagerFactory());
            return null;
        });
    }

    public static class TenantHintService {

        private EntityQuery multiTenantQuery;

        public void setMultiTenantQuery(EntityQuery multiTenantQuery) {
            this.multiTenantQuery = multiTenantQuery;
        }

        @Hint(type = "transactional", value = "target: tenantA")
        public List<Vet> findInTenantA() {
            return multiTenantQuery.selectFrom(QVet.vet).fetch();
        }

    }

}
