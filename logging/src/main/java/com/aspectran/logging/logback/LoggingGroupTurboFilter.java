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
package com.aspectran.logging.logback;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.service.CoreService;
import com.aspectran.core.service.CoreServiceHolder;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Marker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * A Logback {@link TurboFilter} that enables per-logging-group log level overrides
 * without altering global logger levels across unrelated contexts.
 * <p>When no group overrides are registered, {@link #decide} immediately returns
 * {@link FilterReply#NEUTRAL} on a fast path with negligible overhead.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingGroupTurboFilter extends TurboFilter {

    /** Registered name of this filter inside a Logback {@code LoggerContext}. */
    public static final String FILTER_NAME = "ASPECTRAN-GROUP-FILTER";

    private final ConcurrentMap<String, ConcurrentMap<String, Level>> groupLoggerLevels =
            new ConcurrentHashMap<>();

    /**
     * Instantiates a new LoggingGroupTurboFilter.
     */
    public LoggingGroupTurboFilter() {
        setName(FILTER_NAME);
    }

    /**
     * Sets or removes a logger level override for a specific logging group.
     * @param groupName the logging group name
     * @param loggerName the logger or package name (or {@code "root"})
     * @param level the override level, or {@code null} to remove the override
     */
    public void setGroupLoggerLevel(@NonNull String groupName,
                                    @NonNull String loggerName,
                                    @Nullable Level level) {
        if (!StringUtils.hasText(groupName) || !StringUtils.hasText(loggerName)) {
            return;
        }
        String normalizedLogger = ("root".equalsIgnoreCase(loggerName) ?
                Logger.ROOT_LOGGER_NAME : loggerName);
        if (level == null) {
            ConcurrentMap<String, Level> levels = groupLoggerLevels.get(groupName);
            if (levels != null) {
                levels.remove(normalizedLogger);
                if (levels.isEmpty()) {
                    groupLoggerLevels.remove(groupName, levels);
                }
            }
        } else {
            groupLoggerLevels
                    .computeIfAbsent(groupName, k -> new ConcurrentHashMap<>())
                    .put(normalizedLogger, level);
        }
    }

    /**
     * Clears all overrides for the specified logging group.
     * @param groupName the logging group name
     * @return {@code true} if any overrides existed for the group
     */
    public boolean clearGroup(@NonNull String groupName) {
        return (groupLoggerLevels.remove(groupName) != null);
    }

    /**
     * Clears all per-group overrides across all groups.
     */
    public void clearAll() {
        groupLoggerLevels.clear();
    }

    /**
     * Returns whether at least one group-level override is currently registered.
     * @return {@code true} if overrides exist
     */
    public boolean hasOverrides() {
        return !groupLoggerLevels.isEmpty();
    }

    /**
     * Returns an immutable snapshot of all active group logger level overrides.
     * @return map of group name to logger-level string map
     */
    @NonNull
    public Map<String, Map<String, String>> getGroupLoggerLevels() {
        if (groupLoggerLevels.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Map<String, String>> snapshot = new LinkedHashMap<>();
        for (Map.Entry<String, ConcurrentMap<String, Level>> entry : groupLoggerLevels.entrySet()) {
            Map<String, String> levels = new LinkedHashMap<>();
            for (Map.Entry<String, Level> loggerEntry : entry.getValue().entrySet()) {
                levels.put(loggerEntry.getKey(), loggerEntry.getValue().levelStr);
            }
            if (!levels.isEmpty()) {
                snapshot.put(entry.getKey(), Collections.unmodifiableMap(levels));
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    @Override
    public FilterReply decide(Marker marker,
                              Logger logger,
                              Level level,
                              String format,
                              Object[] params,
                              Throwable t) {
        if (groupLoggerLevels.isEmpty() || logger == null || level == null) {
            return FilterReply.NEUTRAL;
        }
        String groupName = resolveCurrentGroup();
        if (!StringUtils.hasText(groupName)) {
            return FilterReply.NEUTRAL;
        }
        Map<String, Level> rules = groupLoggerLevels.get(groupName);
        if (rules == null || rules.isEmpty()) {
            return FilterReply.NEUTRAL;
        }
        Level overrideLevel = findMatchingLevel(rules, logger.getName());
        if (overrideLevel == null) {
            return FilterReply.NEUTRAL;
        }
        return (level.isGreaterOrEqual(overrideLevel) ? FilterReply.ACCEPT : FilterReply.DENY);
    }

    @Nullable
    private String resolveCurrentGroup() {
        String groupName = LoggingGroupHelper.get();
        if (groupName != null) {
            return groupName;
        }
        CoreService service = CoreServiceHolder.acquire();
        if (service != null) {
            ActivityContext context = service.getActivityContext();
            if (context != null) {
                return context.getName();
            }
        }
        return null;
    }

    @Nullable
    private Level findMatchingLevel(@NonNull Map<String, Level> rules, @NonNull String loggerName) {
        Level matched = rules.get(loggerName);
        if (matched != null) {
            return matched;
        }
        String candidate = loggerName;
        while (true) {
            int lastDot = candidate.lastIndexOf('.');
            if (lastDot <= 0) {
                break;
            }
            candidate = candidate.substring(0, lastDot);
            matched = rules.get(candidate);
            if (matched != null) {
                return matched;
            }
        }
        return rules.get(Logger.ROOT_LOGGER_NAME);
    }

}
