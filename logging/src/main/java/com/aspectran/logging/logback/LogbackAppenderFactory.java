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
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.sift.SiftingAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy;
import ch.qos.logback.core.util.FileSize;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.LoggingChannelConfig;
import com.aspectran.core.context.config.LoggingConfig;
import com.aspectran.core.context.config.LoggingConsoleConfig;
import com.aspectran.core.context.config.LoggingFileConfig;
import com.aspectran.logging.LoggingDefaults;
import com.aspectran.logging.LoggingGroupDiscriminator;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.apon.Parameters;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Programmatically builds standard Logback appenders, rolling policies, and logger
 * levels from {@link AspectranConfig} and {@link LoggingConfig} without requiring XML files.
 *
 * <p>Created: 2026-12-29</p>
 */
public final class LogbackAppenderFactory {

    /** Name of the default sifting file appender. */
    public static final String SIFT_APPENDER_NAME = "SIFT";

    /** Name of the default console appender. */
    public static final String CONSOLE_APPENDER_NAME = "CONSOLE";

    /** Name of the dedicated scheduler sifting file appender. */
    public static final String SCHEDULER_APPENDER_NAME = "SIFT-SCHEDULER";

    /** Name of the dedicated access-log sifting file appender. */
    public static final String ACCESSLOG_APPENDER_NAME = "SIFT-ACCESSLOG";

    /** LoggerContext object key storing initial configured logger levels. */
    public static final String INITIAL_LEVELS_KEY =
            LogbackAppenderFactory.class.getName() + ".INITIAL_LEVELS";

    private LogbackAppenderFactory() {
    }

    /**
     * Populates the given {@link LoggerContext} with standard Aspectran appenders and logger levels.
     * @param loggerContext the target Logback {@link LoggerContext}
     * @param aspectranConfig the resolved {@link AspectranConfig}
     */
    public static void configure(
            @NonNull LoggerContext loggerContext,
            @NonNull AspectranConfig aspectranConfig) {
        configure(loggerContext, aspectranConfig.getLoggingConfig());
    }

    /**
     * Populates the given {@link LoggerContext} with standard Aspectran appenders and logger levels.
     * @param loggerContext the target Logback {@link LoggerContext}
     * @param loggingConfig the resolved {@link LoggingConfig}, or {@code null} for defaults
     */
    public static void configure(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConfig loggingConfig) {

        String logsDir = resolveLogsDir();
        String archivedLogsDir = resolveArchivedLogsDir(logsDir);
        Charset charset = resolveCharset(loggingConfig);
        String defaultGroup = (loggingConfig != null && StringUtils.hasText(loggingConfig.getDefaultGroup()) ?
                loggingConfig.getDefaultGroup() : LoggingDefaults.DEFAULT_LOGGING_GROUP);

        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.setLevel(Level.INFO);

        // 1. Default sifting rolling file appender (SIFT)
        LoggingFileConfig fileConfig = (loggingConfig != null ? loggingConfig.getFileConfig() : null);
        if (fileConfig == null || fileConfig.isEnabled()) {
            String maxFileSize = firstNonEmpty(fileConfig != null ? fileConfig.getMaxFileSize() : null,
                    LoggingDefaults.DEFAULT_MAX_FILE_SIZE);
            int maxHistory = (fileConfig != null && fileConfig.hasMaxHistory() ?
                    fileConfig.getMaxHistory() : LoggingDefaults.DEFAULT_MAX_HISTORY);
            String totalSizeCap = firstNonEmpty(fileConfig != null ? fileConfig.getTotalSizeCap() : null,
                    LoggingDefaults.DEFAULT_TOTAL_SIZE_CAP);
            String pattern = firstNonEmpty(fileConfig != null ? fileConfig.getPattern() : null,
                    LoggingDefaults.DEFAULT_LOG_PATTERN);
            String customFileNamePattern = (fileConfig != null ? fileConfig.getFileNamePattern() : null);

            SiftingAppender siftAppender = createSiftingFileAppender(
                    loggerContext, SIFT_APPENDER_NAME, "FILE", "",
                    defaultGroup, logsDir, archivedLogsDir, charset,
                    maxFileSize, maxHistory, totalSizeCap, pattern, customFileNamePattern);
            rootLogger.addAppender(siftAppender);
        }

        // 2. Optional console appender (CONSOLE)
        LoggingConsoleConfig consoleConfig = (loggingConfig != null ? loggingConfig.getConsoleConfig() : null);
        if (isConsoleEnabled(consoleConfig)) {
            ConsoleAppender<ILoggingEvent> consoleAppender = createConsoleAppender(
                    loggerContext, consoleConfig, charset);
            rootLogger.addAppender(consoleAppender);
        }

        // 3. Dedicated scheduler channel (SIFT-SCHEDULER)
        LoggingChannelConfig schedulerConfig = (loggingConfig != null ? loggingConfig.getSchedulerConfig() : null);
        if (schedulerConfig == null || schedulerConfig.isEnabled()) {
            configureChannel(loggerContext, schedulerConfig,
                    SCHEDULER_APPENDER_NAME, "FILE-SCHEDULER", "-scheduler",
                    defaultGroup, logsDir, archivedLogsDir, charset,
                    new String[] { LoggingDefaults.DEFAULT_SCHEDULER_LOGGER },
                    Level.DEBUG, LoggingDefaults.DEFAULT_SCHEDULER_PATTERN);
        }

        // 4. Dedicated access-log channel (SIFT-ACCESSLOG)
        LoggingChannelConfig accesslogConfig = (loggingConfig != null ? loggingConfig.getAccesslogConfig() : null);
        if (accesslogConfig == null || accesslogConfig.isEnabled()) {
            configureChannel(loggerContext, accesslogConfig,
                    ACCESSLOG_APPENDER_NAME, "FILE-ACCESSLOG", "-access",
                    defaultGroup, logsDir, archivedLogsDir, charset,
                    LoggingDefaults.DEFAULT_ACCESSLOG_LOGGERS,
                    Level.INFO, LoggingDefaults.DEFAULT_ACCESSLOG_PATTERN);
        }

        // 5. Framework defaults and user-declared level overrides
        loggerContext.getLogger("com.aspectran").setLevel(Level.INFO);
        loggerContext.getLogger("org.quartz").setLevel(Level.INFO);
        loggerContext.getLogger("org.apache.ibatis").setLevel(Level.ERROR);

        applyLoggerLevels(loggerContext, loggingConfig, true);
        applyGroupLevels(loggerContext, loggingConfig, true);
        captureInitialLevels(loggerContext, true);
    }

