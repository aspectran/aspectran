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

import ch.qos.logback.classic.ClassicConstants;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.filter.ThresholdFilter;
import ch.qos.logback.classic.spi.Configurator;
import ch.qos.logback.classic.spi.ConfiguratorRank;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.DefaultJoranConfigurator;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.spi.ContextAwareBase;
import ch.qos.logback.core.util.Loader;
import com.aspectran.logging.LoggingDefaults;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;

/**
 * Logback {@link Configurator} SPI implementation that defers final logging setup until
 * Aspectran resolves {@code aspectran-config.apon}, system properties, and active profiles.
 * <p>If a standard Logback XML configuration ({@code -Dlogback.configurationFile},
 * {@code logback-test.xml}, or {@code logback.xml}) is present, this configurator yields to
 * Logback's {@link DefaultJoranConfigurator}. Otherwise, it attaches a
 * {@link BootLogBufferAppender} to capture startup events without prematurely creating log
 * files in fallback locations.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
@ConfiguratorRank(ConfiguratorRank.CUSTOM_NORMAL_PRIORITY)
public class AspectranLogbackConfigurator extends ContextAwareBase implements Configurator {

    /** Name of the temporary console appender active during bootstrap when console mode is enabled. */
    public static final String BOOT_CONSOLE_APPENDER_NAME = "ASPECTRAN-BOOT-CONSOLE";

    @Override
    public ExecutionStatus configure(@NonNull LoggerContext loggerContext) {
        LoggingGroupConverter.register();

        if (hasStandardLogbackConfig(loggerContext)) {
            addInfo("Standard Logback configuration file detected; delegating to DefaultJoranConfigurator.");
            return ExecutionStatus.INVOKE_NEXT_IF_ANY;
        }

        addInfo("No standard Logback XML file found; initializing Aspectran boot log buffer.");

        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.setLevel(Level.TRACE);

        BootLogBufferAppender bufferAppender = new BootLogBufferAppender();
        bufferAppender.setContext(loggerContext);
        bufferAppender.start();
        rootLogger.addAppender(bufferAppender);

        if (Boolean.parseBoolean(System.getProperty(LoggingDefaults.LOGGING_CONSOLE_PROPERTY))) {
            ConsoleAppender<ILoggingEvent> bootConsole = createBootConsoleAppender(loggerContext);
            rootLogger.addAppender(bootConsole);
        }

        return ExecutionStatus.DO_NOT_INVOKE_NEXT_IF_ANY;
    }

    private boolean hasStandardLogbackConfig(@NonNull LoggerContext loggerContext) {
        if (StringUtils.hasText(System.getProperty(ClassicConstants.CONFIG_FILE_PROPERTY)) ||
                StringUtils.hasText(System.getProperty(ClassicConstants.MODEL_CONFIG_FILE_PROPERTY))) {
            return true;
        }
        ClassLoader cl = Loader.getClassLoaderOfObject(loggerContext);
        if (cl == null) {
            cl = Loader.getClassLoaderOfObject(this);
        }
        return (Loader.getResource(ClassicConstants.TEST_AUTOCONFIG_FILE, cl) != null ||
                Loader.getResource(ClassicConstants.AUTOCONFIG_FILE, cl) != null);
    }

    @NonNull
    private ConsoleAppender<ILoggingEvent> createBootConsoleAppender(@NonNull LoggerContext loggerContext) {
        PatternLayoutEncoder encoder = new PatternLayoutEncoder();
        encoder.setContext(loggerContext);
        encoder.setPattern(LoggingDefaults.DEFAULT_CONSOLE_PATTERN);
        encoder.start();

        ThresholdFilter thresholdFilter = new ThresholdFilter();
        thresholdFilter.setContext(loggerContext);
        thresholdFilter.setLevel(Level.DEBUG.levelStr);
        thresholdFilter.start();

        ConsoleAppender<ILoggingEvent> consoleAppender = new ConsoleAppender<>();
        consoleAppender.setContext(loggerContext);
        consoleAppender.setName(BOOT_CONSOLE_APPENDER_NAME);
        consoleAppender.setEncoder(encoder);
        consoleAppender.addFilter(thresholdFilter);
        consoleAppender.start();
        return consoleAppender;
    }

}
