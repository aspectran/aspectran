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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A slice of data indicating whether a next slice is available without
 * necessarily knowing the total element count.
 *
 * @param <T> the element type
 */
public class Slice<T> implements Iterable<T>, Serializable {

    @Serial
    private static final long serialVersionUID = -3512148512135583727L;

    private final List<T> content;

    private final Pageable pageable;

    private final boolean hasNext;

    /**
     * Creates a new {@code Slice}.
     * @param content the slice elements
     * @param pageable the associated pageable
     * @param hasNext whether another slice follows
     */
    public Slice(@NonNull List<T> content, @NonNull Pageable pageable, boolean hasNext) {
        Assert.notNull(content, "content must not be null");
        Assert.notNull(pageable, "pageable must not be null");
        this.content = Collections.unmodifiableList(new ArrayList<>(content));
        this.pageable = pageable;
        this.hasNext = hasNext;
    }

    /**
     * Returns the zero-based number of the current slice.
     * @return the slice number
     */
    public int getNumber() {
        return (pageable.isPaged() ? pageable.getPageNumber() : 0);
    }

    /**
     * Returns the requested size of the slice.
     * @return the slice size
     */
    public int getSize() {
        return (pageable.isPaged() ? pageable.getPageSize() : content.size());
    }

    /**
     * Returns the number of elements currently in this slice.
     * @return the element count in this slice
     */
    public int getNumberOfElements() {
        return content.size();
    }

    /**
     * Returns the unmodifiable slice content.
     * @return the content list
     */
    public List<T> getContent() {
        return content;
    }

    /**
     * Returns whether the slice has any content.
     * @return {@code true} if non-empty, {@code false} otherwise
     */
    public boolean hasContent() {
        return !content.isEmpty();
    }

    /**
     * Returns the sorting parameters for this slice.
     * @return the sort specification
     */
    public Sort getSort() {
        return pageable.getSort();
    }

    /**
     * Returns the {@link Pageable} that produced this slice.
     * @return the pageable
     */
    public Pageable getPageable() {
        return pageable;
    }

    /**
     * Returns whether this is the first slice.
     * @return {@code true} if first, {@code false} otherwise
     */
    public boolean isFirst() {
        return !hasPrevious();
    }

    /**
     * Returns whether this is the last slice.
     * @return {@code true} if last, {@code false} otherwise
     */
    public boolean isLast() {
        return !hasNext();
    }

    /**
     * Returns whether a next slice exists.
     * @return {@code true} if a next slice exists, {@code false} otherwise
     */
    public boolean hasNext() {
        return hasNext;
    }

    /**
     * Returns whether a previous slice exists.
     * @return {@code true} if a previous slice exists, {@code false} otherwise
     */
    public boolean hasPrevious() {
        return (getNumber() > 0);
    }

    /**
     * Transforms the elements of this slice using the given converter function.
     * @param <U> the target element type
     * @param converter the mapping function
     * @return a mapped {@code Slice}
     */
    public <U> Slice<U> map(@NonNull Function<? super T, ? extends U> converter) {
        return new Slice<>(convertContent(converter), pageable, hasNext);
    }

    protected <U> List<U> convertContent(@NonNull Function<? super T, ? extends U> converter) {
        Assert.notNull(converter, "converter must not be null");
        List<U> mapped = new ArrayList<>(content.size());
        for (T element : content) {
            mapped.add(converter.apply(element));
        }
        return mapped;
    }

    @Override
    @NonNull
    public Iterator<T> iterator() {
        return content.iterator();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Slice<?> other)) {
            return false;
        }
        return (hasNext == other.hasNext &&
                Objects.equals(content, other.content) &&
                Objects.equals(pageable, other.pageable));
    }

    @Override
    public int hashCode() {
        return Objects.hash(content, pageable, hasNext);
    }

}
