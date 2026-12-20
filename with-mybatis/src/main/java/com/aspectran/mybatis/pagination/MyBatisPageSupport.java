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
import org.apache.ibatis.session.RowBounds;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Helper utilities for integrating {@link Pageable}, {@link Page}, {@link Slice},
 * and {@link MyBatisSortSupport} with MyBatis queries.
 */
public final class MyBatisPageSupport {

    private MyBatisPageSupport() {
    }

    /**
     * Converts a {@link Pageable} into a MyBatis {@link RowBounds}.
     * Returns {@link RowBounds#DEFAULT} when {@code pageable} is unpaged.
     * @param pageable the pagination request
     * @return the corresponding {@link RowBounds}
     */
    public static @NonNull RowBounds toRowBounds(@NonNull Pageable pageable) {
        Assert.notNull(pageable, "pageable must not be null");
        if (pageable.isUnpaged()) {
            return RowBounds.DEFAULT;
        }
        return new RowBounds((int) pageable.getOffset(), pageable.getPageSize());
    }

    /**
     * Executes a page query via {@code contentFetcher} and builds a {@link Page},
     * skipping {@code totalSupplier} whenever the total element count can be deduced
     * from a partial first or last page.
     * @param <T> the element type
     * @param pageable the pagination request
     * @param contentFetcher function fetching page rows for {@code pageable}
     * @param totalSupplier lazy supplier executing the count query when required
     * @return a populated {@link Page}
     */
    public static <T> @NonNull Page<T> fetchPage(@NonNull Pageable pageable,
                                                 @NonNull Function<Pageable, List<T>> contentFetcher,
                                                 @NonNull LongSupplier totalSupplier) {
        Assert.notNull(pageable, "pageable must not be null");
        Assert.notNull(contentFetcher, "contentFetcher must not be null");
        Assert.notNull(totalSupplier, "totalSupplier must not be null");

        List<T> content = contentFetcher.apply(pageable);
        return Page.of(content, pageable, totalSupplier);
    }

    /**
     * Builds a {@link Slice} from a list fetched with limit {@code pageable.getPageSize() + 1}
     * without running a count query.
     * @param <T> the element type
     * @param fetchedRows rows returned by the slice query
     * @param pageable the pagination request
     * @return a populated {@link Slice}
     */
    public static <T> @NonNull Slice<T> toSlice(@NonNull List<T> fetchedRows, @NonNull Pageable pageable) {
        return Slice.of(fetchedRows, pageable);
    }

    /**
     * Populates standard pagination and validated sort keys into a MyBatis parameter map
     * ({@code offset}, {@code limit}, {@code sliceLimit}, {@code pageNumber},
     * {@code pageSize}, and {@code orderByClause}).
     * @param params the mutable MyBatis parameter map
     * @param pageable the pagination request
     * @param allowedSortColumns optional permitted sort columns
     */
    public static void applyPaginationParameters(@NonNull Map<String, Object> params,
                                                 @NonNull Pageable pageable,
                                                 String... allowedSortColumns) {
        Assert.notNull(params, "params must not be null");
        Assert.notNull(pageable, "pageable must not be null");
        applyBounds(params, pageable);
        String orderBy = (pageable.getSort().isSorted() ?
                MyBatisSortSupport.toOrderByClause(pageable.getSort(), allowedSortColumns) : null);
        params.put("orderByClause", orderBy);
    }

    /**
     * Populates standard pagination and mapped sort keys into a MyBatis parameter map
     * ({@code offset}, {@code limit}, {@code sliceLimit}, {@code pageNumber},
     * {@code pageSize}, and {@code orderByClause}).
     * @param params the mutable MyBatis parameter map
     * @param pageable the pagination request
     * @param sortColumnMappings mapping from property names to SQL column identifiers
     */
    public static void applyPaginationParameters(@NonNull Map<String, Object> params,
                                                 @NonNull Pageable pageable,
                                                 @NonNull Map<String, String> sortColumnMappings) {
        Assert.notNull(params, "params must not be null");
        Assert.notNull(pageable, "pageable must not be null");
        applyBounds(params, pageable);
        String orderBy = (pageable.getSort().isSorted() ?
                MyBatisSortSupport.toOrderByClause(pageable.getSort(), sortColumnMappings) : null);
        params.put("orderByClause", orderBy);
    }

    private static void applyBounds(@NonNull Map<String, Object> params, @NonNull Pageable pageable) {
        if (pageable.isPaged()) {
            params.put("offset", pageable.getOffset());
            params.put("limit", pageable.getPageSize());
            params.put("sliceLimit", pageable.getPageSize() + 1);
            params.put("pageNumber", pageable.getPageNumber());
            params.put("pageSize", pageable.getPageSize());
        } else {
            params.put("offset", 0L);
            params.put("pageNumber", 0);
        }
    }

}
