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
 * Configuration for a dedicated sifting log channel such as scheduler or access logging.
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingChannelConfig extends DefaultParameters {

    /** Whether this log channel is enabled. Defaults to {@code true}. */
    private static final ParameterKey enabled;

    /** The log level assigned to this channel's loggers. */
    private static final ParameterKey level;

    /** The logger names bound to this channel. */
    private static final ParameterKey loggers;

    /** The maximum file size before rollover. */
    private static final ParameterKey maxFileSize;

    /** The maximum archive history count. */
    private static final ParameterKey maxHistory;

    /** The total size cap across archived files. */
    private static final ParameterKey totalSizeCap;

    /** The layout pattern for this channel. */
    private static final ParameterKey pattern;

    /** Whether log events propagate to ancestor loggers. Defaults to {@code false}. */
    private static final ParameterKey additivity;

    private static final ParameterKey[] parameterKeys;

    static {
        enabled = new ParameterKey("enabled", ValueType.BOOLEAN);
        level = new ParameterKey("level", ValueType.STRING);
        loggers = new ParameterKey("loggers", new String[] {"logger"}, ValueType.STRING, true);
        maxFileSize = new ParameterKey("maxFileSize", ValueType.STRING);
        maxHistory = new ParameterKey("maxHistory", ValueType.INT);
        totalSizeCap = new ParameterKey("totalSizeCap", ValueType.STRING);
        pattern = new ParameterKey("pattern", ValueType.STRING);
        additivity = new ParameterKey("additivity", ValueType.BOOLEAN);

        parameterKeys = new ParameterKey[] {
                enabled,
                level,
                loggers,
                maxFileSize,
                maxHistory,
                totalSizeCap,
                pattern,
                additivity
        };
    }

    /**
     * Instantiates a new LoggingChannelConfig.
     */
    public LoggingChannelConfig() {
        super(parameterKeys);
    }

    /**
     * Returns whether this channel is enabled.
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
     * Sets whether this channel is enabled.
     * @param enabled true to enable this channel
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setEnabled(boolean enabled) {
        putValue(LoggingChannelConfig.enabled, enabled);
        return this;
    }

    /**
     * Returns the log level for this channel's loggers.
     * @return the level string, or {@code null} if not set
     */
    public String getLevel() {
        return getString(level);
    }

    /**
     * Sets the log level for this channel's loggers.
     * @param level the log level string
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setLevel(String level) {
        putValue(LoggingChannelConfig.level, level);
        return this;
    }

    /**
     * Returns the logger names bound to this channel.
     * @return the array of logger names, or {@code null} if not set
     */
    public String[] getLoggers() {
        return getStringArray(loggers);
    }

    /**
     * Sets the logger names bound to this channel.
     * @param loggers the logger names
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setLoggers(String... loggers) {
        putValue(LoggingChannelConfig.loggers, loggers);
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
     * @param maxFileSize the maximum file size
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setMaxFileSize(String maxFileSize) {
        putValue(LoggingChannelConfig.maxFileSize, maxFileSize);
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
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setMaxHistory(int maxHistory) {
        putValue(LoggingChannelConfig.maxHistory, maxHistory);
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
     * @param totalSizeCap the total size cap
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setTotalSizeCap(String totalSizeCap) {
        putValue(LoggingChannelConfig.totalSizeCap, totalSizeCap);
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
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setPattern(String pattern) {
        putValue(LoggingChannelConfig.pattern, pattern);
        return this;
    }

    /**
     * Returns whether events propagate to parent loggers.
     * @return true if additive, false otherwise (default)
     */
    public boolean isAdditivity() {
        return getBoolean(additivity, false);
    }

    /**
     * Returns whether the {@code additivity} flag is explicitly set.
     * @return true if set, false otherwise
     */
    public boolean hasAdditivity() {
        return hasValue(additivity);
    }

    /**
     * Sets whether events propagate to parent loggers.
     * @param additivity true for additive logging
     * @return this {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig setAdditivity(boolean additivity) {
        putValue(LoggingChannelConfig.additivity, additivity);
        return this;
    }

}
