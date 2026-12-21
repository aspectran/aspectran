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

import com.aspectran.jpa.querydsl.EntityQuery;
import com.aspectran.jpa.repository.AbstractJpaRepository;
import com.aspectran.jpa.repository.Page;
import com.aspectran.jpa.repository.PageQuery;
import com.aspectran.jpa.repository.Pageable;
import com.aspectran.jpa.repository.Slice;
import com.aspectran.jpa.repository.Sort;
import com.aspectran.utils.Assert;
import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.ComparableExpressionBase;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.core.types.dsl.SimpleExpression;
import com.querydsl.core.types.dsl.Wildcard;
import com.querydsl.jpa.JPQLQuery;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Extended base repository combining standard JPA CRUD operations from
 * {@link AbstractJpaRepository} with Querydsl {@link EntityQuery} predicate,
 * dynamic sorting, slice, and paginated query helpers.
 *
 * @param <T> the entity type
 * @param <ID> the entity identifier type
 */
public abstract class AbstractQuerydslRepository<T, ID> extends AbstractJpaRepository<T, ID> {

    private final EntityQuery entityQuery;

    private final EntityPath<T> entityPath;

    private final NumberExpression<Long> countExpression;

    /**
     * Constructs a new {@code AbstractQuerydslRepository}.
     * @param entityQuery the integrated {@link EntityQuery} agent
     * @param entityPath the Querydsl Q-type root path (e.g., {@code QVet.vet})
     */
    @SuppressWarnings("unchecked")
    protected AbstractQuerydslRepository(@NonNull EntityQuery entityQuery, @NonNull EntityPath<T> entityPath) {
        super(entityQuery, (Class<T>) entityPath.getType());
        this.entityQuery = entityQuery;
        this.entityPath = entityPath;
        this.countExpression = (entityPath instanceof SimpleExpression<?> se ? se.count() : Wildcard.count);
    }

    /**
     * Returns the {@link EntityQuery} used by this repository.
     * @return the entity query
     */
    protected EntityQuery getEntityQuery() {
        return entityQuery;
    }

    /**
     * Returns the root {@link EntityPath} for this repository's entity type.
     * @return the root entity path
     */
    protected EntityPath<T> getEntityPath() {
        return entityPath;
    }

    /**
     * Starts a Querydsl {@code selectFrom} query on {@link #getEntityPath()}.
     * @return a new {@link JPQLQuery}
     */
    protected JPQLQuery<T> selectFrom() {
        return entityQuery.selectFrom(entityPath);
    }

    /**
     * Finds a single entity matching the given Querydsl predicate.
     * @param predicate the predicate (may be {@code null})
     * @return an {@link Optional} containing the matching entity, or empty
     */
    public Optional<T> findOne(@Nullable Predicate predicate) {
        JPQLQuery<T> query = selectFrom();
        if (predicate != null) {
            query.where(predicate);
        }
        return Optional.ofNullable(query.fetchOne());
    }

    /**
     * Finds all entities matching the given Querydsl predicate.
     * @param predicate the predicate (may be {@code null})
     * @return the matching entities
     */
    public List<T> findAll(@Nullable Predicate predicate) {
        return findAll(predicate, Sort.unsorted());
    }

    /**
     * Finds all entities matching the given predicate sorted by {@code sort}.
     * @param predicate the predicate (may be {@code null})
     * @param sort the sort specification
     * @param allowedSortProperties optional allowlist of permitted sort property names
     * @return the sorted matching entities
     */
    public List<T> findAll(@Nullable Predicate predicate,
                             @NonNull Sort sort,
                             String... allowedSortProperties) {
        JPQLQuery<T> query = selectFrom();
        if (predicate != null) {
            query.where(predicate);
        }
        QuerydslSortSupport.applySort(query, entityPath, sort, allowedSortProperties);
        return query.fetch();
    }

    /**
     * Finds a {@link Page} of entities matching the given predicate.
     * @param predicate the predicate (may be {@code null})
     * @param pageable the pagination and sorting parameters
     * @param allowedSortProperties optional allowlist of permitted sort property names
     * @return a {@link Page} of matching entities
     */
    public Page<T> findAll(@Nullable Predicate predicate,
                           @NonNull Pageable pageable,
                           String... allowedSortProperties) {
        Assert.notNull(pageable, "pageable must not be null");
        JPQLQuery<T> contentQuery = selectFrom();
        JPQLQuery<Long> countQuery = entityQuery.select(countExpression).from(entityPath);
        if (predicate != null) {
            contentQuery.where(predicate);
            countQuery.where(predicate);
        }
        return QuerydslPagingSupport.fetchPage(contentQuery, countQuery, pageable, entityPath, allowedSortProperties);
    }

