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

/**
 * Immutable snapshot describing a single runtime logger's level and appender bindings.
 *
 * @param name the logger name (e.g., {@code "ROOT"} or a package/class name)
 * @param configuredLevel the explicitly configured level, or {@code null} if inherited
 * @param effectiveLevel the effective level applied at runtime
 * @param additive whether log events propagate to parent loggers
 * @param appenderNames names of appenders directly attached to this logger
 * @param initialLevel the initial configured level captured at startup, or {@code null} if none
 *
 * <p>Created: 2026-12-29</p>
 */
public record LoggerInfo(
        @NonNull String name,
        @Nullable String configuredLevel,
        @NonNull String effectiveLevel,
        boolean additive,
        @NonNull List<String> appenderNames,
        @Nullable String initialLevel) {

    public LoggerInfo {
        appenderNames = List.copyOf(appenderNames);
    }

    /**
     * Creates a {@link LoggerInfo} without an initial level snapshot.
     * @param name the logger name
     * @param configuredLevel the explicitly configured level, or {@code null} if inherited
     * @param effectiveLevel the effective level applied at runtime
     * @param additive whether log events propagate to parent loggers
     * @param appenderNames names of appenders directly attached to this logger
     */
    public LoggerInfo(
            @NonNull String name,
            @Nullable String configuredLevel,
            @NonNull String effectiveLevel,
            boolean additive,
            @NonNull List<String> appenderNames) {
        this(name, configuredLevel, effectiveLevel, additive, appenderNames, null);
    }

}
