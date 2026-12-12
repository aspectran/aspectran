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
 * Contains Server-Sent Events (SSE) configuration settings under {@link WebConfig}.
 *
 * <p>Created: 2026-12-12</p>
 */
public class WebSseConfig extends DefaultParameters {

    /** Whether the context SSE emitter registry and heartbeat support are enabled. */
    private static final ParameterKey enabled;

    /** The heartbeat interval in milliseconds (0 or negative to disable). */
    private static final ParameterKey heartbeatInterval;

    /** The SSE comment text used for heartbeat frames (empty string produces {@code :\n\n}). */
    private static final ParameterKey heartbeatComment;

    /** The default emitter timeout in milliseconds. */
    private static final ParameterKey defaultTimeout;

    /** The maximum number of concurrent emitters allowed per context (0 or negative for unlimited). */
    private static final ParameterKey maxEmitters;

    /** The overflow policy when capacity limits are exceeded ({@code REJECT} or {@code CLOSE_OLDEST}). */
    private static final ParameterKey overflowPolicy;

    /** Whether heartbeat writes should be dispatched asynchronously (recommended for blocking Servlet streams). */
    private static final ParameterKey asyncHeartbeat;

    private static final ParameterKey[] parameterKeys;

    static {
        enabled = new ParameterKey("enabled", ValueType.BOOLEAN);
        heartbeatInterval = new ParameterKey("heartbeatInterval", ValueType.LONG);
        heartbeatComment = new ParameterKey("heartbeatComment", ValueType.STRING);
        defaultTimeout = new ParameterKey("defaultTimeout", ValueType.LONG);
        maxEmitters = new ParameterKey("maxEmitters", ValueType.INT);
        overflowPolicy = new ParameterKey("overflowPolicy", ValueType.STRING);
        asyncHeartbeat = new ParameterKey("asyncHeartbeat", ValueType.BOOLEAN);

        parameterKeys = new ParameterKey[] {
                enabled,
                heartbeatInterval,
                heartbeatComment,
                defaultTimeout,
                maxEmitters,
                overflowPolicy,
                asyncHeartbeat
        };
    }

    /**
     * Instantiates a new {@code WebSseConfig}.
     */
    public WebSseConfig() {
        super(parameterKeys);
    }

    /**
     * Returns whether the {@code enabled} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasEnabled() {
        return hasValue(enabled);
    }

    /**
     * Returns whether SSE registry and heartbeat support are enabled.
     * @return {@code true} if enabled (default); {@code false} otherwise
     */
    public boolean isEnabled() {
        return getBoolean(enabled, true);
    }

    /**
     * Sets whether SSE registry and heartbeat support are enabled.
     * @param enabled {@code true} to enable; {@code false} to disable
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setEnabled(boolean enabled) {
        putValue(WebSseConfig.enabled, enabled);
        return this;
    }

    /**
     * Returns whether the {@code heartbeatInterval} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasHeartbeatInterval() {
        return hasValue(heartbeatInterval);
    }

    /**
     * Returns the heartbeat interval in milliseconds.
     * @return the heartbeat interval in milliseconds, or {@code null} if not set
     */
    public Long getHeartbeatInterval() {
        return getLong(heartbeatInterval);
    }

    /**
     * Sets the heartbeat interval in milliseconds (0 or negative to disable).
     * @param heartbeatInterval the heartbeat interval in milliseconds
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setHeartbeatInterval(long heartbeatInterval) {
        putValue(WebSseConfig.heartbeatInterval, heartbeatInterval);
        return this;
    }

    /**
     * Returns whether the {@code heartbeatComment} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasHeartbeatComment() {
        return hasValue(heartbeatComment);
    }

    /**
     * Returns the SSE comment text used for heartbeat frames.
     * @return the heartbeat comment text, or {@code null} if not set
     */
    public String getHeartbeatComment() {
        return getString(heartbeatComment);
    }

    /**
     * Sets the SSE comment text used for heartbeat frames.
     * @param heartbeatComment the heartbeat comment text
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setHeartbeatComment(String heartbeatComment) {
        putValue(WebSseConfig.heartbeatComment, heartbeatComment);
        return this;
    }

    /**
     * Returns whether the {@code defaultTimeout} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasDefaultTimeout() {
        return hasValue(defaultTimeout);
    }

    /**
     * Returns the default emitter timeout in milliseconds.
     * @return the default timeout in milliseconds, or {@code null} if not set
     */
    public Long getDefaultTimeout() {
        return getLong(defaultTimeout);
    }

    /**
     * Sets the default emitter timeout in milliseconds.
     * @param defaultTimeout the default timeout in milliseconds
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setDefaultTimeout(long defaultTimeout) {
        putValue(WebSseConfig.defaultTimeout, defaultTimeout);
        return this;
    }

    /**
     * Returns whether the {@code maxEmitters} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasMaxEmitters() {
        return hasValue(maxEmitters);
    }

    /**
     * Returns the maximum number of concurrent emitters allowed per context.
     * @return the maximum number of emitters (0 or negative for unlimited)
     */
    public int getMaxEmitters() {
        return getInt(maxEmitters, 0);
    }

    /**
     * Sets the maximum number of concurrent emitters allowed per context.
     * @param maxEmitters the maximum number of emitters (0 or negative for unlimited)
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setMaxEmitters(int maxEmitters) {
        putValue(WebSseConfig.maxEmitters, maxEmitters);
        return this;
    }

    /**
     * Returns whether the {@code overflowPolicy} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasOverflowPolicy() {
        return hasValue(overflowPolicy);
    }

    /**
     * Returns the overflow policy name ({@code REJECT} or {@code CLOSE_OLDEST}).
     * @return the overflow policy name, or {@code null} if not set
     */
    public String getOverflowPolicy() {
        return getString(overflowPolicy);
    }

    /**
     * Sets the overflow policy name ({@code REJECT} or {@code CLOSE_OLDEST}).
     * @param overflowPolicy the overflow policy name
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setOverflowPolicy(String overflowPolicy) {
        putValue(WebSseConfig.overflowPolicy, overflowPolicy);
        return this;
    }

    /**
     * Returns whether the {@code asyncHeartbeat} setting is present.
     * @return {@code true} if set; {@code false} otherwise
     */
    public boolean hasAsyncHeartbeat() {
        return hasValue(asyncHeartbeat);
    }

    /**
     * Returns whether heartbeat writes should be dispatched asynchronously.
     * @return {@code true} for asynchronous heartbeat dispatch; {@code false} otherwise
     */
    public boolean isAsyncHeartbeat() {
        return getBoolean(asyncHeartbeat, false);
    }

    /**
     * Sets whether heartbeat writes should be dispatched asynchronously.
     * @param asyncHeartbeat {@code true} for asynchronous heartbeat dispatch; {@code false} otherwise
     * @return this {@code WebSseConfig} instance
     */
    public WebSseConfig setAsyncHeartbeat(boolean asyncHeartbeat) {
        putValue(WebSseConfig.asyncHeartbeat, asyncHeartbeat);
        return this;
    }

}
