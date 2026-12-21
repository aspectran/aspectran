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
package com.aspectran.jpa.querydsl.support;

import com.aspectran.jpa.repository.Page;
import com.aspectran.jpa.repository.PageQuery;
import com.aspectran.jpa.repository.Pageable;
import com.aspectran.jpa.repository.Slice;
import com.aspectran.utils.Assert;
import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.dsl.ComparableExpressionBase;
import com.querydsl.jpa.JPQLQuery;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.Map;

/**
 * Utility methods for executing paginated and sliced Querydsl queries.
 */
public final class QuerydslPagingSupport {

    private QuerydslPagingSupport() {
    }

    /**
     * Executes the content query with pagination and lazily evaluates {@code countQuery}
     * only when the total count cannot be inferred from the returned content size.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageable the pagination parameters
     * @return a {@link Page} of results
     */
    public static <T> @NonNull Page<T> fetchPage(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull Pageable pageable) {
        Assert.notNull(contentQuery, "contentQuery must not be null");
        Assert.notNull(countQuery, "countQuery must not be null");
        Assert.notNull(pageable, "pageable must not be null");

        if (pageable.isPaged()) {
            contentQuery.offset(pageable.getOffset());
            contentQuery.limit(pageable.getPageSize());
        }
        List<T> content = contentQuery.fetch();
        return Page.of(content, pageable, () -> {
            Long total = countQuery.fetchOne();
            return (total != null ? total : 0L);
        });
    }

    /**
     * Applies sorting against {@code root} (validated against optional {@code allowedSortProperties})
     * and executes the paginated query.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageable the pagination and sorting parameters
     * @param root the root {@link EntityPath}
     * @param allowedSortProperties optional allowlist of sortable property names
     * @return a {@link Page} of results
     */
    public static <T> @NonNull Page<T> fetchPage(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull Pageable pageable,
            @NonNull EntityPath<?> root,
            String... allowedSortProperties) {
        QuerydslSortSupport.applySort(contentQuery, root, pageable.getSort(), allowedSortProperties);
        return fetchPage(contentQuery, countQuery, pageable);
    }

    /**
     * Applies sorting via explicit {@code sortMappings} and executes the paginated query.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageable the pagination and sorting parameters
     * @param sortMappings mapping from property names to Querydsl sort expressions
     * @return a {@link Page} of results
     */
    public static <T> @NonNull Page<T> fetchPage(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull Pageable pageable,
            @NonNull Map<String, ? extends ComparableExpressionBase<?>> sortMappings) {
        QuerydslSortSupport.applySort(contentQuery, pageable.getSort(), sortMappings);
        return fetchPage(contentQuery, countQuery, pageable);
    }

    /**
     * Executes the paginated Querydsl query for {@link PageQuery}, updates
     * {@link PageQuery#getTotalElements()} and {@link PageQuery#getTotalPages()},
     * and returns the fetched list.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageQuery the one-based pagination query context
     * @return the fetched list of elements
     */
    public static <T> List<T> fetch(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull PageQuery pageQuery) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = fetchPage(contentQuery, countQuery, pageQuery.toPageable());
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Applies sorting against {@code root} (validated against optional {@code allowedSortProperties}),
     * executes the paginated query for {@link PageQuery}, and updates its total metadata.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageQuery the one-based pagination query context
     * @param root the root {@link EntityPath}
     * @param allowedSortProperties optional allowlist of sortable property names
     * @return the fetched list of elements
     */
    public static <T> List<T> fetch(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull PageQuery pageQuery,
            @NonNull EntityPath<?> root,
            String... allowedSortProperties) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = fetchPage(contentQuery, countQuery, pageQuery.toPageable(), root, allowedSortProperties);
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Applies sorting via explicit {@code sortMappings}, executes the paginated query
     * for {@link PageQuery}, and updates its total metadata.
     * @param <T> the element type
     * @param contentQuery the query fetching page elements
     * @param countQuery the query counting total elements
     * @param pageQuery the one-based pagination query context
     * @param sortMappings mapping from property names to Querydsl sort expressions
     * @return the fetched list of elements
     */
    public static <T> List<T> fetch(
            @NonNull JPQLQuery<T> contentQuery,
            @NonNull JPQLQuery<Long> countQuery,
            @NonNull PageQuery pageQuery,
            @NonNull Map<String, ? extends ComparableExpressionBase<?>> sortMappings) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = fetchPage(contentQuery, countQuery, pageQuery.toPageable(), sortMappings);
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Fetches a {@link Slice} without executing a separate count query by
     * requesting {@code pageSize + 1} rows to detect whether a next slice exists.
     * @param <T> the element type
     * @param query the Querydsl query
     * @param pageable the pagination parameters
     * @return a {@link Slice} of results
     */
    public static <T> @NonNull Slice<T> fetchSlice(@NonNull JPQLQuery<T> query, @NonNull Pageable pageable) {
        Assert.notNull(query, "query must not be null");
        Assert.notNull(pageable, "pageable must not be null");

        if (pageable.isUnpaged()) {
            return new Slice<>(query.fetch(), pageable, false);
        }

        int pageSize = pageable.getPageSize();
        query.offset(pageable.getOffset());
        query.limit((long) pageSize + 1L);

        List<T> results = query.fetch();
        boolean hasNext = (results.size() > pageSize);
        List<T> content = (hasNext ? results.subList(0, pageSize) : results);
        return new Slice<>(content, pageable, hasNext);
    }

}
