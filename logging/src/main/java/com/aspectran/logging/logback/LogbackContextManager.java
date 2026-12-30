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
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import com.aspectran.core.context.logging.LoggerInfo;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingStatus;
import com.aspectran.logging.LoggingDefaults;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@link LoggingContextManager} SPI implementation backed by Logback's {@link LoggerContext}
 * and Aspectran's {@link LoggingGroupTurboFilter}.
 *
 * <p>Created: 2026-12-29</p>
 */
public class LogbackContextManager implements LoggingContextManager {

    @Override
    public boolean supports(@Nullable ClassLoader classLoader) {
        return (LoggerFactory.getILoggerFactory() instanceof LoggerContext);
    }

    @Override
    @NonNull
    public LoggingStatus getStatus() {
        LoggerContext loggerContext = getLoggerContext();
        return getStatus(loggerContext);
    }

    /**
     * Returns the {@link LoggingStatus} for a specific {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @return the logging status snapshot
     */
    @NonNull
    public LoggingStatus getStatus(@NonNull LoggerContext loggerContext) {
        Object modeObj = loggerContext.getObject(LogbackLoggingConfigurator.ENGINE_MODE_KEY);
        String engineMode = (modeObj != null ? modeObj.toString() : "STANDARD");

        Object replayedObj = loggerContext.getObject(LogbackLoggingConfigurator.REPLAYED_COUNT_KEY);
        int replayedCount = (replayedObj instanceof Integer count ? count : 0);

        Set<String> appenderNames = new LinkedHashSet<>();
        for (Logger logger : loggerContext.getLoggerList()) {
            Iterator<Appender<ILoggingEvent>> iter = logger.iteratorForAppenders();
            while (iter.hasNext()) {
                Appender<ILoggingEvent> appender = iter.next();
                if (appender != null && appender.getName() != null) {
                    appenderNames.add(appender.getName());
                }
            }
        }

        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, false);
        Map<String, Map<String, String>> groupOverrides = (filter != null ?
                filter.getGroupLoggerLevels() : Collections.emptyMap());

