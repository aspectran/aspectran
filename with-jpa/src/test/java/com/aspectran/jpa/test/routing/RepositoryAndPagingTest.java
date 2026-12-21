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
import com.aspectran.core.activity.Translet;
import com.aspectran.jpa.querydsl.EntityQuery;
import com.aspectran.jpa.querydsl.support.AbstractQuerydslRepository;
import com.aspectran.jpa.repository.AbstractJpaRepository;
import com.aspectran.jpa.repository.Page;
import com.aspectran.jpa.repository.PageQuery;
import com.aspectran.jpa.repository.PageRequest;
import com.aspectran.jpa.repository.Slice;
import com.aspectran.jpa.repository.Sort;
import com.aspectran.jpa.test.common.model.QVet;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.jpa.tx.TransactionDefinition;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test"
        }
)
class RepositoryAndPagingTest {

    @Test
    void testPageCountOptimizationUnit() {
        AtomicInteger countCalls = new AtomicInteger(0);

        // First page with fewer items than pageSize -> count supplier must NOT be invoked
        Page<String> firstShortPage = Page.of(List.of("a", "b"), PageRequest.of(0, 5), () -> {
            countCalls.incrementAndGet();
            return 99L;
        });
        assertEquals(2L, firstShortPage.getTotalElements());
        assertEquals(1, firstShortPage.getTotalPages());
        assertFalse(firstShortPage.hasNext());
        assertEquals(0, countCalls.get());

        // Subsequent non-empty partial page -> count supplier must NOT be invoked
        Page<String> lastPartialPage = Page.of(List.of("f"), PageRequest.of(1, 5), () -> {
            countCalls.incrementAndGet();
            return 99L;
        });
        assertEquals(6L, lastPartialPage.getTotalElements());
        assertEquals(2, lastPartialPage.getTotalPages());
        assertFalse(lastPartialPage.hasNext());
        assertEquals(0, countCalls.get());

        // Full page -> count supplier MUST be invoked
        Page<String> fullPage = Page.of(List.of("a", "b", "c"), PageRequest.of(0, 3), () -> {
            countCalls.incrementAndGet();
            return 10L;
        });
        assertEquals(10L, fullPage.getTotalElements());
        assertEquals(4, fullPage.getTotalPages());
        assertTrue(fullPage.hasNext());
        assertEquals(1, countCalls.get());
    }

