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
package com.aspectran.jpa.eclipselink.logging;

import com.aspectran.utils.StringUtils;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * <p>This is a wrapper class for SLF4J. It is used when messages need to be logged
 * through SLF4J.</p>
 *
 * <p>Use the following configuration for using SLF4J with EclipseLink:
 * {@code eclipselink.logging.logger} and the value
 * {@code com.aspectran.jpa.eclipselink.logging.Slf4jSessionLogger}</p>
 *
 * <p>Use the following categories from EclipseLink
 * (eclipselink.logging.timestamp, eclipselink.logging.thread,
 * eclipselink.logging.session, eclipselink.logging.connection,
 * eclipselink.logging.parameters).</p>
 *
 * <p>Logging categories available are:</p>
 * <ul>
 * <li>org.eclipse.persistence.logging.default</li>
 * <li>org.eclipse.persistence.logging.sql</li>
 * <li>org.eclipse.persistence.logging.transaction</li>
 * <li>org.eclipse.persistence.logging.event</li>
 * <li>org.eclipse.persistence.logging.connection</li>
 * <li>org.eclipse.persistence.logging.query</li>
 * <li>org.eclipse.persistence.logging.cache</li>
 * <li>org.eclipse.persistence.logging.propagation</li>
 * <li>org.eclipse.persistence.logging.sequencing</li>
 * <li>org.eclipse.persistence.logging.ejb</li>
 * <li>org.eclipse.persistence.logging.ejb_or_metadata</li>
 * <li>org.eclipse.persistence.logging.weaver</li>
 * <li>org.eclipse.persistence.logging.properties</li>
 * <li>org.eclipse.persistence.logging.server</li>
 * </ul>
 *
 * <p>Mapping of Java Log Level to SLF4J Log Level:</p>
 * <ul>
 * <li>ALL,FINER,FINEST -> TRACE</li>
 * <li>FINE -> DEBUG</li>
 * <li>CONFIG,INFO -> INFO</li>
 * <li>WARNING -> WARN</li>
 * <li>SEVERE -> ERROR</li>
 * </ul>
 *
 * <p>Usage Example:</p>
 * <code>properties.put(PersistenceUnitProperties.LOGGING_LOGGER, Slf4jSessionLogger.class.getName());</code>
 */
public class Slf4jSessionLogger extends AbstractSessionLog {

    public static final String ECLIPSELINK_NAMESPACE = "org.eclipse.persistence.logging";

    public static final String DEFAULT_CATEGORY = "default";

    public static final String DEFAULT_ECLIPSELINK_NAMESPACE = ECLIPSELINK_NAMESPACE + "." + DEFAULT_CATEGORY;

    private final Map<String, Logger> categoryLoggers;

    public Slf4jSessionLogger() {
        super();
        this.categoryLoggers = createCategoryLoggers();
    }

    @Override
    public void log(@NonNull SessionLogEntry entry) {
        if (!shouldLog(entry.getLevel(), entry.getNameSpace())) {
            return;
        }
        StringBuilder message = getSupplementDetailStringBuilder(entry);
        if (message != null) {
            message.append(formatMessage(entry));
            Logger logger = getLogger(entry.getNameSpace());
            LogLevel logLevel = getLogLevel(entry.getLevel());
            Throwable throwable = (entry.hasException() && shouldLogExceptionStackTrace() ? entry.getException() : null);
            switch (logLevel) {
                case TRACE -> logger.trace(message.toString(), throwable);
                case DEBUG -> logger.debug(message.toString(), throwable);
                case INFO -> logger.info(message.toString(), throwable);
                case WARN -> logger.warn(message.toString(), throwable);
                case ERROR -> logger.error(message.toString(), throwable);
                case OFF -> { }
            }
        }
    }

    @Override
    public boolean shouldLog(int level, String category) {
        Logger logger = getLogger(category);
        LogLevel logLevel = getLogLevel(level);
        return switch (logLevel) {
            case TRACE -> logger.isTraceEnabled();
            case DEBUG -> logger.isDebugEnabled();
            case INFO -> logger.isInfoEnabled();
            case WARN -> logger.isWarnEnabled();
            case ERROR -> logger.isErrorEnabled();
            case OFF -> false;
        };
    }

    @Override
    public boolean shouldLog(int level) {
        return shouldLog(level, DEFAULT_CATEGORY);
    }

    /**
     * Initialize category loggers eagerly as an unmodifiable map.
     */
    private static @NonNull Map<String, Logger> createCategoryLoggers() {
        Map<String, Logger> loggers = new HashMap<>(SessionLog.loggerCatagories.length + 1);
        for (String category : SessionLog.loggerCatagories) {
            loggers.put(category, LoggerFactory.getLogger(ECLIPSELINK_NAMESPACE + "." + category));
        }
        // Default logger when no category is specified
        loggers.put(DEFAULT_CATEGORY, LoggerFactory.getLogger(DEFAULT_ECLIPSELINK_NAMESPACE));
        return Map.copyOf(loggers);
    }

    /**
     * INTERNAL: Return the Logger for the given category.
     */
    private Logger getLogger(String category) {
        if (StringUtils.isEmpty(category)) {
            return categoryLoggers.get(DEFAULT_CATEGORY);
        }
        Logger logger = categoryLoggers.get(category);
        return (logger != null ? logger : categoryLoggers.get(DEFAULT_CATEGORY));
    }

    /**
     * Return the corresponding SLF4J log level for a given EclipseLink level.
     */
    private static LogLevel getLogLevel(int level) {
        return switch (level) {
            case SessionLog.ALL, SessionLog.FINEST, SessionLog.FINER -> LogLevel.TRACE;
            case SessionLog.FINE -> LogLevel.DEBUG;
            case SessionLog.CONFIG, SessionLog.INFO -> LogLevel.INFO;
            case SessionLog.WARNING -> LogLevel.WARN;
            case SessionLog.SEVERE -> LogLevel.ERROR;
            default -> LogLevel.OFF;
        };
    }

    protected StringBuilder getSupplementDetailStringBuilder(@NonNull SessionLogEntry entry) {
        if (!shouldLogExceptionStackTrace() && entry.hasException()) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        if (shouldPrintSession() && entry.getSessionId() != null) {
            builder.append("Session(").append(entry.getSessionId()).append(")--");
        }
        if (entry.hasException()) {
            builder.append(entry.getException()).append("--");
        } else {
            if (shouldPrintConnection() && entry.getConnectionId() != null) {
                builder.append("Connection(").append(entry.getConnectionId()).append(")--");
            }
            if (entry.getSourceClassName() != null) {
                builder.append(entry.getSourceClassName()).append("--");
            }
            if (entry.getSourceMethodName() != null) {
                builder.append(entry.getSourceMethodName()).append("--");
            }
        }
        return builder;
    }

    /**
     * SLF4J log levels.
     */
    enum LogLevel {
        TRACE, DEBUG, INFO, WARN, ERROR, OFF
    }

}