        return new LoggingStatus(
                engineMode,
                System.getProperty(LoggingDefaults.LOGS_DIR_PROPERTY),
                System.getProperty(LoggingDefaults.ARCHIVED_LOGS_DIR_PROPERTY),
                System.getProperty(LoggingDefaults.LOG_CHARSET_PROPERTY),
                new ArrayList<>(appenderNames),
                replayedCount,
                groupOverrides);
    }

    @Override
    @NonNull
    public List<LoggerInfo> getLoggers(@Nullable String filter, boolean configuredOnly) {
        return getLoggers(getLoggerContext(), filter, configuredOnly);
    }

    /**
     * Lists loggers from the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param filter optional case-insensitive substring filter
     * @param configuredOnly whether to return only loggers with explicit level or attached appenders
     * @return sorted list of {@link LoggerInfo}
     */
    @NonNull
    public List<LoggerInfo> getLoggers(
            @NonNull LoggerContext loggerContext,
            @Nullable String filter,
            boolean configuredOnly) {
        Map<String, String> initialLevels = ensureInitialLevels(loggerContext);
        String normalizedFilter = (StringUtils.hasText(filter) ? filter.trim().toLowerCase(Locale.ENGLISH) : null);
        List<LoggerInfo> result = new ArrayList<>();
        for (Logger logger : loggerContext.getLoggerList()) {
            List<String> appenders = collectAppenderNames(logger);
            String initialLevel = initialLevels.get(logger.getName());
            boolean configured = (logger.getLevel() != null || initialLevel != null || !appenders.isEmpty());
            if (configuredOnly && !configured) {
                continue;
            }
            if (normalizedFilter != null &&
                    !logger.getName().toLowerCase(Locale.ENGLISH).contains(normalizedFilter)) {
                continue;
            }
            result.add(toLoggerInfo(logger, appenders, initialLevel));
        }
        result.sort(Comparator.comparing((LoggerInfo info) -> !Logger.ROOT_LOGGER_NAME.equals(info.name()))
                .thenComparing(LoggerInfo::name));
        return result;
    }

    @Override
    @Nullable
    public LoggerInfo getLogger(@NonNull String loggerName) {
        return getLogger(getLoggerContext(), loggerName);
    }

    /**
     * Looks up a logger in the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggerName the logger name (supports {@code "root"} case-insensitively)
     * @return the {@link LoggerInfo}, or {@code null} if not registered
     */
    @Nullable
    public LoggerInfo getLogger(@NonNull LoggerContext loggerContext, @NonNull String loggerName) {
        if (!StringUtils.hasText(loggerName)) {
            return null;
        }
        Map<String, String> initialLevels = ensureInitialLevels(loggerContext);
        String targetName = normalizeLoggerName(loggerName);
        Logger logger = (Logger.ROOT_LOGGER_NAME.equals(targetName) ?
                loggerContext.getLogger(Logger.ROOT_LOGGER_NAME) :
                loggerContext.exists(targetName));
        if (logger == null) {
            return null;
        }
        return toLoggerInfo(logger, collectAppenderNames(logger), initialLevels.get(logger.getName()));
    }

    @Override
    public boolean setLoggerLevel(@NonNull String loggerName, @Nullable String level) {
        return setLoggerLevel(getLoggerContext(), loggerName, level);
    }

    /**
     * Dynamically updates a logger's level in the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggerName the logger name
     * @param level the target level string, or {@code null}/{@code INHERIT} to inherit from parent
     * @return {@code true} if updated, {@code false} if no-op
     */
    public boolean setLoggerLevel(
            @NonNull LoggerContext loggerContext,
            @NonNull String loggerName,
            @Nullable String level) {
        if (!StringUtils.hasText(loggerName)) {
            throw new IllegalArgumentException("Logger name must not be empty");
        }
        ensureInitialLevels(loggerContext);
        String targetName = normalizeLoggerName(loggerName);
        Logger targetLogger = loggerContext.getLogger(targetName);
        if (LogbackAppenderFactory.isInheritToken(level)) {
            if (Logger.ROOT_LOGGER_NAME.equals(targetName)) {
                return false;
            }
            targetLogger.setLevel(null);
            return true;
        }
        Level parsed = LogbackAppenderFactory.parseLevel(level);
        if (parsed == null) {
            throw new IllegalArgumentException("Invalid log level: " + level);
        }
        targetLogger.setLevel(parsed);
        return true;
    }

    @Override
    public boolean resetLoggerLevel(@NonNull String loggerName) {
        return resetLoggerLevel(getLoggerContext(), loggerName);
    }

    /**
     * Resets a logger's level back to its initial configured level captured at startup,
     * or clears it to inherit from its parent if it had no initial configured level.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggerName the logger name (supports {@code "root"} case-insensitively)
     * @return {@code true} if reset, {@code false} if no-op (e.g., resetting {@code root} with no baseline)
     */
    public boolean resetLoggerLevel(@NonNull LoggerContext loggerContext, @NonNull String loggerName) {
        if (!StringUtils.hasText(loggerName)) {
            throw new IllegalArgumentException("Logger name must not be empty");
        }
        Map<String, String> initialLevels = ensureInitialLevels(loggerContext);
        String targetName = normalizeLoggerName(loggerName);
        Logger targetLogger = loggerContext.getLogger(targetName);
        String initialLevel = initialLevels.get(targetName);
        if (StringUtils.hasText(initialLevel)) {
            Level parsed = LogbackAppenderFactory.parseLevel(initialLevel);
            if (parsed != null) {
                targetLogger.setLevel(parsed);
                return true;
            }
        }
        if (Logger.ROOT_LOGGER_NAME.equals(targetName)) {
            return false;
        }
        targetLogger.setLevel(null);
        return true;
    }

    @Override
    @NonNull
    public Map<String, Map<String, String>> getGroupLoggerLevels() {
        return getGroupLoggerLevels(getLoggerContext());
    }

    /**
     * Returns per-group overrides from the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @return snapshot map of group overrides
     */
    @NonNull
    public Map<String, Map<String, String>> getGroupLoggerLevels(@NonNull LoggerContext loggerContext) {
        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, false);
        return (filter != null ? filter.getGroupLoggerLevels() : Collections.emptyMap());
    }

    @Override
    public boolean setGroupLoggerLevel(
            @NonNull String groupName,
            @NonNull String loggerName,
            @Nullable String level) {
        return setGroupLoggerLevel(getLoggerContext(), groupName, loggerName, level);
    }

    /**
     * Sets or clears a group-scoped logger override on the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param groupName the logging group name
     * @param loggerName the logger or package name
     * @param level the target level string, or {@code null}/{@code INHERIT}/{@code RESET} to remove
     * @return {@code true} if updated
     */
    public boolean setGroupLoggerLevel(
            @NonNull LoggerContext loggerContext,
            @NonNull String groupName,
            @NonNull String loggerName,
            @Nullable String level) {
        if (!StringUtils.hasText(groupName)) {
            throw new IllegalArgumentException("Logging group name must not be empty");
        }
        if (!StringUtils.hasText(loggerName)) {
            throw new IllegalArgumentException("Logger name must not be empty");
        }
        if (LogbackAppenderFactory.isInheritToken(level)) {
            LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, false);
            if (filter != null) {
                filter.setGroupLoggerLevel(groupName.trim(), normalizeLoggerName(loggerName), null);
                return true;
            }
            return false;
        }
        Level parsed = LogbackAppenderFactory.parseLevel(level);
        if (parsed == null) {
            throw new IllegalArgumentException("Invalid log level: " + level);
        }
        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, true);
        if (filter != null) {
            filter.setGroupLoggerLevel(groupName.trim(), normalizeLoggerName(loggerName), parsed);
            return true;
        }
        return false;
    }

    @Override
    public boolean resetGroupLoggerLevels(@Nullable String groupName) {
        return resetGroupLoggerLevels(getLoggerContext(), groupName);
    }

    /**
     * Clears dynamic overrides for a specific group or all groups on the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param groupName the logging group name, or {@code null} to clear all
     * @return {@code true} if any overrides were cleared
     */
    public boolean resetGroupLoggerLevels(@NonNull LoggerContext loggerContext, @Nullable String groupName) {
        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, false);
        if (filter == null) {
            return false;
        }
        if (StringUtils.hasText(groupName)) {
            return filter.clearGroup(groupName.trim());
        }
        boolean hadRules = filter.hasOverrides();
        filter.clearAll();
        return hadRules;
    }

    @NonNull
    private LoggerContext getLoggerContext() {
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        if (!(factory instanceof LoggerContext loggerContext)) {
            throw new IllegalStateException("Active SLF4J ILoggerFactory is not a Logback LoggerContext");
        }
        return loggerContext;
    }

    @NonNull
    private String normalizeLoggerName(@NonNull String loggerName) {
        String trimmed = loggerName.trim();
        return ("root".equalsIgnoreCase(trimmed) ? Logger.ROOT_LOGGER_NAME : trimmed);
    }

    @NonNull
    private Map<String, String> ensureInitialLevels(@NonNull LoggerContext loggerContext) {
        Map<String, String> initialLevels = LogbackAppenderFactory.getInitialLevels(loggerContext);
        if (initialLevels == null) {
            initialLevels = LogbackAppenderFactory.captureInitialLevels(loggerContext, true);
        }
        return initialLevels;
    }

    @NonNull
    private LoggerInfo toLoggerInfo(
            @NonNull Logger logger,
            @NonNull List<String> appenderNames,
            @Nullable String initialLevel) {
        Level configured = logger.getLevel();
        Level effective = logger.getEffectiveLevel();
        return new LoggerInfo(
                logger.getName(),
                configured != null ? configured.levelStr : null,
                effective != null ? effective.levelStr : "OFF",
                logger.isAdditive(),
                appenderNames,
                initialLevel);
    }

    @NonNull
    private List<String> collectAppenderNames(@NonNull Logger logger) {
        List<String> names = new ArrayList<>();
        Iterator<Appender<ILoggingEvent>> iter = logger.iteratorForAppenders();
        while (iter.hasNext()) {
            Appender<ILoggingEvent> appender = iter.next();
            if (appender != null && appender.getName() != null) {
                names.add(appender.getName());
            }
        }
        return names;
    }

}