    /**
     * Captures the current explicit logger levels in the given {@link LoggerContext} as the
     * baseline snapshot used when resetting loggers back to their initial configuration.
     * @param loggerContext the target {@link LoggerContext}
     * @param overwriteExisting {@code true} to replace any previous snapshot, {@code false} to only
     *                          add entries for loggers not yet present in the snapshot
     * @return the captured initial-level map
     */
    @NonNull
    public static Map<String, String> captureInitialLevels(
            @NonNull LoggerContext loggerContext,
            boolean overwriteExisting) {
        Map<String, String> snapshot = (overwriteExisting ? null : getInitialLevels(loggerContext));
        if (snapshot == null) {
            snapshot = new ConcurrentHashMap<>();
            for (Logger logger : loggerContext.getLoggerList()) {
                Level level = logger.getLevel();
                if (level != null) {
                    snapshot.put(logger.getName(), level.levelStr);
                }
            }
            loggerContext.putObject(INITIAL_LEVELS_KEY, snapshot);
        } else {
            for (Logger logger : loggerContext.getLoggerList()) {
                Level level = logger.getLevel();
                if (level != null) {
                    snapshot.putIfAbsent(logger.getName(), level.levelStr);
                }
            }
        }
        return snapshot;
    }

    /**
     * Returns the previously captured initial logger levels for the given {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @return the initial-level map, or {@code null} if not yet captured
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public static Map<String, String> getInitialLevels(@NonNull LoggerContext loggerContext) {
        Object obj = loggerContext.getObject(INITIAL_LEVELS_KEY);
        if (obj instanceof Map<?, ?> map) {
            return (Map<String, String>)map;
        }
        return null;
    }

    /**
     * Applies logger-to-level overrides declared in {@link LoggingConfig#getLoggerNames()}.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggingConfig the logging configuration, may be {@code null}
     */
    public static void applyLoggerLevels(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConfig loggingConfig) {
        applyLoggerLevels(loggerContext, loggingConfig, true);
    }

