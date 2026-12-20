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

import com.aspectran.jpa.batch.JpaBatchExecutor;
import com.aspectran.jpa.batch.JpaStreamSupport;
import com.aspectran.jpa.test.common.model.Specialty;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.jpa.tx.TransactionDefinition;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test"
        }
)
class JpaBatchAndStreamTest {

    @Test
    void testChunkedBatchAndStatelessInsertAndStreamSupport(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        EntityManager em = tester.getActivityContext().getBeanRegistry().getBean("singleEntityManager");
        EntityManagerFactory emf = tester.getActivityContext().getBeanRegistry().getBean("entityManagerFactory");
        JpaBatchExecutor batchExecutor = new JpaBatchExecutor(100);

        // 1. Persist 550 Vet entities in chunks of 100 (context cleared on each flush)
        List<Vet> chunkBatch = new ArrayList<>(550);
        for (int i = 0; i < 550; i++) {
            Vet vet = new Vet();
            vet.setFirstName("Batch" + i);
            vet.setLastName("Chunked");
            chunkBatch.add(vet);
        }

        Long persistedCount = template.execute(status -> {
            long count = batchExecutor.persistAll(em, chunkBatch);
            // Because clearOnFlush=true, last entity should be detached from 1st-level cache
            assertFalse(em.contains(chunkBatch.getLast()));
            return count;
        });
        assertEquals(550L, persistedCount);

        // 2. Insert 250 Specialty entities via insertStateless(EntityManager, Iterable)
        List<Specialty> statelessInEmBatch = new ArrayList<>(250);
        for (int i = 0; i < 250; i++) {
            Specialty specialty = new Specialty();
            specialty.setName("BatchStateless-" + i);
            statelessInEmBatch.add(specialty);
        }
        Long statelessInEmCount = template.execute(status ->
                batchExecutor.insertStateless(em, statelessInEmBatch));
        assertEquals(250L, statelessInEmCount);

        // 3. Insert 200 Specialty entities via insertStateless(EntityManagerFactory, Iterable)
        List<Specialty> statelessStandaloneBatch = new ArrayList<>(200);
        for (int i = 0; i < 200; i++) {
            Specialty specialty = new Specialty();
            specialty.setName("BatchStandalone-" + i);
            statelessStandaloneBatch.add(specialty);
        }
        long standaloneCount = batchExecutor.insertStateless(emf, statelessStandaloneBatch);
        assertEquals(200L, standaloneCount);

        // 4. Consume and map stream safely with provider-aware read-only streaming hints
        Long totalChunkedVets = template.execute(TransactionDefinition.readOnly(), status -> {
            TypedQuery<Vet> query = em.createQuery("select v from Vet v where v.lastName = :name", Vet.class);
            query.setParameter("name", "Chunked");
            JpaStreamSupport.applyReadOnlyStreamHints(query, 100);
            return JpaStreamSupport.mapStream(query, stream -> stream.count());
        });
        assertEquals(550L, totalChunkedVets);

        Long totalStatelessSpecialties = template.execute(TransactionDefinition.readOnly(), status -> {
            TypedQuery<Specialty> query = em.createQuery(
                    "select s from Specialty s where s.name like :prefix", Specialty.class);
            query.setParameter("prefix", "Batch%");
            JpaStreamSupport.applyReadOnlyStreamHints(query, 100);
            return JpaStreamSupport.mapStream(query, stream -> stream.count());
        });
        assertEquals(450L, totalStatelessSpecialties);

        // 5. Consume stream via void callback and clean up inserted records
        template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
            TypedQuery<Vet> query = em.createQuery("select v from Vet v where v.lastName = :name", Vet.class);
            query.setParameter("name", "Chunked");
            JpaStreamSupport.applyReadOnlyStreamHints(query, 50);
            JpaStreamSupport.consumeStream(query, stream ->
                    assertTrue(stream.limit(10).allMatch(v -> "Chunked".equals(v.getLastName()))));
        });

        template.executeWithoutResult(status -> {
            em.createQuery("delete from Vet v where v.lastName = :name")
                    .setParameter("name", "Chunked")
                    .executeUpdate();
            em.createQuery("delete from Specialty s where s.name like :prefix")
                    .setParameter("prefix", "Batch%")
                    .executeUpdate();
        });
    }

}