    /**
     * Finds a {@link Page} of entities matching the given predicate with explicit sort mappings.
     * @param predicate the predicate (may be {@code null})
     * @param pageable the pagination and sorting parameters
     * @param sortMappings mapping from property names to Querydsl sort expressions
     * @return a {@link Page} of matching entities
     */
    public Page<T> findAll(@Nullable Predicate predicate,
                           @NonNull Pageable pageable,
                           @NonNull Map<String, ? extends ComparableExpressionBase<?>> sortMappings) {
        Assert.notNull(pageable, "pageable must not be null");
        JPQLQuery<T> contentQuery = selectFrom();
        JPQLQuery<Long> countQuery = entityQuery.select(countExpression).from(entityPath);
        if (predicate != null) {
            contentQuery.where(predicate);
            countQuery.where(predicate);
        }
        return QuerydslPagingSupport.fetchPage(contentQuery, countQuery, pageable, sortMappings);
    }

    /**
     * Finds a list of entities matching the given predicate and {@link PageQuery},
     * updating {@link PageQuery#getTotalElements()} and {@link PageQuery#getTotalPages()}.
     * @param predicate the predicate (may be {@code null})
     * @param pageQuery the one-based pagination query context
     * @param allowedSortProperties optional allowlist of permitted sort property names
     * @return the fetched list of matching entities
     */
    public List<T> findAll(@Nullable Predicate predicate,
                           @NonNull PageQuery pageQuery,
                           String... allowedSortProperties) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = findAll(predicate, pageQuery.toPageable(), allowedSortProperties);
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Finds a list of entities matching the given predicate and {@link PageQuery}
     * with explicit sort mappings, updating {@link PageQuery#getTotalElements()} and
     * {@link PageQuery#getTotalPages()}.
     * @param predicate the predicate (may be {@code null})
     * @param pageQuery the one-based pagination query context
     * @param sortMappings mapping from property names to Querydsl sort expressions
     * @return the fetched list of matching entities
     */
    public List<T> findAll(@Nullable Predicate predicate,
                           @NonNull PageQuery pageQuery,
                           @NonNull Map<String, ? extends ComparableExpressionBase<?>> sortMappings) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = findAll(predicate, pageQuery.toPageable(), sortMappings);
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Finds a {@link Slice} of entities matching the given predicate without issuing a count query.
     * @param predicate the predicate (may be {@code null})
     * @param pageable the pagination and sorting parameters
     * @param allowedSortProperties optional allowlist of permitted sort property names
     * @return a {@link Slice} of matching entities
     */
    public Slice<T> findSlice(@Nullable Predicate predicate,
                              @NonNull Pageable pageable,
                              String... allowedSortProperties) {
        Assert.notNull(pageable, "pageable must not be null");
        JPQLQuery<T> query = selectFrom();
        if (predicate != null) {
            query.where(predicate);
        }
        QuerydslSortSupport.applySort(query, entityPath, pageable.getSort(), allowedSortProperties);
        return QuerydslPagingSupport.fetchSlice(query, pageable);
    }

    /**
     * Counts entities matching the given Querydsl predicate.
     * @param predicate the predicate (may be {@code null})
     * @return the matching entity count
     */
    public long count(@Nullable Predicate predicate) {
        JPQLQuery<Long> query = entityQuery.select(countExpression).from(entityPath);
        if (predicate != null) {
            query.where(predicate);
        }
        Long total = query.fetchOne();
        return (total != null ? total : 0L);
    }

    /**
     * Returns whether any entity exists matching the given Querydsl predicate.
     * @param predicate the predicate (may be {@code null})
     * @return {@code true} if at least one entity matches, {@code false} otherwise
     */
    public boolean exists(@Nullable Predicate predicate) {
        JPQLQuery<Integer> query = entityQuery.selectOne().from(entityPath);
        if (predicate != null) {
            query.where(predicate);
        }
        return (query.fetchFirst() != null);
    }

}