    /**
     * Applies logger-to-level overrides declared in {@link LoggingConfig#getLoggerNames()}.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggingConfig the logging configuration, may be {@code null}
     * @param allowOverwriteRootAndExisting whether to overwrite {@code root} or loggers with existing explicit levels
     */
    public static void applyLoggerLevels(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConfig loggingConfig,
            boolean allowOverwriteRootAndExisting) {
        if (loggingConfig == null) {
            return;
        }
        String[] loggerNames = loggingConfig.getLoggerNames();
        if (loggerNames == null) {
            return;
        }
        for (String name : loggerNames) {
            if (!StringUtils.hasText(name)) {
                continue;
            }
            String levelStr = loggingConfig.getLoggerLevel(name);
            String targetName = ("root".equalsIgnoreCase(name) ? Logger.ROOT_LOGGER_NAME : name);
            if (!allowOverwriteRootAndExisting && Logger.ROOT_LOGGER_NAME.equals(targetName)) {
                continue;
            }
            Logger targetLogger = loggerContext.getLogger(targetName);
            if (!allowOverwriteRootAndExisting && targetLogger.getLevel() != null) {
                continue;
            }
            if (isInheritToken(levelStr)) {
                if (!Logger.ROOT_LOGGER_NAME.equals(targetName)) {
                    targetLogger.setLevel(null);
                }
            } else if (StringUtils.hasText(levelStr)) {
                Level parsed = parseLevel(levelStr);
                if (parsed != null) {
                    targetLogger.setLevel(parsed);
                } else {
                    loggerContext.getLogger(LogbackAppenderFactory.class)
                            .warn("Ignoring invalid log level '{}' for logger '{}'", levelStr, name);
                }
            }
        }
    }

    /**
     * Applies per-group logger level overrides declared in {@link LoggingConfig#getGroupNames()}
     * to the context's {@link LoggingGroupTurboFilter}.
     * @param loggerContext the target {@link LoggerContext}
     * @param loggingConfig the logging configuration, may be {@code null}
     * @param clearExisting whether to clear existing rules before applying
     */
    public static void applyGroupLevels(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConfig loggingConfig,
            boolean clearExisting) {
        LoggingGroupTurboFilter filter = getGroupTurboFilter(loggerContext, false);
        if (clearExisting && filter != null) {
            filter.clearAll();
        }
        if (loggingConfig == null) {
            return;
        }
        String[] groupNames = loggingConfig.getGroupNames();
        if (groupNames == null || groupNames.length == 0) {
            return;
        }
        filter = getGroupTurboFilter(loggerContext, true);
        assert filter != null;
        for (String groupName : groupNames) {
            Parameters groupLevels = loggingConfig.getGroupLoggerLevels(groupName);
            if (groupLevels == null) {
                continue;
            }
            String[] loggerNames = groupLevels.getParameterNames();
            if (loggerNames == null) {
                continue;
            }
            for (String loggerName : loggerNames) {
                String levelStr = groupLevels.getString(loggerName);
                if (isInheritToken(levelStr)) {
                    filter.setGroupLoggerLevel(groupName, loggerName, null);
                } else {
                    Level parsed = parseLevel(levelStr);
                    if (parsed != null) {
                        filter.setGroupLoggerLevel(groupName, loggerName, parsed);
                    } else {
                        loggerContext.getLogger(LogbackAppenderFactory.class)
                                .warn("Ignoring invalid group log level '{}' for group '{}', logger '{}'",
                                        levelStr, groupName, loggerName);
                    }
                }
            }
        }
    }

    /**
     * Finds or optionally registers the shared {@link LoggingGroupTurboFilter} on the given context.
     * @param loggerContext the target {@link LoggerContext}
     * @param createIfMissing whether to create and register the filter if absent
     * @return the {@link LoggingGroupTurboFilter}, or {@code null} if absent and not created
     */
    @Nullable
    public static LoggingGroupTurboFilter getGroupTurboFilter(
            @NonNull LoggerContext loggerContext,
            boolean createIfMissing) {
        for (TurboFilter tf : loggerContext.getTurboFilterList()) {
            if (tf instanceof LoggingGroupTurboFilter groupFilter) {
                return groupFilter;
            }
        }
        if (!createIfMissing) {
            return null;
        }
        LoggingGroupTurboFilter groupFilter = new LoggingGroupTurboFilter();
        groupFilter.setContext(loggerContext);
        groupFilter.start();
        loggerContext.addTurboFilter(groupFilter);
        return groupFilter;
    }

    /**
     * Parses a Logback {@link Level} string case-insensitively.
     * @param levelStr the level string
     * @return the parsed {@link Level}, or {@code null} if unrecognized
     */
    @Nullable
    public static Level parseLevel(@Nullable String levelStr) {
        if (!StringUtils.hasText(levelStr)) {
            return null;
        }
        String normalized = levelStr.trim().toUpperCase(Locale.ENGLISH);
        return switch (normalized) {
            case "ALL", "TRACE" -> Level.TRACE;
            case "DEBUG" -> Level.DEBUG;
            case "INFO" -> Level.INFO;
            case "WARN" -> Level.WARN;
            case "ERROR" -> Level.ERROR;
            case "OFF" -> Level.OFF;
            default -> null;
        };
    }

