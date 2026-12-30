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
package com.aspectran.core.context.logging;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Service Provider Interface (SPI) for runtime inspection and dynamic control of the
 * underlying logging backend (such as Logback via {@code aspectran-logging}).
 *
 * <p>Created: 2026-12-29</p>
 */
public interface LoggingContextManager {

    /**
     * Checks whether this manager supports the active SLF4J logging backend
     * visible to the given class loader.
     * @param classLoader the class loader to inspect, or {@code null}
     * @return {@code true} if supported
     */
    boolean supports(@Nullable ClassLoader classLoader);

    /**
     * Returns a runtime summary of the logging subsystem.
     * @return the current {@link LoggingStatus}
     */
    @NonNull
    LoggingStatus getStatus();

    /**
     * Lists loggers matching the optional keyword filter.
     * @param filter case-insensitive substring filter applied to logger names, or {@code null} for all
     * @param configuredOnly {@code true} to return only loggers with an explicit level or attached appenders
     * @return ordered list of matching {@link LoggerInfo} entries
     */
    @NonNull
    List<LoggerInfo> getLoggers(@Nullable String filter, boolean configuredOnly);

    /**
     * Looks up a specific logger by name (supports {@code "root"} case-insensitively).
     * @param loggerName the logger name
     * @return the {@link LoggerInfo}, or {@code null} if no such logger exists
     */
    @Nullable
    LoggerInfo getLogger(@NonNull String loggerName);

    /**
     * Dynamically updates a logger's level at runtime.
     * @param loggerName the logger name (or {@code "root"})
     * @param level the target level (e.g., {@code TRACE}, {@code DEBUG}, {@code INFO}, {@code WARN},
     *              {@code ERROR}, {@code OFF}), or {@code null}/{@code INHERIT} to inherit from parent
     * @return {@code true} if the logger level was updated, {@code false} if no-op (e.g., inheriting root)
     * @throws IllegalArgumentException if {@code level} is not a recognized log level
     */
    boolean setLoggerLevel(@NonNull String loggerName, @Nullable String level);

    /**
     * Resets a logger's level back to its initial configured level captured at startup,
     * or clears it to inherit from its parent if it had no initial configured level.
     * @param loggerName the logger name (or {@code "root"})
     * @return {@code true} if the logger level was reset, {@code false} if no-op (e.g., resetting
     *         {@code root} when no initial level was captured)
     */
    default boolean resetLoggerLevel(@NonNull String loggerName) {
        return setLoggerLevel(loggerName, null);
    }

    /**
     * Returns all active per-logging-group logger level overrides.
     * @return map of logging group name to logger-level overrides
     */
    @NonNull
    Map<String, Map<String, String>> getGroupLoggerLevels();

    /**
     * Sets or removes a logger level override scoped to a specific logging group.
     * @param groupName the logging group name
     * @param loggerName the logger or package name (or {@code "root"})
     * @param level the target level, or {@code null}/{@code INHERIT}/{@code RESET} to remove
     * @return {@code true} if updated
     * @throws IllegalArgumentException if {@code level} is not a recognized log level
     */
    boolean setGroupLoggerLevel(@NonNull String groupName,
                                @NonNull String loggerName,
                                @Nullable String level);

    /**
     * Clears dynamic overrides for a specific logging group, or for all groups when
     * {@code groupName} is {@code null}.
     * @param groupName the logging group name, or {@code null} to clear all groups
     * @return {@code true} if any overrides were removed
     */
    boolean resetGroupLoggerLevels(@Nullable String groupName);

}
