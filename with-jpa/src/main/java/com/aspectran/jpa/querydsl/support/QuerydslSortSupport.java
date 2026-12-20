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

import com.aspectran.jpa.repository.Sort;
import com.aspectran.utils.Assert;
import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.Expression;
import com.querydsl.core.types.Order;
import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.dsl.ComparableExpressionBase;
import com.querydsl.core.types.dsl.PathBuilder;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.jpa.JPQLQuery;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Utility methods for safely translating {@link Sort} specifications into
 * Querydsl {@link OrderSpecifier} clauses.
 */
public final class QuerydslSortSupport {

    private QuerydslSortSupport() {
    }

    /**
     * Applies the given {@link Sort} to the Querydsl query against {@code root},
     * optionally restricting sortable property names to an allowlist.
     * @param <T> the query result type
     * @param query the Querydsl query
     * @param root the root {@link EntityPath}
     * @param sort the sort specification
     * @param allowedProperties optional allowlist of permitted sort property names
     * @return the query with {@code orderBy} clauses applied
     */
    public static <T> JPQLQuery<T> applySort(@NonNull JPQLQuery<T> query,
                                             @NonNull EntityPath<?> root,
                                             @Nullable Sort sort,
                                             String... allowedProperties) {
        Set<String> allowlist = (allowedProperties != null && allowedProperties.length > 0 ?
                new HashSet<>(Arrays.asList(allowedProperties)) : null);
        return applySort(query, root, sort, allowlist);
    }

    /**
     * Applies the given {@link Sort} to the Querydsl query against {@code root},
     * optionally restricting sortable property names to {@code allowedProperties}.
     * @param <T> the query result type
     * @param query the Querydsl query
     * @param root the root {@link EntityPath}
     * @param sort the sort specification
     * @param allowedProperties optional collection of permitted sort property names
     * @return the query with {@code orderBy} clauses applied
     */
    public static <T> JPQLQuery<T> applySort(@NonNull JPQLQuery<T> query,
                                             @NonNull EntityPath<?> root,
                                             @Nullable Sort sort,
                                             @Nullable Collection<String> allowedProperties) {
        Assert.notNull(query, "query must not be null");
        Assert.notNull(root, "root must not be null");
        if (sort == null || sort.isUnsorted()) {
            return query;
        }
        OrderSpecifier<?>[] specifiers = toOrderSpecifiers(root, sort, allowedProperties);
        return (specifiers.length > 0 ? query.orderBy(specifiers) : query);
    }

    /**
     * Applies the given {@link Sort} using an explicit mapping from property names
     * to Querydsl {@link ComparableExpressionBase} expressions. Any property not
     * present in {@code propertyMappings} causes an {@link IllegalArgumentException}.
     * @param <T> the query result type
     * @param query the Querydsl query
     * @param sort the sort specification
     * @param propertyMappings mapping from allowed property names to Querydsl expressions
     * @return the query with {@code orderBy} clauses applied
     */
    public static <T> JPQLQuery<T> applySort(@NonNull JPQLQuery<T> query,
                                             @Nullable Sort sort,
                                             @NonNull Map<String, ? extends ComparableExpressionBase<?>> propertyMappings) {
        Assert.notNull(query, "query must not be null");
        Assert.notNull(propertyMappings, "propertyMappings must not be null");
        if (sort == null || sort.isUnsorted()) {
            return query;
        }

        List<OrderSpecifier<?>> specifiers = new ArrayList<>();
        for (Sort.Order sortOrder : sort) {
            ComparableExpressionBase<?> expression = propertyMappings.get(sortOrder.getProperty());
            if (expression == null) {
                throw new IllegalArgumentException("Unsupported sort property: " + sortOrder.getProperty());
            }
            Expression<?> target = (sortOrder.isIgnoreCase() && expression instanceof StringExpression strExpr ?
                    strExpr.lower() : expression);
            specifiers.add(createOrderSpecifier(sortOrder.isAscending() ? Order.ASC : Order.DESC, target));
        }
        return (specifiers.isEmpty() ? query : query.orderBy(specifiers.toArray(new OrderSpecifier<?>[0])));
    }

    /**
     * Converts a {@link Sort} into Querydsl {@link OrderSpecifier} instances.
     * @param root the root {@link EntityPath}
     * @param sort the sort specification
     * @param allowedProperties optional allowlist of permitted sort property names
     * @return array of order specifiers
     */
    public static OrderSpecifier<?> @NonNull [] toOrderSpecifiers(@NonNull EntityPath<?> root,
                                                                 @NonNull Sort sort,
                                                                 @Nullable Collection<String> allowedProperties) {
        Assert.notNull(root, "root must not be null");
        Assert.notNull(sort, "sort must not be null");
        if (sort.isUnsorted()) {
            return new OrderSpecifier<?>[0];
        }

        Set<String> allowlist = (allowedProperties != null && !allowedProperties.isEmpty() ?
                (allowedProperties instanceof Set<String> set ? set : new HashSet<>(allowedProperties)) : null);
        PathBuilder<?> rootPath = new PathBuilder<>(root.getType(), root.getMetadata());

        List<OrderSpecifier<?>> specifiers = new ArrayList<>();
        for (Sort.Order sortOrder : sort) {
            String property = sortOrder.getProperty();
            if (allowlist != null && !allowlist.contains(property)) {
                throw new IllegalArgumentException("Unsupported sort property: " + property);
            }
            PathBuilder<?> targetPath = resolvePropertyPath(rootPath, property);
            Expression<?> expr = (sortOrder.isIgnoreCase() ?
                    rootPath.getString(property).lower() : targetPath);
            Order order = (sortOrder.isAscending() ? Order.ASC : Order.DESC);
            specifiers.add(createOrderSpecifier(order, expr));
        }
        return specifiers.toArray(new OrderSpecifier<?>[0]);
    }

    private static PathBuilder<?> resolvePropertyPath(@NonNull PathBuilder<?> rootPath, @NonNull String property) {
        String[] segments = property.split("\\.");
        PathBuilder<?> current = rootPath;
        for (String segment : segments) {
            Assert.hasText(segment, "Invalid sort property: " + property);
            current = current.get(segment);
        }
        return current;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static @NonNull OrderSpecifier<?> createOrderSpecifier(Order order, Expression<?> target) {
        return new OrderSpecifier(order, target);
    }

}
