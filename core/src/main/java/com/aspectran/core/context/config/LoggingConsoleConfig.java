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
 * Configuration for console logging output.
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingConsoleConfig extends DefaultParameters {

    /** Whether console logging is enabled. */
    private static final ParameterKey enabled;

    /** The log layout pattern for console output. */
    private static final ParameterKey pattern;

    /** The console output target (e.g., {@code System.out} or {@code System.err}). */
    private static final ParameterKey target;

    private static final ParameterKey[] parameterKeys;

    static {
        enabled = new ParameterKey("enabled", ValueType.BOOLEAN);
        pattern = new ParameterKey("pattern", ValueType.STRING);
        target = new ParameterKey("target", ValueType.STRING);

        parameterKeys = new ParameterKey[] {
                enabled,
                pattern,
                target
        };
    }

    /**
     * Instantiates a new LoggingConsoleConfig.
     */
    public LoggingConsoleConfig() {
        super(parameterKeys);
    }

    /**
     * Returns whether console logging is enabled.
     * @return true if enabled, false otherwise
     */
    public boolean isEnabled() {
        return getBoolean(enabled, false);
    }

    /**
     * Returns whether the {@code enabled} flag is explicitly set.
     * @return true if set, false otherwise
     */
    public boolean hasEnabled() {
        return hasValue(enabled);
    }

    /**
     * Sets whether console logging is enabled.
     * @param enabled true to enable console logging
     * @return this {@code LoggingConsoleConfig} instance
     */
    public LoggingConsoleConfig setEnabled(boolean enabled) {
        putValue(LoggingConsoleConfig.enabled, enabled);
        return this;
    }

    /**
     * Returns the console layout pattern.
     * @return the pattern string, or {@code null} if not set
     */
    public String getPattern() {
        return getString(pattern);
    }

    /**
     * Sets the console layout pattern.
     * @param pattern the layout pattern
     * @return this {@code LoggingConsoleConfig} instance
     */
    public LoggingConsoleConfig setPattern(String pattern) {
        putValue(LoggingConsoleConfig.pattern, pattern);
        return this;
    }

    /**
     * Returns the console output target stream name.
     * @return the target (e.g., {@code System.out} or {@code System.err}), or {@code null} if not set
     */
    public String getTarget() {
        return getString(target);
    }

    /**
     * Sets the console output target stream name.
     * @param target the target stream name
     * @return this {@code LoggingConsoleConfig} instance
     */
    public LoggingConsoleConfig setTarget(String target) {
        putValue(LoggingConsoleConfig.target, target);
        return this;
    }

}
