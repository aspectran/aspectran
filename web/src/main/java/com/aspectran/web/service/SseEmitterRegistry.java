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
package com.aspectran.web.service;

import com.aspectran.web.sse.SseEmitter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collection;

/**
 * Framework-managed registry contract for tracking active {@link SseEmitter} instances
 * within a {@link WebService} context, providing capacity enforcement, shared-scheduler
 * heartbeat delivery, and graceful shutdown draining.
 *
 * <p>Instances are created and lifecycle-managed exclusively by the owning
 * {@link WebService} rather than by application code or the bean container.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public interface SseEmitterRegistry {

    /**
     * Policy applied when {@link #getMaxEmitters()} is exceeded.
     */
    enum OverflowPolicy {
        /** Reject the new registration with an {@link IllegalStateException}. */
        REJECT,
        /** Complete and evict the oldest registered emitter to make room for the new one. */
        CLOSE_OLDEST
    }

    /**
     * Returns the {@link WebService} associated with this registry, if any.
     * @return the owning web service, or {@code null}
     */
    @Nullable
    WebService getWebService();

    /**
     * Returns whether automatic emitter tracking and heartbeat delivery are enabled.
     * @return {@code true} if enabled
     */
    boolean isEnabled();

    /**
     * Returns the heartbeat interval in milliseconds.
     * @return the heartbeat interval in milliseconds (0 or negative means disabled)
     */
    long getHeartbeatIntervalMillis();

    /**
     * Returns the pre-encoded heartbeat frame bytes.
     * @return a copy of the heartbeat frame bytes
     */
    byte @NonNull [] getHeartbeatFrame();

    /**
     * Returns the configured default emitter timeout in milliseconds, if any.
     * @return the default timeout in milliseconds, or {@code null}
     */
    @Nullable
    Long getDefaultTimeout();

    /**
     * Returns the global maximum number of emitters allowed (0 or negative for unlimited).
     * @return the maximum number of emitters
     */
    int getMaxEmitters();

    /**
     * Returns the overflow policy applied when {@link #getMaxEmitters()} is exceeded.
     * @return the overflow policy
     */
    @NonNull
    OverflowPolicy getOverflowPolicy();

    /**
     * Returns whether heartbeat writes are dispatched asynchronously to avoid blocking
     * the shared heartbeat scheduler thread on slow clients.
     * @return {@code true} if asynchronous heartbeat dispatch is enabled
     */
    boolean isAsyncHeartbeat();

    /**
     * Checks whether a new emitter can be accepted under the current capacity policy
     * before response headers are committed.
     * @throws IllegalStateException if the registry is not started or the capacity
     *      limit is reached under {@link OverflowPolicy#REJECT}
     */
    void checkCapacity();

    /**
     * Registers an {@link SseEmitter} with this registry so that it receives
     * periodic heartbeats (when enabled) and is completed on service shutdown.
     * @param emitter the emitter to register
     * @return the registered emitter
     */
    @NonNull
    SseEmitter register(@NonNull SseEmitter emitter);

    /**
     * Unregisters the given {@link SseEmitter} from this registry without completing it.
     * @param emitter the emitter to unregister
     * @return {@code true} if the emitter was present and removed; {@code false} otherwise
     */
    boolean unregister(@Nullable SseEmitter emitter);

    /**
     * Returns the total number of currently registered emitters.
     * @return the number of active registered emitters
     */
    int size();

    /**
     * Returns an unmodifiable snapshot of all currently registered emitters.
     * @return a snapshot collection of registered emitters
     */
    @NonNull
    Collection<SseEmitter> getEmitters();

}
