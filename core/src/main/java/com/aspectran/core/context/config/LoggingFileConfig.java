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
package com.aspectran.core.context.config;

import com.aspectran.utils.apon.DefaultParameters;
import com.aspectran.utils.apon.ParameterKey;
import com.aspectran.utils.apon.ValueType;

/**
 * Configuration for rolling file logging output.
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingFileConfig extends DefaultParameters {

    /** Whether file logging is enabled. Defaults to {@code true}. */
    private static final ParameterKey enabled;

    /** The maximum size of a single active log file before rollover (e.g., {@code 10MB}). */
    private static final ParameterKey maxFileSize;

    /** The maximum number of archive log periods to keep (e.g., {@code 30}). */
    private static final ParameterKey maxHistory;

    /** The total size cap across all archived log files (e.g., {@code 1GB}). */
    private static final ParameterKey totalSizeCap;

    /** The layout pattern for file log messages. */
    private static final ParameterKey pattern;

    /** Custom file name pattern for archived rollover files. */
    private static final ParameterKey fileNamePattern;

    private static final ParameterKey[] parameterKeys;

    static {
        enabled = new ParameterKey("enabled", ValueType.BOOLEAN);
        maxFileSize = new ParameterKey("maxFileSize", ValueType.STRING);
        maxHistory = new ParameterKey("maxHistory", ValueType.INT);
        totalSizeCap = new ParameterKey("totalSizeCap", ValueType.STRING);
        pattern = new ParameterKey("pattern", ValueType.STRING);
        fileNamePattern = new ParameterKey("fileNamePattern", ValueType.STRING);

        parameterKeys = new ParameterKey[] {
                enabled,
                maxFileSize,
                maxHistory,
                totalSizeCap,
                pattern,
                fileNamePattern
        };
    }

    /**
     * Instantiates a new LoggingFileConfig.
     */
    public LoggingFileConfig() {
        super(parameterKeys);
    }

    /**
     * Returns whether file logging is enabled.
     * @return true if enabled (default), false otherwise
     */
    public boolean isEnabled() {
        return getBoolean(enabled, true);
    }

    /**
     * Returns whether the {@code enabled} flag is explicitly set.
     * @return true if set, false otherwise
     */
    public boolean hasEnabled() {
        return hasValue(enabled);
    }

    /**
     * Sets whether file logging is enabled.
     * @param enabled true to enable file logging
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setEnabled(boolean enabled) {
        putValue(LoggingFileConfig.enabled, enabled);
        return this;
    }

    /**
     * Returns the maximum file size before rollover.
     * @return the maximum file size string, or {@code null} if not set
     */
    public String getMaxFileSize() {
        return getString(maxFileSize);
    }

    /**
     * Sets the maximum file size before rollover.
     * @param maxFileSize the maximum file size (e.g., {@code 10MB})
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setMaxFileSize(String maxFileSize) {
        putValue(LoggingFileConfig.maxFileSize, maxFileSize);
        return this;
    }

    /**
     * Returns the maximum archive history count.
     * @return the max history count, or {@code -1} if not set
     */
    public int getMaxHistory() {
        return getInt(maxHistory, -1);
    }

    /**
     * Returns whether max history is set.
     * @return true if set, false otherwise
     */
    public boolean hasMaxHistory() {
        return hasValue(maxHistory);
    }

    /**
     * Sets the maximum archive history count.
     * @param maxHistory the max history count
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setMaxHistory(int maxHistory) {
        putValue(LoggingFileConfig.maxHistory, maxHistory);
        return this;
    }

    /**
     * Returns the total size cap for archived logs.
     * @return the total size cap string, or {@code null} if not set
     */
    public String getTotalSizeCap() {
        return getString(totalSizeCap);
    }

    /**
     * Sets the total size cap for archived logs.
     * @param totalSizeCap the total size cap (e.g., {@code 1GB})
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setTotalSizeCap(String totalSizeCap) {
        putValue(LoggingFileConfig.totalSizeCap, totalSizeCap);
        return this;
    }

    /**
     * Returns the log layout pattern.
     * @return the layout pattern, or {@code null} if not set
     */
    public String getPattern() {
        return getString(pattern);
    }

    /**
     * Sets the log layout pattern.
     * @param pattern the layout pattern
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setPattern(String pattern) {
        putValue(LoggingFileConfig.pattern, pattern);
        return this;
    }

    /**
     * Returns the custom rollover archive file name pattern.
     * @return the file name pattern, or {@code null} if not set
     */
    public String getFileNamePattern() {
        return getString(fileNamePattern);
    }

    /**
     * Sets the custom rollover archive file name pattern.
     * @param fileNamePattern the file name pattern
     * @return this {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig setFileNamePattern(String fileNamePattern) {
        putValue(LoggingFileConfig.fileNamePattern, fileNamePattern);
        return this;
    }

}