    /**
     * Checks whether the given level token represents inherited/reset state.
     * @param levelStr the level token
     * @return {@code true} if {@code INHERIT}, {@code INHERITED}, {@code RESET}, or {@code NULL}
     */
    public static boolean isInheritToken(@Nullable String levelStr) {
        if (levelStr == null) {
            return true;
        }
        String normalized = levelStr.trim().toUpperCase(Locale.ENGLISH);
        return ("INHERIT".equals(normalized) || "INHERITED".equals(normalized) ||
                "RESET".equals(normalized) || "NULL".equals(normalized));
    }

    private static void configureChannel(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingChannelConfig channelConfig,
            @NonNull String appenderName,
            @NonNull String childPrefix,
            @NonNull String fileSuffix,
            @NonNull String defaultGroup,
            @NonNull String logsDir,
            @NonNull String archivedLogsDir,
            @NonNull Charset charset,
            @NonNull String[] defaultLoggers,
            @NonNull Level defaultLevel,
            @NonNull String defaultPattern) {
        String maxFileSize = firstNonEmpty(channelConfig != null ? channelConfig.getMaxFileSize() : null,
                LoggingDefaults.DEFAULT_MAX_FILE_SIZE);
        int maxHistory = (channelConfig != null && channelConfig.hasMaxHistory() ?
                channelConfig.getMaxHistory() : LoggingDefaults.DEFAULT_MAX_HISTORY);
        String totalSizeCap = firstNonEmpty(channelConfig != null ? channelConfig.getTotalSizeCap() : null,
                LoggingDefaults.DEFAULT_TOTAL_SIZE_CAP);
        String pattern = firstNonEmpty(channelConfig != null ? channelConfig.getPattern() : null,
                defaultPattern);

        SiftingAppender appender = createSiftingFileAppender(
                loggerContext, appenderName, childPrefix, fileSuffix,
                defaultGroup, logsDir, archivedLogsDir, charset,
                maxFileSize, maxHistory, totalSizeCap, pattern, null);

        String[] targetLoggers = (channelConfig != null && channelConfig.getLoggers() != null &&
                channelConfig.getLoggers().length > 0 ? channelConfig.getLoggers() : defaultLoggers);
        Level level = defaultLevel;
        if (channelConfig != null && StringUtils.hasText(channelConfig.getLevel())) {
            Level parsed = parseLevel(channelConfig.getLevel());
            if (parsed != null) {
                level = parsed;
            }
        }
        boolean additive = (channelConfig != null && channelConfig.isAdditivity());

        for (String loggerName : targetLoggers) {
            if (StringUtils.hasText(loggerName)) {
                Logger targetLogger = loggerContext.getLogger(loggerName);
                Appender<ILoggingEvent> existing = targetLogger.getAppender(appenderName);
                if (existing != null) {
                    targetLogger.detachAppender(existing);
                    existing.stop();
                }
                targetLogger.setLevel(level);
                targetLogger.setAdditive(additive);
                targetLogger.addAppender(appender);
            }
        }
    }

    @NonNull
    private static SiftingAppender createSiftingFileAppender(
            @NonNull LoggerContext loggerContext,
            @NonNull String appenderName,
            @NonNull String childPrefix,
            @NonNull String fileSuffix,
            @NonNull String defaultGroup,
            @NonNull String logsDir,
            @NonNull String archivedLogsDir,
            @NonNull Charset charset,
            @NonNull String maxFileSize,
            int maxHistory,
            @NonNull String totalSizeCap,
            @NonNull String pattern,
            @Nullable String customFileNamePattern) {
        LoggingGroupDiscriminator discriminator = new LoggingGroupDiscriminator();
        discriminator.setContext(loggerContext);
        discriminator.setKey(LoggingGroupHelper.LOGGING_GROUP);
        discriminator.setDefaultValue(defaultGroup);
        discriminator.start();

        SiftingAppender siftingAppender = new SiftingAppender();
        siftingAppender.setContext(loggerContext);
        siftingAppender.setName(appenderName);
        siftingAppender.setDiscriminator(discriminator);
        siftingAppender.setAppenderFactory((context, discriminatingValue) -> {
            String safeGroup = (StringUtils.hasText(discriminatingValue) ? discriminatingValue : defaultGroup);
            RollingFileAppender<ILoggingEvent> fileAppender = new RollingFileAppender<>();
            fileAppender.setContext(context);
            fileAppender.setName(childPrefix + "-" + safeGroup);
            fileAppender.setFile(logsDir + File.separator + safeGroup + fileSuffix + ".log");

            SizeAndTimeBasedRollingPolicy<ILoggingEvent> rollingPolicy = new SizeAndTimeBasedRollingPolicy<>();
            rollingPolicy.setContext(context);
            rollingPolicy.setParent(fileAppender);
            String archivePattern = (StringUtils.hasText(customFileNamePattern) ?
                    customFileNamePattern.replace("${" + LoggingGroupHelper.LOGGING_GROUP + "}", safeGroup) :
                    archivedLogsDir + File.separator + safeGroup + fileSuffix + ".%d{yyyy-MM-dd}.%i.log");
            rollingPolicy.setFileNamePattern(archivePattern);
            rollingPolicy.setMaxFileSize(FileSize.valueOf(maxFileSize));
            rollingPolicy.setMaxHistory(maxHistory);
            rollingPolicy.setTotalSizeCap(FileSize.valueOf(totalSizeCap));
            rollingPolicy.start();

            PatternLayoutEncoder encoder = new PatternLayoutEncoder();
            encoder.setContext(context);
            encoder.setCharset(charset);
            encoder.setPattern(pattern);
            encoder.start();

            fileAppender.setRollingPolicy(rollingPolicy);
            fileAppender.setEncoder(encoder);
            fileAppender.start();
            return fileAppender;
        });
        siftingAppender.start();
        return siftingAppender;
    }

