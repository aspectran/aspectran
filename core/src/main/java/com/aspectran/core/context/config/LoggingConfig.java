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

import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.apon.AponParseException;
import com.aspectran.utils.apon.DefaultParameters;
import com.aspectran.utils.apon.ParameterKey;
import com.aspectran.utils.apon.Parameters;
import com.aspectran.utils.apon.ValueType;
import com.aspectran.utils.apon.VariableParameters;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration for Aspectran's logging subsystem.
 * <p>Supports concise declarative settings in {@code aspectran-config.apon}
 * (such as {@code console}, {@code logsDir}, {@code level}, and {@code groups})
 * as well as an optional {@code config} path pointing to an external Logback XML file.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingConfig extends DefaultParameters {

    /** Optional path to an external Logback XML configuration file. */
    private static final ParameterKey config;

    /** Directory path for active log files. */
    private static final ParameterKey logsDir;

    /** Directory path for rolled/archived log files. */
    private static final ParameterKey archivedLogsDir;

    /** Character encoding used by log file encoders. */
    private static final ParameterKey charset;

    /** Default logging group name when none is explicitly active. */
    private static final ParameterKey defaultGroup;

    /** Console logging setting (boolean shorthand or nested {@link LoggingConsoleConfig}). */
    private static final ParameterKey console;

    /** Default rolling file logging configuration. */
    private static final ParameterKey file;

    /** Dedicated scheduler logging channel configuration. */
    private static final ParameterKey scheduler;

    /** Dedicated server access logging channel configuration. */
    private static final ParameterKey accesslog;

    /** Logger-to-level mappings (including {@code root}). */
    private static final ParameterKey level;

    /** Per-logging-group logger level overrides. */
    private static final ParameterKey groups;

    /** Per-profile logging configuration overrides. */
    private static final ParameterKey profiles;

    private static final ParameterKey[] parameterKeys;

    static {
        config = new ParameterKey("config", ValueType.STRING);
        logsDir = new ParameterKey("logsDir", ValueType.STRING);
        archivedLogsDir = new ParameterKey("archivedLogsDir", ValueType.STRING);
        charset = new ParameterKey("charset", ValueType.STRING);
        defaultGroup = new ParameterKey("defaultGroup", ValueType.STRING);
        console = new ParameterKey("console", ValueType.VARIABLE);
        file = new ParameterKey("file", LoggingFileConfig.class);
        scheduler = new ParameterKey("scheduler", LoggingChannelConfig.class);
        accesslog = new ParameterKey("accesslog", LoggingChannelConfig.class);
        level = new ParameterKey("level", VariableParameters.class);
        groups = new ParameterKey("groups", VariableParameters.class);
        profiles = new ParameterKey("profiles", VariableParameters.class);

        parameterKeys = new ParameterKey[] {
                config,
                logsDir,
                archivedLogsDir,
                charset,
                defaultGroup,
                console,
                file,
                scheduler,
                accesslog,
                level,
                groups,
                profiles
        };
    }

    /**
     * Instantiates a new LoggingConfig.
     */
    public LoggingConfig() {
        super(parameterKeys);
    }

    /**
     * Returns the optional external Logback configuration file path.
     * @return the configuration file path, or {@code null} if not set
     */
    public String getConfig() {
        return getString(config);
    }

    /**
     * Sets the optional external Logback configuration file path.
     * @param config the configuration file path
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setConfig(String config) {
        putValue(LoggingConfig.config, config);
        return this;
    }

    /**
     * Returns the active logs directory path.
     * @return the logs directory path, or {@code null} if not set
     */
    public String getLogsDir() {
        return getString(logsDir);
    }

    /**
     * Sets the active logs directory path.
     * @param logsDir the logs directory path
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setLogsDir(String logsDir) {
        putValue(LoggingConfig.logsDir, logsDir);
        return this;
    }

    /**
     * Returns the archived logs directory path.
     * @return the archived logs directory path, or {@code null} if not set
     */
    public String getArchivedLogsDir() {
        return getString(archivedLogsDir);
    }

    /**
     * Sets the archived logs directory path.
     * @param archivedLogsDir the archived logs directory path
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setArchivedLogsDir(String archivedLogsDir) {
        putValue(LoggingConfig.archivedLogsDir, archivedLogsDir);
        return this;
    }

    /**
     * Returns the log file character encoding.
     * @return the charset name, or {@code null} if not set
     */
    public String getCharset() {
        return getString(charset);
    }

    /**
     * Sets the log file character encoding.
     * @param charset the charset name
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setCharset(String charset) {
        putValue(LoggingConfig.charset, charset);
        return this;
    }

    /**
     * Returns the default logging group name.
     * @return the default group name, or {@code null} if not set
     */
    public String getDefaultGroup() {
        return getString(defaultGroup);
    }

    /**
     * Sets the default logging group name.
     * @param defaultGroup the default group name
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setDefaultGroup(String defaultGroup) {
        putValue(LoggingConfig.defaultGroup, defaultGroup);
        return this;
    }

    /**
     * Returns whether console logging configuration is present.
     * @return true if console setting is specified, false otherwise
     */
    public boolean hasConsoleConfig() {
        return hasValue(console);
    }

    /**
     * Returns whether console logging is enabled.
     * @return true if enabled, false otherwise
     */
    public boolean isConsoleEnabled() {
        Object value = getValue(console);
        if (value instanceof Boolean enabled) {
            return enabled;
        }
        if (value instanceof Parameters params) {
            return params.getBoolean("enabled", true);
        }
        return false;
    }

    /**
     * Sets console logging using the boolean shorthand.
     * @param enabled true to enable console logging
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setConsoleEnabled(boolean enabled) {
        if (hasValue(console)) {
            removeValue(console);
        }
        putValue(console, enabled);
        return this;
    }

    /**
     * Returns the console logging configuration, adapting boolean shorthand or nested parameters if needed.
     * @return the {@code LoggingConsoleConfig}, or {@code null} if not configured
     */
    @Nullable
    public LoggingConsoleConfig getConsoleConfig() {
        Object value = getValue(console);
        if (value instanceof LoggingConsoleConfig consoleConfig) {
            return consoleConfig;
        }
        if (value instanceof Parameters params) {
            LoggingConsoleConfig consoleConfig = new LoggingConsoleConfig();
            if (params.hasValue("enabled")) {
                consoleConfig.setEnabled(params.getBoolean("enabled", false));
            } else {
                consoleConfig.setEnabled(true);
            }
            if (params.hasValue("pattern")) {
                consoleConfig.setPattern(params.getString("pattern"));
            }
            if (params.hasValue("target")) {
                consoleConfig.setTarget(params.getString("target"));
            }
            return consoleConfig;
        }
        if (value instanceof Boolean enabled) {
            return new LoggingConsoleConfig().setEnabled(enabled);
        }
        return null;
    }

    /**
     * Returns the existing {@code LoggingConsoleConfig} or creates and attaches a new one.
     * @return a non-null {@code LoggingConsoleConfig} instance
     */
    public LoggingConsoleConfig touchConsoleConfig() {
        Object value = getValue(console);
        if (value instanceof LoggingConsoleConfig consoleConfig) {
            return consoleConfig;
        }
        LoggingConsoleConfig consoleConfig = getConsoleConfig();
        if (consoleConfig == null) {
            consoleConfig = new LoggingConsoleConfig();
        }
        if (hasValue(console)) {
            removeValue(console);
        }
        putValue(console, consoleConfig);
        return consoleConfig;
    }

    /**
     * Sets the console logging configuration block.
     * @param consoleConfig the console logging configuration
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setConsoleConfig(LoggingConsoleConfig consoleConfig) {
        if (hasValue(console)) {
            removeValue(console);
        }
        putValue(console, consoleConfig);
        return this;
    }

    /**
     * Returns whether file logging configuration is present.
     * @return true if present, false otherwise
     */
    public boolean hasFileConfig() {
        return hasValue(file);
    }

    /**
     * Returns the rolling file logging configuration.
     * @return the {@code LoggingFileConfig}, or {@code null} if not defined
     */
    public LoggingFileConfig getFileConfig() {
        return getParameters(file);
    }

    /**
     * Returns the existing {@code LoggingFileConfig} or creates a new one if it does not exist.
     * @return a non-null {@code LoggingFileConfig} instance
     */
    public LoggingFileConfig touchFileConfig() {
        return touchParameters(file);
    }

    /**
     * Returns whether scheduler logging channel configuration is present.
     * @return true if present, false otherwise
     */
    public boolean hasSchedulerConfig() {
        return hasValue(scheduler);
    }

    /**
     * Returns the scheduler logging channel configuration.
     * @return the {@code LoggingChannelConfig}, or {@code null} if not defined
     */
    public LoggingChannelConfig getSchedulerConfig() {
        return getParameters(scheduler);
    }

    /**
     * Returns the existing scheduler {@code LoggingChannelConfig} or creates a new one.
     * @return a non-null {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig touchSchedulerConfig() {
        return touchParameters(scheduler);
    }

    /**
     * Returns whether access logging channel configuration is present.
     * @return true if present, false otherwise
     */
    public boolean hasAccesslogConfig() {
        return hasValue(accesslog);
    }

    /**
     * Returns the access logging channel configuration.
     * @return the {@code LoggingChannelConfig}, or {@code null} if not defined
     */
    public LoggingChannelConfig getAccesslogConfig() {
        return getParameters(accesslog);
    }

    /**
     * Returns the existing accesslog {@code LoggingChannelConfig} or creates a new one.
     * @return a non-null {@code LoggingChannelConfig} instance
     */
    public LoggingChannelConfig touchAccesslogConfig() {
        return touchParameters(accesslog);
    }

    /**
     * Returns all logger names configured in the {@code level} block.
     * @return an array of logger names, or {@code null} if none are configured
     */
    public String @Nullable [] getLoggerNames() {
        Parameters levels = getParameters(level);
        return (levels != null ? levels.getParameterNames() : null);
    }

    /**
     * Returns the configured log level for the specified logger name.
     * @param loggerName the logger name (or {@code "root"})
     * @return the log level string, or {@code null} if not configured
     */
    @Nullable
    public String getLoggerLevel(String loggerName) {
        Parameters levels = getParameters(level);
        return (levels != null ? levels.getString(loggerName) : null);
    }

    /**
     * Sets a log level for the specified logger name.
     * @param loggerName the logger name (or {@code "root"})
     * @param level the log level string
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setLoggerLevel(String loggerName, String level) {
        Parameters levels = touchParameters(LoggingConfig.level);
        if (levels.hasParameter(loggerName)) {
            levels.removeParameter(loggerName);
        }
        levels.putValue(loggerName, level);
        return this;
    }

    /**
     * Returns all group names configured in the {@code groups} block.
     * @return an array of group names, or {@code null} if none are configured
     */
    public String @Nullable [] getGroupNames() {
        Parameters groupMap = getParameters(groups);
        return (groupMap != null ? groupMap.getParameterNames() : null);
    }

    /**
     * Returns the logger-to-level parameters for the given logging group.
     * @param groupName the logging group name
     * @return the {@code Parameters} mapping logger names to levels, or {@code null} if not found
     */
    @Nullable
    public Parameters getGroupLoggerLevels(String groupName) {
        Parameters groupMap = getParameters(groups);
        if (groupMap != null) {
            Object val = groupMap.getValue(groupName);
            if (val instanceof Parameters params) {
                return params;
            }
        }
        return null;
    }

    /**
     * Sets a logger level override for a specific logging group.
     * @param groupName the logging group name
     * @param loggerName the logger name
     * @param level the log level string
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig setGroupLoggerLevel(String groupName, String loggerName, String level) {
        Parameters groupMap = touchParameters(groups);
        Object existing = groupMap.getValue(groupName);
        Parameters groupLevels;
        if (existing instanceof Parameters params) {
            groupLevels = params;
        } else {
            groupLevels = new VariableParameters();
            groupMap.putValue(groupName, groupLevels);
        }
        if (groupLevels.hasParameter(loggerName)) {
            groupLevels.removeParameter(loggerName);
        }
        groupLevels.putValue(loggerName, level);
        return this;
    }

    /**
     * Returns whether per-profile logging overrides are defined.
     * @return true if profile overrides exist, false otherwise
     */
    public boolean hasProfiles() {
        return hasValue(profiles);
    }

    /**
     * Returns all profile names or expressions declared in the {@code profiles} block.
     * @return an array of profile expressions, or {@code null} if none are configured
     */
    public String @Nullable [] getProfileNames() {
        Parameters profileMap = getParameters(profiles);
        return (profileMap != null ? profileMap.getParameterNames() : null);
    }

    /**
     * Returns the {@code LoggingConfig} override block for the given profile name or expression.
     * @param profile the profile name or expression
     * @return the profile-specific {@code LoggingConfig}, or {@code null} if not found
     */
    @Nullable
    public LoggingConfig getProfileConfig(String profile) {
        Parameters profileMap = getParameters(profiles);
        if (profileMap != null && StringUtils.hasText(profile)) {
            Object val = profileMap.getValue(profile);
            if (val instanceof LoggingConfig loggingConfig) {
                return loggingConfig;
            }
            if (val instanceof VariableParameters vp) {
                LoggingConfig loggingConfig = new LoggingConfig();
                try {
                    loggingConfig.readFrom(vp);
                } catch (AponParseException e) {
                    throw new IllegalStateException(
                            "Invalid logging configuration for profile [" + profile + "]", e);
                }
                return loggingConfig;
            }
        }
        return null;
    }

    /**
     * Returns an existing profile-specific {@code LoggingConfig} or creates and attaches a new one.
     * @param profile the profile name or expression
     * @return a non-null {@code LoggingConfig} for the given profile
     */
    public LoggingConfig touchProfileConfig(@NonNull String profile) {
        Assert.hasText(profile, "profile must not be blank");
        Parameters profileMap = touchParameters(profiles);
        Object existing = profileMap.getValue(profile);
        if (existing instanceof LoggingConfig loggingConfig) {
            return loggingConfig;
        }
        LoggingConfig loggingConfig = new LoggingConfig();
        if (existing instanceof VariableParameters vp) {
            try {
                loggingConfig.readFrom(vp);
            } catch (AponParseException e) {
                throw new IllegalStateException(
                        "Invalid logging configuration for profile [" + profile + "]", e);
            }
        }
        if (profileMap.hasParameter(profile)) {
            profileMap.removeParameter(profile);
        }
        profileMap.putValue(profile, loggingConfig);
        return loggingConfig;
    }

    /**
     * Resolves an effective {@code LoggingConfig} by sequentially applying any matching
     * profile blocks from {@code profiles} against the given {@link EnvironmentProfiles}.
     * <p>If {@code environmentProfiles} is {@code null} or no profile entries match,
     * this instance is returned as-is.</p>
     * @param environmentProfiles the active environment profiles, or {@code null}
     * @return the effective {@code LoggingConfig}
     */
    @NonNull
    public LoggingConfig resolve(@Nullable EnvironmentProfiles environmentProfiles) {
        if (environmentProfiles == null || !hasProfiles()) {
            return this;
        }
        String[] profileNames = getProfileNames();
        if (profileNames == null || profileNames.length == 0) {
            return this;
        }
        List<LoggingConfig> matched = null;
        for (String profileExpr : profileNames) {
            if (StringUtils.hasText(profileExpr) && environmentProfiles.matchesProfiles(profileExpr)) {
                LoggingConfig profileConfig = getProfileConfig(profileExpr);
                if (profileConfig != null) {
                    if (matched == null) {
                        matched = new ArrayList<>();
                    }
                    matched.add(profileConfig);
                }
            }
        }
        if (matched == null) {
            return this;
        }
        LoggingConfig resolved = copy();
        resolved.removeValue(profiles);
        for (LoggingConfig override : matched) {
            resolved.mergeFrom(override);
        }
        return resolved;
    }

    /**
     * Merges explicitly configured values from the given {@code LoggingConfig} into this instance.
     * @param source the overriding {@code LoggingConfig}, may be {@code null}
     * @return this {@code LoggingConfig} instance
     */
    public LoggingConfig mergeFrom(@Nullable LoggingConfig source) {
        if (source == null) {
            return this;
        }
        if (StringUtils.hasText(source.getConfig())) {
            setConfig(source.getConfig());
        }
        if (StringUtils.hasText(source.getLogsDir())) {
            setLogsDir(source.getLogsDir());
        }
        if (StringUtils.hasText(source.getArchivedLogsDir())) {
            setArchivedLogsDir(source.getArchivedLogsDir());
        }
        if (StringUtils.hasText(source.getCharset())) {
            setCharset(source.getCharset());
        }
        if (StringUtils.hasText(source.getDefaultGroup())) {
            setDefaultGroup(source.getDefaultGroup());
        }
        mergeConsoleConfig(source);
        if (source.hasFileConfig()) {
            mergeFileConfig(source.getFileConfig());
        }
        if (source.hasSchedulerConfig()) {
            mergeChannelConfig(touchSchedulerConfig(), source.getSchedulerConfig());
        }
        if (source.hasAccesslogConfig()) {
            mergeChannelConfig(touchAccesslogConfig(), source.getAccesslogConfig());
        }
        String[] loggerNames = source.getLoggerNames();
        if (loggerNames != null) {
            for (String loggerName : loggerNames) {
                if (StringUtils.hasText(loggerName)) {
                    setLoggerLevel(loggerName, source.getLoggerLevel(loggerName));
                }
            }
        }
        String[] groupNames = source.getGroupNames();
        if (groupNames != null) {
            for (String groupName : groupNames) {
                Parameters groupLevels = source.getGroupLoggerLevels(groupName);
                if (groupLevels == null) {
                    continue;
                }
                String[] groupLoggerNames = groupLevels.getParameterNames();
                if (groupLoggerNames != null) {
                    for (String loggerName : groupLoggerNames) {
                        setGroupLoggerLevel(groupName, loggerName, groupLevels.getString(loggerName));
                    }
                }
            }
        }
        return this;
    }

    private void mergeConsoleConfig(@NonNull LoggingConfig source) {
        if (!source.hasConsoleConfig()) {
            return;
        }
        Object rawConsole = source.getValue(console);
        if (rawConsole instanceof Boolean enabled) {
            if (getValue(console) instanceof Parameters) {
                touchConsoleConfig().setEnabled(enabled);
            } else {
                setConsoleEnabled(enabled);
            }
            return;
        }
        LoggingConsoleConfig srcConsole = source.getConsoleConfig();
        if (srcConsole != null) {
            LoggingConsoleConfig dstConsole = touchConsoleConfig();
            if (srcConsole.hasEnabled()) {
                dstConsole.setEnabled(srcConsole.isEnabled());
            }
            if (StringUtils.hasText(srcConsole.getPattern())) {
                dstConsole.setPattern(srcConsole.getPattern());
            }
            if (StringUtils.hasText(srcConsole.getTarget())) {
                dstConsole.setTarget(srcConsole.getTarget());
            }
        }
    }

    private void mergeFileConfig(@Nullable LoggingFileConfig srcFile) {
        if (srcFile == null) {
            return;
        }
        LoggingFileConfig dstFile = touchFileConfig();
        if (srcFile.hasEnabled()) {
            dstFile.setEnabled(srcFile.isEnabled());
        }
        if (StringUtils.hasText(srcFile.getMaxFileSize())) {
            dstFile.setMaxFileSize(srcFile.getMaxFileSize());
        }
        if (srcFile.hasMaxHistory()) {
            dstFile.setMaxHistory(srcFile.getMaxHistory());
        }
        if (StringUtils.hasText(srcFile.getTotalSizeCap())) {
            dstFile.setTotalSizeCap(srcFile.getTotalSizeCap());
        }
        if (StringUtils.hasText(srcFile.getPattern())) {
            dstFile.setPattern(srcFile.getPattern());
        }
        if (StringUtils.hasText(srcFile.getFileNamePattern())) {
            dstFile.setFileNamePattern(srcFile.getFileNamePattern());
        }
    }

    private void mergeChannelConfig(
            @NonNull LoggingChannelConfig dst,
            @Nullable LoggingChannelConfig src) {
        if (src == null) {
            return;
        }
        if (src.hasEnabled()) {
            dst.setEnabled(src.isEnabled());
        }
        if (StringUtils.hasText(src.getLevel())) {
            dst.setLevel(src.getLevel());
        }
        if (src.getLoggers() != null && src.getLoggers().length > 0) {
            dst.setLoggers(src.getLoggers());
        }
        if (StringUtils.hasText(src.getMaxFileSize())) {
            dst.setMaxFileSize(src.getMaxFileSize());
        }
        if (src.hasMaxHistory()) {
            dst.setMaxHistory(src.getMaxHistory());
        }
        if (StringUtils.hasText(src.getTotalSizeCap())) {
            dst.setTotalSizeCap(src.getTotalSizeCap());
        }
        if (StringUtils.hasText(src.getPattern())) {
            dst.setPattern(src.getPattern());
        }
        if (src.hasAdditivity()) {
            dst.setAdditivity(src.isAdditivity());
        }
    }

}
