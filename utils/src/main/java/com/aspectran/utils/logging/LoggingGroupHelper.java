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
package com.aspectran.utils.logging;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Utility class for managing a logical "logging group" identifier for the current thread.
 * <p>
 * A logging group is a string that ties a sequence of log events together
 * (for example, per HTTP request, background job, or user session). Instead of
 * allocating and copying a full SLF4J MDC map on every switch, this helper stores
 * the active group identifier in a dedicated {@link ThreadLocal}, achieving
 * zero-allocation context binding across thread hops.
 * </p>
 *
 * <h2>Usage</h2>
 * <pre>{@code
 * try (LoggingGroupHelper.Scope scope = LoggingGroupHelper.scope("request-12345")) {
 *     // perform work and write logs
 * }
 * }</pre>
 * <p>
 * Or using explicit {@link #set(String)} and {@link #clear()} calls:
 * </p>
 * <pre>{@code
 * try {
 *     LoggingGroupHelper.set("request-12345");
 *     // perform work and write logs
 * } finally {
 *     LoggingGroupHelper.clear();
 * }
 * }</pre>
 *
 * Thread-safety note: values are stored per-thread. When using executors or
 * asynchronous frameworks, propagate the logging group explicitly to worker
 * threads and restore or clear it upon completion.
 */
public abstract class LoggingGroupHelper {

    /**
     * Key name traditionally used to identify the logging group (e.g., in MDC fallback or logback sifting).
     */
    public static final String LOGGING_GROUP = "LOGGING_GROUP";

    private static final ThreadLocal<String> groupHolder = new ThreadLocal<>();

    /**
     * Returns the logging group associated with the current thread, or {@code null} if none is set.
     * @return the active logging group name, or {@code null}
     */
    @Nullable
    public static String get() {
        return groupHolder.get();
    }

    /**
     * Associates the given group name with the current thread. If {@code null} is passed,
     * the current thread's logging group is cleared.
     * @param groupName the logical group identifier to associate with subsequent log events
     *                  on the current thread, or {@code null} to clear it
     */
    public static void set(@Nullable String groupName) {
        if (groupName != null) {
            groupHolder.set(groupName);
        } else {
            groupHolder.remove();
        }
    }

    /**
     * Removes the logging group from the current thread. It is safe to
     * call this method even if no logging group was previously set.
     */
    public static void clear() {
        groupHolder.remove();
    }

    /**
     * Sets the given logging group for the current thread and returns an {@link AutoCloseable}
     * {@link Scope} that restores the previous logging group when closed.
     * @param groupName the logical group identifier to apply within the scope,
     *                  or {@code null} to clear it within the scope
     * @return a scope handle that restores the previous state on {@link Scope#close()}
     */
    @NonNull
    public static Scope scope(@Nullable String groupName) {
        String previous = groupHolder.get();
        set(groupName);
        return new Scope(previous);
    }

    /**
     * An {@link AutoCloseable} scope handle that restores the previous logging group
     * on the current thread when closed.
     */
    public static final class Scope implements AutoCloseable {

        @Nullable
        private final String previous;

        private Scope(@Nullable String previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous != null) {
                groupHolder.set(previous);
            } else {
                groupHolder.remove();
            }
        }

    }

}