    @NonNull
    private static ConsoleAppender<ILoggingEvent> createConsoleAppender(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConsoleConfig consoleConfig,
            @NonNull Charset charset) {
        String pattern = firstNonEmpty(consoleConfig != null ? consoleConfig.getPattern() : null,
                LoggingDefaults.DEFAULT_CONSOLE_PATTERN);
        PatternLayoutEncoder encoder = new PatternLayoutEncoder();
        encoder.setContext(loggerContext);
        encoder.setCharset(charset);
        encoder.setPattern(pattern);
        encoder.start();

        ConsoleAppender<ILoggingEvent> consoleAppender = new ConsoleAppender<>();
        consoleAppender.setContext(loggerContext);
        consoleAppender.setName(CONSOLE_APPENDER_NAME);
        if (consoleConfig != null && StringUtils.hasText(consoleConfig.getTarget())) {
            consoleAppender.setTarget(consoleConfig.getTarget());
        }
        consoleAppender.setEncoder(encoder);
        consoleAppender.start();
        return consoleAppender;
    }

    private static boolean isConsoleEnabled(@Nullable LoggingConsoleConfig consoleConfig) {
        String consoleProp = System.getProperty(LoggingDefaults.LOGGING_CONSOLE_PROPERTY);
        if (StringUtils.hasText(consoleProp)) {
            return Boolean.parseBoolean(consoleProp);
        }
        return (consoleConfig != null && consoleConfig.isEnabled());
    }

    @NonNull
    private static String resolveLogsDir() {
        String logsDir = System.getProperty(LoggingDefaults.LOGS_DIR_PROPERTY);
        if (StringUtils.hasText(logsDir)) {
            return logsDir;
        }
        String basePath = System.getProperty(AspectranConfig.BASE_PATH_PROPERTY);
        if (StringUtils.hasText(basePath)) {
            return new File(basePath, LoggingDefaults.DEFAULT_LOGS_DIR).getPath();
        }
        return new File("app", LoggingDefaults.DEFAULT_LOGS_DIR).getPath();
    }

    @NonNull
    private static String resolveArchivedLogsDir(@NonNull String logsDir) {
        String archivedLogsDir = System.getProperty(LoggingDefaults.ARCHIVED_LOGS_DIR_PROPERTY);
        if (StringUtils.hasText(archivedLogsDir)) {
            return archivedLogsDir;
        }
        return new File(logsDir, LoggingDefaults.DEFAULT_ARCHIVED_LOGS_DIR).getPath();
    }

    @NonNull
    private static Charset resolveCharset(@Nullable LoggingConfig loggingConfig) {
        String charsetName = System.getProperty(LoggingDefaults.LOG_CHARSET_PROPERTY);
        if (!StringUtils.hasText(charsetName) && loggingConfig != null) {
            charsetName = loggingConfig.getCharset();
        }
        if (StringUtils.hasText(charsetName)) {
            return Charset.forName(charsetName.trim());
        }
        return Charset.forName(LoggingDefaults.DEFAULT_LOG_CHARSET);
    }

    @NonNull
    private static String firstNonEmpty(@Nullable String primary, @NonNull String fallback) {
        return (StringUtils.hasText(primary) ? primary : fallback);
    }

}
