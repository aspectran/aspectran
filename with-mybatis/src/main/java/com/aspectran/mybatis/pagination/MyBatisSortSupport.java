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
package com.aspectran.mybatis.pagination;

import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Helper utility that validates {@link Sort} parameters against an explicit
 * allowlist or column mapping and formats SQL-injection-safe {@code ORDER BY}
 * fragments for MyBatis queries.
 */
public final class MyBatisSortSupport {

    private static final Pattern SAFE_COLUMN_IDENTIFIER =
            Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*$");

    private MyBatisSortSupport() {
    }

    /**
     * Converts the given {@link Sort} into a comma-separated {@code ORDER BY} expression
     * list (without the leading {@code ORDER BY} keyword) after verifying that each
     * sort property is both a safe SQL identifier and present in {@code allowedColumns}.
     * @param sort the sort specification
     * @param allowedColumns permitted sort column names
     * @return the sanitized sort expression list, or {@code null} if {@code sort} is unsorted
     * @throws IllegalArgumentException if any requested property is not allowed or is unsafe
     */
    @Nullable
    public static String toOrderByClause(@Nullable Sort sort, String... allowedColumns) {
        if (sort == null || sort.isUnsorted()) {
            return null;
        }
        Set<String> allowlist = (allowedColumns != null && allowedColumns.length > 0 ?
                new LinkedHashSet<>(Arrays.asList(allowedColumns)) : Collections.emptySet());
        if (allowlist.isEmpty()) {
            throw new IllegalArgumentException(
                    "Sorting requires a non-empty allowlist of permitted column names to prevent SQL injection");
        }

        StringBuilder sb = new StringBuilder();
        for (Sort.Order order : sort) {
            String property = order.getProperty();
            if (!allowlist.contains(property)) {
                throw new IllegalArgumentException("Sort column '" + property +
                        "' is not permitted; allowed columns: " + allowlist);
            }
            String safeColumn = validateColumnIdentifier(property);
            appendOrderClause(sb, safeColumn, order);
        }
        return sb.toString();
    }

    /**
     * Converts the given {@link Sort} into a comma-separated {@code ORDER BY} expression
     * list (without the leading {@code ORDER BY} keyword) by resolving logical property
     * names through {@code columnMappings}.
     * @param sort the sort specification
     * @param columnMappings mapping from API property names to SQL column expressions
     * @return the sanitized sort expression list, or {@code null} if {@code sort} is unsorted
     * @throws IllegalArgumentException if any requested property is unmapped or maps to an unsafe identifier
     */
    @Nullable
    public static String toOrderByClause(@Nullable Sort sort,
                                         @NonNull Map<String, String> columnMappings) {
        Assert.notNull(columnMappings, "columnMappings must not be null");
        if (sort == null || sort.isUnsorted()) {
            return null;
        }
        if (columnMappings.isEmpty()) {
            throw new IllegalArgumentException(
                    "Sorting requires a non-empty column mapping to prevent SQL injection");
        }

        StringBuilder sb = new StringBuilder();
        for (Sort.Order order : sort) {
            String property = order.getProperty();
            String mappedColumn = columnMappings.get(property);
            if (mappedColumn == null) {
                throw new IllegalArgumentException("Sort property '" + property +
                        "' is not mapped; allowed properties: " + columnMappings.keySet());
            }
            String safeColumn = validateColumnIdentifier(mappedColumn);
            appendOrderClause(sb, safeColumn, order);
        }
        return sb.toString();
    }

    /**
     * Validates that the given SQL column name (optionally table-aliased such as
     * {@code m.created_at}) matches strict SQL identifier syntax.
     * @param column the SQL column identifier
     * @return the validated column identifier
     * @throws IllegalArgumentException if the identifier contains unsafe characters
     */
    public static @NonNull String validateColumnIdentifier(@NonNull String column) {
        Assert.hasText(column, "Sort column must not be null or empty");
        if (!SAFE_COLUMN_IDENTIFIER.matcher(column).matches()) {
            throw new IllegalArgumentException("Unsafe SQL sort column identifier: '" + column + "'");
        }
        return column;
    }

    private static void appendOrderClause(@NonNull StringBuilder sb,
                                          @NonNull String column,
                                          Sort.@NonNull Order order) {
        if (!sb.isEmpty()) {
            sb.append(", ");
        }
        sb.append(column).append(' ').append(order.getDirection().name());
        if (order.getNullHandling() == Sort.NullHandling.NULLS_FIRST) {
            sb.append(" NULLS FIRST");
        } else if (order.getNullHandling() == Sort.NullHandling.NULLS_LAST) {
            sb.append(" NULLS LAST");
        }
    }

}
