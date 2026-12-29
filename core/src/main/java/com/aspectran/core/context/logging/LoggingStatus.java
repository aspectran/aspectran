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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable runtime summary of the active logging subsystem.
 *
 * @param engineMode the active engine mode (e.g., {@code "PROGRAMMATIC"} or {@code "EXTERNAL_XML"})
 * @param logsDir resolved directory for active log files, or {@code null}
 * @param archivedLogsDir resolved directory for rolled/archived log files, or {@code null}
 * @param charset active log charset name, or {@code null}
 * @param activeAppenders names of active appenders across configured loggers
 * @param replayedBootEventCount number of early bootstrap log events replayed on startup
 * @param groupOverrides per-logging-group logger level overrides currently active
 *
 * <p>Created: 2026-12-29</p>
 */
public record LoggingStatus(
        @NonNull String engineMode,
        @Nullable String logsDir,
        @Nullable String archivedLogsDir,
        @Nullable String charset,
        @NonNull List<String> activeAppenders,
        int replayedBootEventCount,
        @NonNull Map<String, Map<String, String>> groupOverrides) {

    public LoggingStatus {
        activeAppenders = List.copyOf(activeAppenders);
        Map<String, Map<String, String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> entry : groupOverrides.entrySet()) {
            copy.put(entry.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(entry.getValue())));
        }
        groupOverrides = Collections.unmodifiableMap(copy);
    }

}
