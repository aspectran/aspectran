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

import com.aspectran.core.activity.Translet;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Mutable, one-based pagination query and result context designed for Aspectran
 * web controllers, view templates, and MyBatis mappers.
 *
 * <p>Unlike the immutable zero-based {@link PageRequest}/{@link Page} pair,
 * {@code PageQuery} uses one-based page numbers ({@code 1, 2, ...}), parses
 * request parameters directly from a {@link Translet}, holds query filter
 * parameters via {@link #withParam(String, Object)}, optionally carries a
 * validated {@link Sort}/{@code orderByClause}, executes queries via
 * {@link #fetch(Function, LongSupplier)}, and exposes pagination fields
 * directly for MyBatis XML statements ({@code offset}, {@code size},
 * {@code limit}, {@code sliceLimit}, {@code orderByClause}, {@code params}).</p>
 */
public class PageQuery implements Serializable {

    @Serial
    private static final long serialVersionUID = 897786490609753161L;

    public static final int DEFAULT_PAGE_SIZE = 10;

    public static final String DEFAULT_PAGE_PARAM = "page";

    public static final String DEFAULT_SIZE_PARAM = "size";

    private final int number;

    private final int size;

    private final long offset;

    private long totalElements;

    private int totalPages;

    private Sort sort = Sort.unsorted();

    @Nullable
    private String orderByClause;

    private Map<String, Object> params;

    /**
     * Creates a new {@code PageQuery} with the given one-based page number and page size.
     * @param number the one-based page number (must be at least 1)
     * @param size the page size (must be at least 1)
     */
    public PageQuery(int number, int size) {
        Assert.isTrue(number >= 1, "number must be at least 1");
        Assert.isTrue(size >= 1, "size must be at least 1");
        this.number = number;
        this.size = size;
        this.offset = (long) (number - 1) * size;
    }

    /**
     * Returns the one-based current page number ({@code 1, 2, ...}).
     * @return the one-based page number
     */
    public int getNumber() {
        return number;
    }

    /**
     * Returns the page size.
     * @return the page size
     */
    public int getSize() {
        return size;
    }

    /**
     * Alias for {@link #getSize()} for MyBatis XML queries expecting {@code #{limit}}.
     * @return the page size limit
     */
    public int getLimit() {
        return size;
    }

    /**
     * Returns {@code size + 1} for {@link Slice} queries that detect whether a next
     * page exists without executing a count query.
     * @return {@code size + 1}
     */
    public int getSliceLimit() {
        return size + 1;
    }

    /**
     * Returns the zero-based row offset.
     * @return the zero-based offset
     */
    public long getOffset() {
        return offset;
    }

    /**
     * Returns the total number of matching elements.
     * @return the total element count
     */
    public long getTotalElements() {
        return totalElements;
    }

    /**
     * Sets the total number of matching elements and computes {@link #getTotalPages()}.
     * @param totalElements the total element count
     */
    public void setTotalElements(long totalElements) {
        this.totalElements = Math.max(0L, totalElements);
        this.totalPages = (this.totalElements > 0L ? (int) ((this.totalElements - 1L) / size + 1L) : 0);
    }

    /**
     * Computes and sets {@link #getTotalElements()} while skipping {@code totalSupplier}
     * whenever the total count can be inferred from a partial first or non-empty last page.
     * @param actualPageSize the number of rows returned for the current page
     * @param totalSupplier lazy supplier executing the count query when required
     */
    public void setTotalElements(int actualPageSize, @NonNull LongSupplier totalSupplier) {
        Assert.notNull(totalSupplier, "totalSupplier must not be null");
        if (actualPageSize < size && (isFirstPage() || actualPageSize > 0)) {
            setTotalElements(offset + actualPageSize);
        } else {
            setTotalElements(totalSupplier.getAsLong());
        }
    }

    /**
     * Returns the total number of pages.
     * @return the total page count
     */
    public int getTotalPages() {
        return totalPages;
    }

    /**
     * Returns whether the fetched row count is smaller than the configured page size.
     * @param actualPageSize the number of rows returned
     * @return {@code true} if fewer rows than {@link #getSize()} were returned
     */
    public boolean isPartialPage(int actualPageSize) {
        return (actualPageSize < size);
    }

    /**
     * Returns whether this is the first page ({@code number == 1}).
     * @return {@code true} if on the first page
     */
    public boolean isFirstPage() {
        return (number == 1);
    }

    /**
     * Returns whether this is the last page.
     * @return {@code true} if on the last page or when there are no pages
     */
    public boolean isLastPage() {
        return (totalPages == 0 || number >= totalPages);
    }

    /**
     * Returns whether a previous page exists.
     * @return {@code true} if a previous page exists
     */
    public boolean hasPreviousPage() {
        return (number > 1);
    }

    /**
     * Returns whether a next page exists.
     * @return {@code true} if a next page exists
     */
    public boolean hasNextPage() {
        return (number < totalPages);
    }

    /**
     * Returns the configured {@link Sort} specification.
     * @return the sort specification
     */
    public Sort getSort() {
        return sort;
    }

    /**
     * Returns the SQL-injection-validated {@code ORDER BY} expression list
     * (without the leading {@code ORDER BY} keyword), or {@code null} if unsorted.
     * @return the validated sort expression, or {@code null}
     */
    @Nullable
    public String getOrderByClause() {
        return orderByClause;
    }

    /**
     * Attaches a {@link Sort} specification validated against {@code allowedSortColumns}
     * and populates {@link #getOrderByClause()}.
     * @param sort the sort specification
     * @param allowedSortColumns permitted SQL column names
     * @return this {@code PageQuery} for chaining
     */
    public PageQuery withSort(@Nullable Sort sort, String... allowedSortColumns) {
        this.sort = (sort != null ? sort : Sort.unsorted());
        this.orderByClause = (this.sort.isSorted() ?
                MyBatisSortSupport.toOrderByClause(this.sort, allowedSortColumns) : null);
        return this;
    }

    /**
     * Attaches a {@link Sort} specification translated and validated via
     * {@code sortColumnMappings}, and populates {@link #getOrderByClause()}.
     * @param sort the sort specification
     * @param sortColumnMappings mapping from property names to SQL column identifiers
     * @return this {@code PageQuery} for chaining
     */
    public PageQuery withSort(@Nullable Sort sort, @NonNull Map<String, String> sortColumnMappings) {
        this.sort = (sort != null ? sort : Sort.unsorted());
        this.orderByClause = (this.sort.isSorted() ?
                MyBatisSortSupport.toOrderByClause(this.sort, sortColumnMappings) : null);
        return this;
    }

    /**
     * Adds or replaces a query filter parameter in {@link #getParams()}.
     * @param name the parameter name
     * @param value the parameter value
     * @return this {@code PageQuery} for chaining
     */
    public PageQuery withParam(@NonNull String name, @Nullable Object value) {
        Assert.hasText(name, "name must not be null or empty");
        touchParams().put(name, value);
        return this;
    }

    /**
     * Copies all entries from {@code params} into {@link #getParams()}.
     * @param params the parameter map to copy
     * @return this {@code PageQuery} for chaining
     */
    public PageQuery withParams(@Nullable Map<String, ?> params) {
        if (params != null && !params.isEmpty()) {
            touchParams().putAll(params);
        }
        return this;
    }

    /**
     * Returns the mutable query parameter map bound as {@code params} in MyBatis XML.
     * @return the parameter map
     */
    @NonNull
    public Map<String, Object> getParams() {
        return touchParams();
    }

    private Map<String, Object> touchParams() {
        if (params == null) {
            params = new HashMap<>();
        }
        return params;
    }

    /**
     * Executes {@code contentFetcher} with this {@code PageQuery}, updates
     * {@link #getTotalElements()} and {@link #getTotalPages()} (skipping
     * {@code totalSupplier} when a partial page makes the count obvious),
     * and returns the fetched list.
     * @param <T> the element type
     * @param contentFetcher function fetching rows for this {@code PageQuery}
     * @param totalSupplier lazy supplier executing the count query when required
     * @return the fetched list of rows
     */
    public <T> List<T> fetch(@NonNull Function<PageQuery, List<T>> contentFetcher,
                             @NonNull LongSupplier totalSupplier) {
        Assert.notNull(contentFetcher, "contentFetcher must not be null");
        Assert.notNull(totalSupplier, "totalSupplier must not be null");
        List<T> content = contentFetcher.apply(this);
        setTotalElements(content.size(), totalSupplier);
        return content;
    }

    /**
     * Executes {@code contentFetcher} and returns an immutable {@link Page} snapshot.
     * @param <T> the element type
     * @param contentFetcher function fetching rows for this {@code PageQuery}
     * @param totalSupplier lazy supplier executing the count query when required
     * @return a populated {@link Page}
     */
    public <T> @NonNull Page<T> fetchPage(@NonNull Function<PageQuery, List<T>> contentFetcher,
                                          @NonNull LongSupplier totalSupplier) {
        List<T> content = fetch(contentFetcher, totalSupplier);
        return toPage(content);
    }

    /**
     * Converts this {@code PageQuery} into a zero-based {@link Pageable}.
     * @return a zero-based {@link PageRequest}
     */
    public @NonNull Pageable toPageable() {
        return PageRequest.of(number - 1, size, sort);
    }

    /**
     * Wraps the given {@code content} together with this {@code PageQuery}'s pagination
     * state into an immutable {@link Page}.
     * @param <T> the element type
     * @param content the fetched rows for this page
     * @return a populated {@link Page}
     */
    public <T> @NonNull Page<T> toPage(@NonNull List<T> content) {
        return new Page<>(content, toPageable(), totalElements);
    }

    /**
     * Creates a {@code PageQuery} by reading {@code page} and {@code size} parameters
     * from {@code translet} using {@value #DEFAULT_PAGE_SIZE} as the default page size.
     * @param translet the current translet
     * @return a new {@code PageQuery}
     */
    public static @NonNull PageQuery of(@NonNull Translet translet) {
        return of(translet, DEFAULT_PAGE_SIZE);
    }

    /**
     * Creates a {@code PageQuery} by reading {@code page} and {@code size} parameters
     * from {@code translet}.
     * @param translet the current translet
     * @param defaultPageSize the fallback page size when {@code size} is absent or invalid
     * @return a new {@code PageQuery}
     */
    public static @NonNull PageQuery of(@NonNull Translet translet, int defaultPageSize) {
        return of(translet, defaultPageSize, DEFAULT_PAGE_PARAM, DEFAULT_SIZE_PARAM);
    }

    /**
     * Creates a {@code PageQuery} by reading custom page and size parameter names
     * from {@code translet}.
     * @param translet the current translet
     * @param defaultPageSize the fallback page size when the size parameter is absent or invalid
     * @param pageParamName the request parameter name for the one-based page number
     * @param sizeParamName the request parameter name for the page size
     * @return a new {@code PageQuery}
     */
    public static @NonNull PageQuery of(@NonNull Translet translet,
                                        int defaultPageSize,
                                        @NonNull String pageParamName,
                                        @NonNull String sizeParamName) {
        Assert.notNull(translet, "translet must not be null");
        Assert.hasText(pageParamName, "pageParamName must not be null or empty");
        Assert.hasText(sizeParamName, "sizeParamName must not be null or empty");
        int fallbackSize = (defaultPageSize >= 1 ? defaultPageSize : DEFAULT_PAGE_SIZE);
        int number = parsePositiveInt(translet.getParameter(pageParamName), 1);
        int size = parsePositiveInt(translet.getParameter(sizeParamName), fallbackSize);
        return new PageQuery(number, size);
    }

    /**
     * Creates a {@code PageQuery} with the given one-based page number and page size,
     * clamping values below 1 to defaults ({@code 1} and {@value #DEFAULT_PAGE_SIZE}).
     * @param number the one-based page number
     * @param size the page size
     * @return a new {@code PageQuery}
     */
    public static @NonNull PageQuery of(int number, int size) {
        int safeNumber = (number >= 1 ? number : 1);
        int safeSize = (size >= 1 ? size : DEFAULT_PAGE_SIZE);
        return new PageQuery(safeNumber, safeSize);
    }

    private static int parsePositiveInt(@Nullable String value, int defaultValue) {
        if (StringUtils.hasText(value)) {
            try {
                int parsed = Integer.parseInt(value.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return defaultValue;
    }

}
