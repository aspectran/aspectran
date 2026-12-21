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
package com.aspectran.mybatis.test;

import com.aspectran.core.activity.Translet;
import com.aspectran.mybatis.pagination.MyBatisPageSupport;
import com.aspectran.mybatis.pagination.MyBatisSortSupport;
import com.aspectran.mybatis.pagination.Page;
import com.aspectran.mybatis.pagination.PageQuery;
import com.aspectran.mybatis.pagination.PageRequest;
import com.aspectran.mybatis.pagination.Pageable;
import com.aspectran.mybatis.pagination.Slice;
import com.aspectran.mybatis.pagination.Sort;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MyBatisPaginationAndSortTest {

    @Test
    void testSortAllowlistAndSqlInjectionProtection() {
        Sort sort = Sort.by(
                Sort.Order.desc("created_at").with(Sort.NullHandling.NULLS_LAST),
                Sort.Order.asc("id"));
        String clause = MyBatisSortSupport.toOrderByClause(sort, "id", "name", "created_at");
        assertEquals("created_at DESC NULLS LAST, id ASC", clause);

        // SQL injection attempt via disallowed/unsafe property
        Sort malicious = Sort.by("id; DROP TABLE test_member --");
        assertThrows(IllegalArgumentException.class,
                () -> MyBatisSortSupport.toOrderByClause(malicious, "id", "name"));

        Sort unpermitted = Sort.by("secret_column");
        assertThrows(IllegalArgumentException.class,
                () -> MyBatisSortSupport.toOrderByClause(unpermitted, "id", "name"));

        // Column mapping translation
        Map<String, String> mappings = Map.of("createdAt", "m.created_at", "memberName", "m.name");
        String mappedClause = MyBatisSortSupport.toOrderByClause(
                Sort.by(Sort.Direction.ASC, "memberName", "createdAt"), mappings);
        assertEquals("m.name ASC, m.created_at ASC", mappedClause);

        assertThrows(IllegalArgumentException.class,
                () -> MyBatisSortSupport.toOrderByClause(Sort.by("unknown"), mappings));
    }

    @Test
    void testPageCountSkipAndSliceHelper() {
        AtomicInteger countCalls = new AtomicInteger();

        // 1. Partial first page skips count query
        Pageable firstPage = PageRequest.of(0, 5, Sort.by("id"));
        Page<String> partialFirst = MyBatisPageSupport.fetchPage(
                firstPage,
                p -> List.of("a", "b", "c"),
                () -> {
                    countCalls.incrementAndGet();
                    return 99L;
                });
        assertEquals(0, countCalls.get());
        assertEquals(3L, partialFirst.getTotalElements());
        assertFalse(partialFirst.hasNext());

        // 2. Full page executes count query
        Page<String> fullFirst = MyBatisPageSupport.fetchPage(
                firstPage,
                p -> List.of("1", "2", "3", "4", "5"),
                () -> {
                    countCalls.incrementAndGet();
                    return 12L;
                });
        assertEquals(1, countCalls.get());
        assertEquals(12L, fullFirst.getTotalElements());
        assertEquals(3, fullFirst.getTotalPages());
        assertTrue(fullFirst.hasNext());

        // 3. Slice detects hasNext from size+1 fetch without count
        Slice<String> slice = MyBatisPageSupport.toSlice(
                List.of("1", "2", "3", "4", "5", "extra"), firstPage);
        assertTrue(slice.hasNext());
        assertEquals(5, slice.getNumberOfElements());

        // 4. applyPaginationParameters helper
        Map<String, Object> params = new HashMap<>();
        MyBatisPageSupport.applyPaginationParameters(params, PageRequest.of(2, 10, Sort.by(Sort.Direction.DESC, "id")),
                "id", "name");
        assertEquals(20L, params.get("offset"));
        assertEquals(10, params.get("limit"));
        assertEquals(11, params.get("sliceLimit"));
        assertEquals("id DESC", params.get("orderByClause"));

        Map<String, Object> unpagedParams = new HashMap<>();
        MyBatisPageSupport.applyPaginationParameters(unpagedParams, PageRequest.unpaged());
        assertNull(unpagedParams.get("orderByClause"));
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
                            case "size" -> "10";
                            default -> null;
                        };
                    }
                    return null;
                });

        PageQuery pageQuery = PageQuery.of(translet, 5)
                .withParam("username", "j2ee")
                .withSort(Sort.by(Sort.Direction.DESC, "orderDate"), Map.of("orderDate", "ORDERDATE"));

        assertEquals(2, pageQuery.getNumber());
        assertEquals(10, pageQuery.getSize());
        assertEquals(10, pageQuery.getLimit());
        assertEquals(11, pageQuery.getSliceLimit());
        assertEquals(10L, pageQuery.getOffset());
        assertEquals("j2ee", pageQuery.getParams().get("username"));
        assertEquals("ORDERDATE DESC", pageQuery.getOrderByClause());
        assertFalse(pageQuery.isFirstPage());
        assertTrue(pageQuery.hasPreviousPage());

        // Partial second page skips count query
        AtomicInteger countCalls = new AtomicInteger();
        List<String> partialRows = pageQuery.fetch(
                pq -> List.of("o11", "o12"),
                () -> {
                    countCalls.incrementAndGet();
                    return 99L;
                });
        assertEquals(2, partialRows.size());
        assertEquals(0, countCalls.get());
        assertEquals(12L, pageQuery.getTotalElements());
        assertEquals(2, pageQuery.getTotalPages());
        assertTrue(pageQuery.isLastPage());
        assertFalse(pageQuery.hasNextPage());

        // Empty non-first page still invokes count query so totalElements stays accurate
        List<String> emptyPage2 = pageQuery.fetch(
                pq -> Collections.emptyList(),
                () -> {
                    countCalls.incrementAndGet();
                    return 10L;
                });
        assertTrue(emptyPage2.isEmpty());
        assertEquals(1, countCalls.get());
        assertEquals(10L, pageQuery.getTotalElements());
        assertEquals(1, pageQuery.getTotalPages());

        // Interoperability with Pageable / Page
        Pageable pageable = pageQuery.toPageable();
        assertEquals(1, pageable.getPageNumber());
        assertEquals(10, pageable.getPageSize());
        Page<String> pageSnapshot = pageQuery.toPage(List.of("a", "b"));
        assertEquals(1, pageSnapshot.getNumber());
        assertEquals(10L, pageSnapshot.getTotalElements());

        // Invalid Translet parameters fall back safely
        Translet invalidTranslet = (Translet) Proxy.newProxyInstance(
                Translet.class.getClassLoader(),
                new Class<?>[] { Translet.class },
                (proxy, method, args) -> ("getParameter".equals(method.getName()) ? "abc" : null));
        PageQuery fallback = PageQuery.of(invalidTranslet, 15);
        assertEquals(1, fallback.getNumber());
        assertEquals(15, fallback.getSize());
    }

}
