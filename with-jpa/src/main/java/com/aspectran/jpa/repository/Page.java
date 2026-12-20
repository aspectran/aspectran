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
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * A page is a sublist of a list of objects along with total count and page metadata.
 *
 * @param <T> the element type
 */
public class Page<T> extends Slice<T> {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long totalElements;

    /**
     * Creates a new {@code Page} with the given content, pageable, and total element count.
     * @param content the page elements
     * @param pageable the associated pageable
     * @param totalElements the total number of matching elements
     */
    public Page(@NonNull List<T> content, @NonNull Pageable pageable, long totalElements) {
        super(content, pageable, computeHasNext(content, pageable, totalElements));
        this.totalElements = Math.max(0L, totalElements);
    }

    /**
     * Builds a {@link Page} while avoiding unnecessary count query invocations when
     * the total number of elements can be inferred from the returned content.
     * @param <T> the element type
     * @param content the fetched page elements
     * @param pageable the associated pageable
     * @param totalSupplier lazy supplier for the total count query
     * @return a populated {@link Page}
     */
    public static <T> @NonNull Page<T> of(@NonNull List<T> content,
                                          @NonNull Pageable pageable,
                                          @NonNull LongSupplier totalSupplier) {
        Assert.notNull(content, "content must not be null");
        Assert.notNull(pageable, "pageable must not be null");
        Assert.notNull(totalSupplier, "totalSupplier must not be null");

        if (pageable.isUnpaged()) {
            return new Page<>(content, pageable, content.size());
        }
        long offset = pageable.getOffset();
        int pageSize = pageable.getPageSize();
        if (offset == 0L && content.size() < pageSize) {
            return new Page<>(content, pageable, content.size());
        }
        if (offset > 0L && !content.isEmpty() && content.size() < pageSize) {
            return new Page<>(content, pageable, offset + content.size());
        }
        return new Page<>(content, pageable, totalSupplier.getAsLong());
    }

    private static boolean computeHasNext(@NonNull List<?> content, @NonNull Pageable pageable, long totalElements) {
        if (pageable.isUnpaged()) {
            return false;
        }
        return ((pageable.getOffset() + content.size()) < totalElements);
    }

    /**
     * Returns the total number of matching elements across all pages.
     * @return the total element count
     */
    public long getTotalElements() {
        return totalElements;
    }

    /**
     * Returns the total number of pages.
     * @return the total page count
     */
    public int getTotalPages() {
        int size = getSize();
        return (size == 0 ? 1 : (int) Math.ceil((double) totalElements / (double) size));
    }

    @Override
    public <U> Page<U> map(@NonNull Function<? super T, ? extends U> converter) {
        return new Page<>(convertContent(converter), getPageable(), totalElements);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Page<?> other)) {
            return false;
        }
        return (super.equals(other) && totalElements == other.totalElements);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), totalElements);
    }

}
