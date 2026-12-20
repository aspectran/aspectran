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

/**
 * Pagination information passed to MyBatis queries and helper utilities.
 */
public interface Pageable {

    /**
     * Returns whether this {@code Pageable} contains pagination parameters.
     * @return {@code true} if paged, {@code false} if unpaged
     */
    default boolean isPaged() {
        return true;
    }

    /**
     * Returns whether this {@code Pageable} represents an unpaged request.
     * @return {@code true} if unpaged, {@code false} otherwise
     */
    default boolean isUnpaged() {
        return !isPaged();
    }

    /**
     * Returns the zero-based page index.
     * @return the page number
     */
    int getPageNumber();

    /**
     * Returns the maximum number of items per page.
     * @return the page size
     */
    int getPageSize();

    /**
     * Returns the zero-based offset to be taken according to the page number and size.
     * @return the offset
     */
    long getOffset();

    /**
     * Returns the sorting parameters.
     * @return the sort specification
     */
    Sort getSort();

    /**
     * Returns the {@code Pageable} requesting the next page.
     * @return the next pageable
     */
    Pageable next();

    /**
     * Returns the previous {@code Pageable} or the first page if already on the first page.
     * @return the previous or first pageable
     */
    Pageable previousOrFirst();

    /**
     * Returns the {@code Pageable} requesting the first page.
     * @return the first pageable
     */
    Pageable first();

}
