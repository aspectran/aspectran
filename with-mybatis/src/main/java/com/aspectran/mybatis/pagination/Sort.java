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
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * Immutable sort specification for MyBatis queries.
 */
public final class Sort implements Iterable<Sort.Order>, Serializable {

    @Serial
    private static final long serialVersionUID = -1817880394881440810L;

    private static final Sort UNSORTED = new Sort(Collections.emptyList());

    private final List<Order> orders;

    private Sort(@NonNull List<Order> orders) {
        this.orders = List.copyOf(orders);
    }

    /**
     * Returns an unsorted {@code Sort} instance.
     * @return an unsorted {@code Sort}
     */
    public static Sort unsorted() {
        return UNSORTED;
    }

    /**
     * Creates a new {@code Sort} with ascending order for the given properties.
     * @param properties the property or column names to sort by
     * @return a new {@code Sort}
     */
    public static @NonNull Sort by(String @NonNull ... properties) {
        return by(Direction.ASC, properties);
    }

    /**
     * Creates a new {@code Sort} with the given direction and properties.
     * @param direction the sort direction
     * @param properties the property or column names to sort by
     * @return a new {@code Sort}
     */
    public static @NonNull Sort by(@NonNull Direction direction, String @NonNull ... properties) {
        Assert.notNull(direction, "direction must not be null");
        Assert.notNull(properties, "properties must not be null");
        if (properties.length == 0) {
            return UNSORTED;
        }
        List<Order> list = new ArrayList<>(properties.length);
        for (String property : properties) {
            list.add(new Order(direction, property));
        }
        return new Sort(list);
    }

    /**
     * Creates a new {@code Sort} for the given {@link Order} instances.
     * @param orders the sort orders
     * @return a new {@code Sort}
     */
    public static @NonNull Sort by(Order @NonNull ... orders) {
        Assert.notNull(orders, "orders must not be null");
        return (orders.length == 0 ? UNSORTED : new Sort(Arrays.asList(orders)));
    }

    /**
     * Creates a new {@code Sort} from a list of {@link Order} instances.
     * @param orders the sort orders
     * @return a new {@code Sort}
     */
    public static @NonNull Sort by(@NonNull List<Order> orders) {
        Assert.notNull(orders, "orders must not be null");
        return (orders.isEmpty() ? UNSORTED : new Sort(orders));
    }

    /**
     * Returns whether this {@code Sort} has any sort orders.
     * @return {@code true} if sorted, {@code false} otherwise
     */
    public boolean isSorted() {
        return !orders.isEmpty();
    }

    /**
     * Returns whether this {@code Sort} is unsorted.
     * @return {@code true} if unsorted, {@code false} otherwise
     */
    public boolean isUnsorted() {
        return orders.isEmpty();
    }

    /**
     * Returns an unmodifiable list of {@link Order} definitions.
     * @return the sort orders
     */
    public List<Order> getOrders() {
        return orders;
    }

    /**
     * Returns a new {@code Sort} combining this sort's orders followed by {@code other}'s orders.
     * @param other another {@code Sort} to append
     * @return the combined {@code Sort}
     */
    public Sort and(@NonNull Sort other) {
        Assert.notNull(other, "other must not be null");
        if (other.isUnsorted()) {
            return this;
        }
        if (this.isUnsorted()) {
            return other;
        }
        List<Order> combined = new ArrayList<>(this.orders.size() + other.orders.size());
        combined.addAll(this.orders);
        combined.addAll(other.orders);
        return new Sort(combined);
    }

    @Override
    public @NonNull Iterator<Order> iterator() {
        return orders.iterator();
    }

    @Override
    public boolean equals(Object obj) {
        return (this == obj || (obj instanceof Sort other && orders.equals(other.orders)));
    }

    @Override
    public int hashCode() {
        return orders.hashCode();
    }

    @Override
    public String toString() {
        return (orders.isEmpty() ? "UNSORTED" : orders.toString());
    }

    /**
     * Sort direction enumeration.
     */
    public enum Direction {
        ASC,
        DESC;

        public boolean isAscending() {
            return (this == ASC);
        }

        public boolean isDescending() {
            return (this == DESC);
        }
    }

    /**
     * Null handling enumeration for sort orders.
     */
    public enum NullHandling {
        NATIVE,
        NULLS_FIRST,
        NULLS_LAST
    }

    /**
     * Immutable property-level sort order.
     */
    public static final class Order implements Serializable {

        @Serial
        private static final long serialVersionUID = 3680064138438571727L;

        private final Direction direction;

        private final String property;

        private final NullHandling nullHandling;

        public Order(@NonNull Direction direction, @NonNull String property) {
            this(direction, property, NullHandling.NATIVE);
        }

        public Order(@NonNull Direction direction, @NonNull String property, @NonNull NullHandling nullHandling) {
            Assert.notNull(direction, "direction must not be null");
            Assert.hasText(property, "property must not be null or empty");
            Assert.notNull(nullHandling, "nullHandling must not be null");
            this.direction = direction;
            this.property = property;
            this.nullHandling = nullHandling;
        }

        public static @NonNull Order asc(@NonNull String property) {
            return new Order(Direction.ASC, property);
        }

        public static @NonNull Order desc(@NonNull String property) {
            return new Order(Direction.DESC, property);
        }

        public Direction getDirection() {
            return direction;
        }

        public String getProperty() {
            return property;
        }

        public NullHandling getNullHandling() {
            return nullHandling;
        }

        @NonNull
        public Order with(@NonNull NullHandling nullHandling) {
            return new Order(direction, property, nullHandling);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Order other)) {
                return false;
            }
            return (direction == other.direction &&
                    Objects.equals(property, other.property) &&
                    nullHandling == other.nullHandling);
        }

        @Override
        public int hashCode() {
            return Objects.hash(direction, property, nullHandling);
        }

        @Override
        public String toString() {
            return property + ": " + direction + (nullHandling != NullHandling.NATIVE ? " (" + nullHandling + ")" : "");
        }

    }

}
