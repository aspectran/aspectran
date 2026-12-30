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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.joran.spi.JoranException;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.LoggingConfig;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.core.context.logging.LoggingConfigurator;
import com.aspectran.utils.PathUtils;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;

/**
 * {@link LoggingConfigurator} SPI implementation for Logback.
 * <p>Applies Aspectran's resolved {@link LoggingConfig} in a single deterministic pass:
 * <ul>
 *   <li>If a {@link BootLogBufferAppender} was installed during early startup and no external
 *       XML configuration is specified, builds the programmatic Logback configuration via
 *       {@link LogbackAppenderFactory} and replays all buffered startup events.</li>
 *   <li>If {@code logging.config} points to an external XML file, configures Logback once
 *       with Joran after system properties are finalized, applies {@code logging.level}
 *       overrides, and replays any buffered startup events.</li>
 *   <li>If an external XML configuration was already loaded via {@code -Dlogback.configurationFile}
 *       or {@code logback.xml}, preserves existing appenders and applies {@code logging.level}
 *       overrides without resetting the context.</li>
 * </ul></p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class LogbackLoggingConfigurator implements LoggingConfigurator {

    /** LoggerContext object key storing the active Aspectran engine mode. */
    public static final String ENGINE_MODE_KEY =
            LogbackLoggingConfigurator.class.getName() + ".ENGINE_MODE";

    /** LoggerContext object key storing the number of replayed boot events. */
    public static final String REPLAYED_COUNT_KEY =
            LogbackLoggingConfigurator.class.getName() + ".REPLAYED_COUNT";

    private static final String PROGRAMMATIC_CONFIGURED_KEY =
            LogbackLoggingConfigurator.class.getName() + ".PROGRAMMATIC_CONFIGURED";

    @Override
    public boolean supports(@Nullable ClassLoader classLoader) {
        return (LoggerFactory.getILoggerFactory() instanceof LoggerContext);
    }

    @Override
    public void configure(
            @NonNull AspectranConfig aspectranConfig,
            boolean rootService,
            @Nullable EnvironmentProfiles profiles,
            @Nullable ClassLoader classLoader) {
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        if (!(factory instanceof LoggerContext loggerContext)) {
            return;
        }
        if (rootService) {
            configure(loggerContext, aspectranConfig, profiles, classLoader);
        } else {
            mergeChildConfiguration(loggerContext, aspectranConfig, profiles);
        }
    }

    /**
     * Merges non-conflicting package levels and group-level overrides from a non-root
     * (child or derived) service without resetting or altering root appenders.
     * @param loggerContext the shared {@link LoggerContext}
     * @param aspectranConfig the child service's configuration
     */
    public void mergeChildConfiguration(
            @NonNull LoggerContext loggerContext,
            @NonNull AspectranConfig aspectranConfig) {
        mergeChildConfiguration(loggerContext, aspectranConfig, null);
    }

    /**
     * Merges non-conflicting package levels and group-level overrides from a non-root
     * (child or derived) service without resetting or altering root appenders.
     * @param loggerContext the shared {@link LoggerContext}
     * @param aspectranConfig the child service's configuration
     * @param profiles the active {@link EnvironmentProfiles}, or {@code null}
     */
    public void mergeChildConfiguration(
            @NonNull LoggerContext loggerContext,
            @NonNull AspectranConfig aspectranConfig,
            @Nullable EnvironmentProfiles profiles) {
        LoggingConfig loggingConfig = resolveLoggingConfig(aspectranConfig, profiles);
        if (loggingConfig == null) {
            return;
        }
        synchronized (loggerContext.getConfigurationLock()) {
            LogbackAppenderFactory.applyLoggerLevels(loggerContext, loggingConfig, false);
            LogbackAppenderFactory.applyGroupLevels(loggerContext, loggingConfig, false);
            LogbackAppenderFactory.captureInitialLevels(loggerContext, false);
        }
    }

    /**
     * Applies Aspectran's resolved logging configuration to the specified {@link LoggerContext}.
     * @param loggerContext the target {@link LoggerContext}
     * @param aspectranConfig the resolved {@link AspectranConfig}
     * @param profiles the active {@link EnvironmentProfiles}, or {@code null}
     * @param classLoader the associated class loader, or {@code null}
     */
    public void configure(
            @NonNull LoggerContext loggerContext,
            @NonNull AspectranConfig aspectranConfig,
            @Nullable EnvironmentProfiles profiles,
            @Nullable ClassLoader classLoader) {
        LoggingGroupConverter.register();

        synchronized (loggerContext.getConfigurationLock()) {
            Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
            Appender<ILoggingEvent> bootAppender = rootLogger.getAppender(BootLogBufferAppender.APPENDER_NAME);
            BootLogBufferAppender.DrainResult drained = null;
            if (bootAppender instanceof BootLogBufferAppender bufferAppender) {
                drained = bufferAppender.drain();
                rootLogger.detachAppender(bufferAppender);
                bufferAppender.stop();
            }

            Appender<ILoggingEvent> bootConsole = rootLogger.getAppender(
                    AspectranLogbackConfigurator.BOOT_CONSOLE_APPENDER_NAME);
            boolean hadBootConsole = (bootConsole != null);
            if (bootConsole != null) {
                rootLogger.detachAppender(bootConsole);
                bootConsole.stop();
            }

            LoggingConfig loggingConfig = resolveLoggingConfig(aspectranConfig, profiles);
            String externalConfigLocation = (loggingConfig != null ? loggingConfig.getConfig() : null);

            if (StringUtils.hasText(externalConfigLocation)) {
                loggerContext.putObject(PROGRAMMATIC_CONFIGURED_KEY, Boolean.FALSE);
                loggerContext.putObject(ENGINE_MODE_KEY, "EXTERNAL_XML");
                configureExternalXml(loggerContext, aspectranConfig, loggingConfig, profiles,
                        externalConfigLocation, classLoader);
                LogbackAppenderFactory.applyLoggerLevels(loggerContext, loggingConfig);
                LogbackAppenderFactory.applyGroupLevels(loggerContext, loggingConfig, true);
                LogbackAppenderFactory.captureInitialLevels(loggerContext, true);
            } else if (drained != null || Boolean.TRUE.equals(loggerContext.getObject(PROGRAMMATIC_CONFIGURED_KEY))) {
                rootLogger.detachAndStopAllAppenders();
                LogbackAppenderFactory.configure(loggerContext, loggingConfig);
                loggerContext.putObject(PROGRAMMATIC_CONFIGURED_KEY, Boolean.TRUE);
                loggerContext.putObject(ENGINE_MODE_KEY, "PROGRAMMATIC");
            } else {
                loggerContext.putObject(ENGINE_MODE_KEY, "EXTERNAL_XML");
                LogbackAppenderFactory.applyLoggerLevels(loggerContext, loggingConfig);
                LogbackAppenderFactory.applyGroupLevels(loggerContext, loggingConfig, true);
                LogbackAppenderFactory.captureInitialLevels(loggerContext, true);
            }

            if (drained != null) {
                Appender<ILoggingEvent> suppressedConsole = null;
                if (hadBootConsole) {
                    suppressedConsole = rootLogger.getAppender(LogbackAppenderFactory.CONSOLE_APPENDER_NAME);
                    if (suppressedConsole != null) {
                        rootLogger.detachAppender(suppressedConsole);
                    }
                }
                int replayed = BootLogBufferAppender.replay(loggerContext, drained);
                if (suppressedConsole != null) {
                    rootLogger.addAppender(suppressedConsole);
                }
                loggerContext.putObject(REPLAYED_COUNT_KEY, replayed);
            }
        }
    }

    @Nullable
    private LoggingConfig resolveLoggingConfig(
            @NonNull AspectranConfig aspectranConfig,
            @Nullable EnvironmentProfiles profiles) {
        LoggingConfig loggingConfig = aspectranConfig.getLoggingConfig();
        return (loggingConfig != null ? loggingConfig.resolve(profiles) : null);
    }

    private void configureExternalXml(
            @NonNull LoggerContext loggerContext,
            @NonNull AspectranConfig aspectranConfig,
            @Nullable LoggingConfig loggingConfig,
            @Nullable EnvironmentProfiles profiles,
            @NonNull String location,
            @Nullable ClassLoader classLoader) {
        URL configUrl = resolveConfigUrl(aspectranConfig, location, classLoader);
        if (configUrl == null) {
            loggerContext.getLogger(LogbackLoggingConfigurator.class)
                    .warn("Could not find logging configuration resource: {}", location);
            LogbackAppenderFactory.configure(loggerContext, loggingConfig);
            return;
        }

        loggerContext.reset();
        LoggingGroupConverter.register();
        applyXmlProperties(loggerContext, loggingConfig, profiles);

        AspectranJoranConfigurator joran = new AspectranJoranConfigurator(profiles);
        joran.setContext(loggerContext);
        try {
            joran.doConfigure(configUrl);
        } catch (JoranException e) {
            loggerContext.getLogger(LogbackLoggingConfigurator.class)
                    .error("Failed to configure Logback from {}", configUrl, e);
        }
    }

    private void applyXmlProperties(
            @NonNull LoggerContext loggerContext,
            @Nullable LoggingConfig loggingConfig,
            @Nullable EnvironmentProfiles profiles) {
        if (profiles != null) {
            putIfText(loggerContext, "ASPECTRAN_PROFILES_BASE",
                    StringUtils.joinWithCommas(profiles.getBaseProfiles()));
            putIfText(loggerContext, "ASPECTRAN_PROFILES_DEFAULT",
                    StringUtils.joinWithCommas(profiles.getDefaultProfiles()));
            putIfText(loggerContext, "ASPECTRAN_PROFILES_ACTIVE",
                    StringUtils.joinWithCommas(profiles.getActiveProfiles()));
        }
        if (loggingConfig == null) {
            return;
        }
        putIfText(loggerContext, "LOGGING_DEFAULT_GROUP", loggingConfig.getDefaultGroup());
        var fileConfig = loggingConfig.getFileConfig();
        if (fileConfig != null) {
            putIfText(loggerContext, "LOGGING_FILE_MAX_SIZE", fileConfig.getMaxFileSize());
            if (fileConfig.hasMaxHistory()) {
                loggerContext.putProperty("LOGGING_FILE_MAX_HISTORY", Integer.toString(fileConfig.getMaxHistory()));
            }
            putIfText(loggerContext, "LOGGING_FILE_TOTAL_SIZE_CAP", fileConfig.getTotalSizeCap());
            putIfText(loggerContext, "LOGGING_PATTERN", fileConfig.getPattern());
        }
        var consoleConfig = loggingConfig.getConsoleConfig();
        if (consoleConfig != null) {
            putIfText(loggerContext, "LOGGING_CONSOLE_PATTERN", consoleConfig.getPattern());
        }
        var schedulerConfig = loggingConfig.getSchedulerConfig();
        if (schedulerConfig != null) {
            putIfText(loggerContext, "LOGGING_SCHEDULER_LEVEL", schedulerConfig.getLevel());
            putIfText(loggerContext, "LOGGING_SCHEDULER_MAX_SIZE", schedulerConfig.getMaxFileSize());
            if (schedulerConfig.hasMaxHistory()) {
                loggerContext.putProperty("LOGGING_SCHEDULER_MAX_HISTORY", Integer.toString(schedulerConfig.getMaxHistory()));
            }
            putIfText(loggerContext, "LOGGING_SCHEDULER_TOTAL_SIZE_CAP", schedulerConfig.getTotalSizeCap());
            putIfText(loggerContext, "LOGGING_SCHEDULER_PATTERN", schedulerConfig.getPattern());
        }
        var accesslogConfig = loggingConfig.getAccesslogConfig();
        if (accesslogConfig != null) {
            putIfText(loggerContext, "LOGGING_ACCESSLOG_LEVEL", accesslogConfig.getLevel());
            putIfText(loggerContext, "LOGGING_ACCESSLOG_MAX_SIZE", accesslogConfig.getMaxFileSize());
            if (accesslogConfig.hasMaxHistory()) {
                loggerContext.putProperty("LOGGING_ACCESSLOG_MAX_HISTORY", Integer.toString(accesslogConfig.getMaxHistory()));
            }
            putIfText(loggerContext, "LOGGING_ACCESSLOG_TOTAL_SIZE_CAP", accesslogConfig.getTotalSizeCap());
            putIfText(loggerContext, "LOGGING_ACCESSLOG_PATTERN", accesslogConfig.getPattern());
        }
    }

    private static void putIfText(
            @NonNull LoggerContext loggerContext,
            @NonNull String key,
            @Nullable String value) {
        if (StringUtils.hasText(value)) {
            loggerContext.putProperty(key, value);
        }
    }

    @Nullable
    private URL resolveConfigUrl(
            @NonNull AspectranConfig aspectranConfig,
            @NonNull String location,
            @Nullable ClassLoader classLoader) {
        ClassLoader cl = (classLoader != null ? classLoader : LogbackLoggingConfigurator.class.getClassLoader());
        try {
            if (location.startsWith(ResourceUtils.CLASSPATH_URL_PREFIX)) {
                String path = location.substring(ResourceUtils.CLASSPATH_URL_PREFIX.length());
                return cl.getResource(path);
            }
            if (location.startsWith(ResourceUtils.FILE_URL_PREFIX)) {
                return URI.create(location).toURL();
            }
            String basePath = System.getProperty(AspectranConfig.BASE_PATH_PROPERTY);
            if (!StringUtils.hasText(basePath) && aspectranConfig.getContextConfig() != null) {
                basePath = aspectranConfig.getContextConfig().getBasePath();
            }
            if (StringUtils.hasText(basePath)) {
                String subPath = location;
                if (subPath.startsWith(PathUtils.REGULAR_FILE_SEPARATOR) ||
                        subPath.startsWith(PathUtils.WINDOWS_FILE_SEPARATOR)) {
                    subPath = subPath.substring(1);
                }
                File candidate = Path.of(basePath).resolve(subPath).normalize().toFile();
                if (candidate.isFile()) {
                    return candidate.toURI().toURL();
                }
            }
            File direct = new File(location);
            if (direct.isFile()) {
                return direct.toURI().toURL();
            }
            String cpLocation = (location.startsWith("/") ? location.substring(1) : location);
            return cl.getResource(cpLocation);
        } catch (Exception e) {
            return null;
        }
    }

}
