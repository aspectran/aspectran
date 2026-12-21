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
package com.aspectran.jpa.repository;

import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * Default {@link Pageable} implementation using zero-based page numbers.
 */
public final class PageRequest implements Pageable, Serializable {

    @Serial
    private static final long serialVersionUID = 1604281542621814718L;

    private final int pageNumber;

    private final int pageSize;

    private final Sort sort;

    private PageRequest(int pageNumber, int pageSize, @NonNull Sort sort) {
        Assert.isTrue(pageNumber >= 0, "pageNumber must not be negative");
        Assert.isTrue(pageSize >= 1, "pageSize must be at least 1");
        Assert.notNull(sort, "sort must not be null");
        this.pageNumber = pageNumber;
        this.pageSize = pageSize;
        this.sort = sort;
    }

    /**
     * Creates a new unsorted {@code PageRequest}.
     * @param page zero-based page index
     * @param size number of elements per page (at least 1)
     * @return a new {@code PageRequest}
     */
    public static @NonNull PageRequest of(int page, int size) {
        return of(page, size, Sort.unsorted());
    }

    /**
     * Creates a new sorted {@code PageRequest}.
     * @param page zero-based page index
     * @param size number of elements per page (at least 1)
     * @param sort the sort specification
     * @return a new {@code PageRequest}
     */
    public static @NonNull PageRequest of(int page, int size, @NonNull Sort sort) {
        return new PageRequest(page, size, sort);
    }

    /**
     * Creates a new sorted {@code PageRequest} with the given direction and properties.
     * @param page zero-based page index
     * @param size number of elements per page (at least 1)
     * @param direction sort direction
     * @param properties sort properties
     * @return a new {@code PageRequest}
     */
    public static @NonNull PageRequest of(int page, int size,
                                          Sort.@NonNull Direction direction,
                                          String @NonNull ... properties) {
        return of(page, size, Sort.by(direction, properties));
    }

    /**
     * Returns an unpaged {@link Pageable} instance.
     * @return an unpaged {@code Pageable}
     */
    public static @NonNull Pageable unpaged() {
        return Unpaged.INSTANCE;
    }

    /**
     * Returns an unpaged {@link Pageable} instance with sorting applied.
     * @param sort the sort specification
     * @return a sorted unpaged {@code Pageable}
     */
    public static @NonNull Pageable unpaged(@NonNull Sort sort) {
        Assert.notNull(sort, "sort must not be null");
        return (sort.isUnsorted() ? Unpaged.INSTANCE : new Unpaged(sort));
    }

    @Override
    public int getPageNumber() {
        return pageNumber;
    }

    @Override
    public int getPageSize() {
        return pageSize;
    }

    @Override
    public long getOffset() {
        return (long) pageNumber * (long) pageSize;
    }

    @Override
    public Sort getSort() {
        return sort;
    }

    @Override
    @NonNull
    public PageRequest next() {
        return new PageRequest(pageNumber + 1, pageSize, sort);
    }

    @Override
    public PageRequest previousOrFirst() {
        return (pageNumber == 0 ? this : new PageRequest(pageNumber - 1, pageSize, sort));
    }

    @Override
    @NonNull
    public PageRequest first() {
        return new PageRequest(0, pageSize, sort);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PageRequest other)) {
            return false;
        }
        return (pageNumber == other.pageNumber &&
                pageSize == other.pageSize &&
                Objects.equals(sort, other.sort));
    }

    @Override
    public int hashCode() {
        return Objects.hash(pageNumber, pageSize, sort);
    }

    @Override
    public String toString() {
        return "PageRequest [page=" + pageNumber + ", size=" + pageSize + ", sort=" + sort + "]";
    }

    private static final class Unpaged implements Pageable, Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private static final Unpaged INSTANCE = new Unpaged(Sort.unsorted());

        private final Sort sort;

        private Unpaged(Sort sort) {
            this.sort = sort;
        }

        @Override
        public boolean isPaged() {
            return false;
        }

        @Override
        public int getPageNumber() {
            throw new UnsupportedOperationException("Unpaged has no pageNumber");
        }

        @Override
        public int getPageSize() {
            throw new UnsupportedOperationException("Unpaged has no pageSize");
        }

        @Override
        public long getOffset() {
            throw new UnsupportedOperationException("Unpaged has no offset");
        }

        @Override
        public Sort getSort() {
            return sort;
        }

        @Override
        public Pageable next() {
            return this;
        }

        @Override
        public Pageable previousOrFirst() {
            return this;
        }

        @Override
        public Pageable first() {
            return this;
        }

    }

}
