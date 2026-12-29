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
package com.aspectran.logging;

import com.aspectran.core.context.config.AspectranConfig;

/**
 * Provides default values and property keys for logging-related configuration.
 *
 * <p>Created: 2026-05-02</p>
 */
public final class LoggingDefaults {

    public static final String LOGS_DIR_PROPERTY = AspectranConfig.LOGS_DIR_PROPERTY;

    public static final String ARCHIVED_LOGS_DIR_PROPERTY = AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY;

    public static final String LOG_CHARSET_PROPERTY = AspectranConfig.LOG_CHARSET_PROPERTY;

    public static final String LOGGING_CONSOLE_PROPERTY = AspectranConfig.LOGGING_CONSOLE_PROPERTY;

    public static final String DEFAULT_LOGS_DIR = "logs";

    public static final String DEFAULT_ARCHIVED_LOGS_DIR = "archived";

    public static final String DEFAULT_LOG_CHARSET = "UTF-8";

    public static final String DEFAULT_LOGGING_GROUP = "root";

    public static final String DEFAULT_MAX_FILE_SIZE = "10MB";

    public static final int DEFAULT_MAX_HISTORY = 30;

    public static final String DEFAULT_TOTAL_SIZE_CAP = "1GB";

    public static final String DEFAULT_LOG_PATTERN =
            "%-5level %d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %msg - %logger{30}.%M\\(%line\\)%n";

    public static final String DEFAULT_CONSOLE_PATTERN =
            "%highlight(%-5level) %d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %msg - %logger{30}.%M\\(%line\\)%n";

    public static final String DEFAULT_SCHEDULER_LOGGER = "com.aspectran.core.scheduler.activity";

    public static final String DEFAULT_SCHEDULER_PATTERN =
            "%-5level %d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %msg%n";

    public static final String[] DEFAULT_ACCESSLOG_LOGGERS = {
            "com.aspectran.netty.accesslog",
            "io.undertow.accesslog",
            "org.eclipse.jetty.server.RequestLog"
    };

    public static final String DEFAULT_ACCESSLOG_PATTERN = "%msg%n";

    private LoggingDefaults() {
    }

}
