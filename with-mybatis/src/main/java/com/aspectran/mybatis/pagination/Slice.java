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
 * requiring a total element count query.
 *
 * @param <T> the element type
 */
public class Slice<T> implements Iterable<T>, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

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
     * Builds a {@link Slice} from a query result that fetched up to
     * {@code pageable.getPageSize() + 1} rows.
     * @param <T> the element type
     * @param fetchedRows the fetched rows
     * @param pageable the associated pageable
     * @return a populated {@link Slice}
     */
    public static <T> @NonNull Slice<T> of(@NonNull List<T> fetchedRows, @NonNull Pageable pageable) {
        Assert.notNull(fetchedRows, "fetchedRows must not be null");
        Assert.notNull(pageable, "pageable must not be null");
        if (pageable.isUnpaged()) {
            return new Slice<>(fetchedRows, pageable, false);
        }
        int pageSize = pageable.getPageSize();
        boolean hasNext = (fetchedRows.size() > pageSize);
        List<T> content = (hasNext ? fetchedRows.subList(0, pageSize) : fetchedRows);
        return new Slice<>(content, pageable, hasNext);
    }

    public int getNumber() {
        return (pageable.isPaged() ? pageable.getPageNumber() : 0);
    }

    public int getSize() {
        return (pageable.isPaged() ? pageable.getPageSize() : content.size());
    }

    public int getNumberOfElements() {
        return content.size();
    }

    public List<T> getContent() {
        return content;
    }

    public boolean hasContent() {
        return !content.isEmpty();
    }

    public Sort getSort() {
        return pageable.getSort();
    }

    public Pageable getPageable() {
        return pageable;
    }

    public boolean isFirst() {
        return !hasPrevious();
    }

    public boolean isLast() {
        return !hasNext();
    }

    public boolean hasNext() {
        return hasNext;
    }

    public boolean hasPrevious() {
        return (getNumber() > 0);
    }

    public Pageable nextPageable() {
        return pageable.next();
    }

    public Pageable previousPageable() {
        return (hasPrevious() ? pageable.previousOrFirst() : PageRequest.unpaged());
    }

    public <U> Slice<U> map(@NonNull Function<? super T, ? extends U> converter) {
        return new Slice<>(convertContent(converter), pageable, hasNext);
    }

    protected <U> List<U> convertContent(@NonNull Function<? super T, ? extends U> converter) {
        Assert.notNull(converter, "converter must not be null");
        List<U> converted = new ArrayList<>(content.size());
        for (T item : content) {
            converted.add(converter.apply(item));
        }
        return converted;
    }

    @Override
    public @NonNull Iterator<T> iterator() {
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
                content.equals(other.content) &&
                pageable.equals(other.pageable));
    }

    @Override
    public int hashCode() {
        return Objects.hash(content, pageable, hasNext);
    }

}