    @Test
    void testAbstractJpaRepositoryCrudAndPagination(@NonNull ActivityTester tester) throws ActivityPerformException {
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        EntityManager entityManager = tester.getActivityContext().getBeanRegistry().getBean("singleEntityManager");
        VetJpaRepository repo = new VetJpaRepository(entityManager);

        Integer savedId = template.execute(status -> {
            Vet vet = new Vet();
            vet.setFirstName("Repo");
            vet.setLastName("JpaTest");
            Vet saved = repo.save(vet);
            assertNotNull(saved.getId());
            return saved.getId();
        });

        template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
            assertTrue(repo.existsById(savedId));
            Vet found = repo.findById(savedId).orElseThrow();
            assertEquals("Repo", found.getFirstName());

            Page<Vet> page = repo.findAll(PageRequest.of(0, 3, Sort.by(Sort.Order.asc("lastName"))));
            assertEquals(3, page.getNumberOfElements());
            assertTrue(page.getTotalElements() >= 6);
            assertTrue(page.hasNext());
        });

        template.executeWithoutResult(status -> repo.deleteById(savedId));

        template.executeWithoutResult(TransactionDefinition.readOnly(), status ->
                assertFalse(repo.existsById(savedId)));
    }

    @Test
    void testAbstractQuerydslRepositoryAndSortAllowlist(@NonNull ActivityTester tester) {
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        EntityQuery entityQuery = tester.getActivityContext().getBeanRegistry().getBean("intelligentRoutingEntityQuery");
        VetQuerydslRepository repo = new VetQuerydslRepository(entityQuery);

        template.executeWithoutResult(TransactionDefinition.readOnly(), status -> {
            // 1. Dynamic sorting with allowlist and case-insensitive order
            Page<Vet> page = repo.findAll(null,
                    PageRequest.of(0, 4, Sort.by(Sort.Order.desc("lastName").ignoreCase())),
                    "lastName", "firstName");
            assertEquals(4, page.getNumberOfElements());
            assertTrue(page.getTotalElements() >= 6);

            // 2. Explicit sort mappings
            Page<Vet> mappedPage = repo.findAll(null,
                    PageRequest.of(0, 2, Sort.by("surname")),
                    Map.of("surname", QVet.vet.lastName));
            assertEquals(2, mappedPage.getNumberOfElements());

            // 3. Disallowed sort property throws IllegalArgumentException
            assertThrows(IllegalArgumentException.class, () ->
                    repo.findAll(null, PageRequest.of(0, 2, Sort.by("secretField")), "lastName"));

            // 4. Slice without count query
            Slice<Vet> slice = repo.findSlice(null, PageRequest.of(0, 2, Sort.by("id")), "id");
            assertEquals(2, slice.getNumberOfElements());
            assertTrue(slice.hasNext());
            assertTrue(slice.isFirst());

            // 5. Predicate count & exists
            assertTrue(repo.exists(QVet.vet.lastName.isNotNull()));
            assertTrue(repo.count(QVet.vet.lastName.isNotNull()) >= 6);

            // 6. One-based PageQuery on AbstractQuerydslRepository
            PageQuery pageQuery = PageQuery.of(1, 3)
                    .withSort(Sort.by(Sort.Order.asc("lastName")));
            List<Vet> vets = repo.findAll(null, pageQuery, "lastName", "firstName");
            assertEquals(3, vets.size());
            assertTrue(pageQuery.getTotalElements() >= 6);
            assertTrue(pageQuery.getTotalPages() >= 2);
            assertTrue(pageQuery.hasNextPage());
        });
    }

    @Test
    void testPageQueryHelperAndTransletParsing() {
        Translet translet = (Translet) Proxy.newProxyInstance(
                Translet.class.getClassLoader(),
                new Class<?>[] { Translet.class },
                (proxy, method, args) -> {
                    if ("getParameter".equals(method.getName()) && args != null && args.length == 1) {
                        return switch ((String) args[0]) {
                            case "page" -> "2";
                            case "size" -> "5";
                            default -> null;
                        };
                    }
                    return null;
                });

        PageQuery pageQuery = PageQuery.of(translet, 10)
                .withParam("lastName", "Carter")
                .withSort(Sort.by(Sort.Direction.ASC, "lastName"));

        assertEquals(2, pageQuery.getNumber());
        assertEquals(5, pageQuery.getSize());
        assertEquals(5L, pageQuery.getOffset());
        assertEquals("Carter", pageQuery.getParams().get("lastName"));

        AtomicInteger countCalls = new AtomicInteger(0);
        List<String> partial = pageQuery.fetch(
                pq -> List.of("v6", "v7"),
                () -> {
                    countCalls.incrementAndGet();
                    return 99L;
                });
        assertEquals(2, partial.size());
        assertEquals(0, countCalls.get());
        assertEquals(7L, pageQuery.getTotalElements());
        assertEquals(2, pageQuery.getTotalPages());
        assertTrue(pageQuery.isLastPage());

        List<String> emptyPage2 = pageQuery.fetch(
                pq -> Collections.emptyList(),
                () -> {
                    countCalls.incrementAndGet();
                    return 5L;
                });
        assertTrue(emptyPage2.isEmpty());
        assertEquals(1, countCalls.get());
        assertEquals(5L, pageQuery.getTotalElements());
        assertEquals(1, pageQuery.getTotalPages());
    }

    private static class VetJpaRepository extends AbstractJpaRepository<Vet, Integer> {
        VetJpaRepository(EntityManager entityManager) {
            super(entityManager);
        }
    }

    private static class VetQuerydslRepository extends AbstractQuerydslRepository<Vet, Integer> {
        VetQuerydslRepository(EntityQuery entityQuery) {
            super(entityQuery, QVet.vet);
        }
    }

}
