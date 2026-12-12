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
package com.aspectran.web.sse;

import com.aspectran.core.context.config.WebSseConfig;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.lifecycle.AbstractLifeCycle;
import com.aspectran.utils.thread.CustomizableThreadFactory;
import com.aspectran.web.service.WebService;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Framework-managed registry for tracking active {@link SseEmitter} instances
 * within a {@link WebService} context, providing shared-scheduler heartbeat
 * delivery, capacity enforcement, and graceful shutdown draining.
 *
 * <p>Instances are created and lifecycle-managed exclusively by the owning
 * {@link WebService} rather than by application code or the bean container.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public class SseEmitterRegistry extends AbstractLifeCycle {

    private static final Logger logger = LoggerFactory.getLogger(SseEmitterRegistry.class);

    /** Default heartbeat interval in milliseconds (15 seconds). */
    public static final long DEFAULT_HEARTBEAT_INTERVAL_MILLIS = 15_000L;

    private static final byte[] DEFAULT_HEARTBEAT_FRAME = ":\n\n".getBytes(StandardCharsets.UTF_8);

    private final WebService webService;

    private final Object registrationLock = new Object();

    private final Object schedulerLock = new Object();

    private final ConcurrentMap<SseEmitter, RegisteredEntry> entries = new ConcurrentHashMap<>();

    private final Deque<RegisteredEntry> orderedEntries = new ConcurrentLinkedDeque<>();

    private volatile boolean enabled = true;

    private volatile long heartbeatIntervalMillis = DEFAULT_HEARTBEAT_INTERVAL_MILLIS;

    private volatile byte[] heartbeatFrame = DEFAULT_HEARTBEAT_FRAME;

    private volatile Long defaultTimeout;

    private volatile int maxEmitters;

    private volatile OverflowPolicy overflowPolicy = OverflowPolicy.REJECT;

    private volatile boolean asyncHeartbeat;

    private volatile Executor heartbeatExecutor;

    private volatile ExecutorService internalHeartbeatExecutor;

    private volatile ScheduledExecutorService externalScheduler;

    private volatile ScheduledExecutorService internalScheduler;

    private volatile ScheduledFuture<?> scheduledFuture;

    /**
     * Policy applied when {@link #setMaxEmitters(int)} is exceeded.
     */
    public enum OverflowPolicy {
        /** Reject the new registration with an {@link IllegalStateException}. */
        REJECT,
        /** Complete and evict the oldest registered emitter to make room for the new one. */
        CLOSE_OLDEST
    }

    /**
     * Creates a standalone {@code SseEmitterRegistry} for internal/unit-test usage.
     */
    SseEmitterRegistry() {
        this.webService = null;
    }

    /**
     * Creates a {@code SseEmitterRegistry} bound to the given {@link WebService}.
     * @param webService the owning web service (must not be {@code null})
     */
    public SseEmitterRegistry(@NonNull WebService webService) {
        Assert.notNull(webService, "webService must not be null");
        this.webService = webService;
    }

    /**
     * Returns the {@link WebService} associated with this registry, if any.
     * @return the owning web service, or {@code null}
     */
    @Nullable
    public WebService getWebService() {
        return webService;
    }

    /**
     * Applies configuration settings from the given {@link WebSseConfig}.
     * @param config the SSE configuration
     */
    public void configure(@Nullable WebSseConfig config) {
        if (config == null) {
            return;
        }
        if (config.hasEnabled()) {
            setEnabled(config.isEnabled());
        }
        if (config.hasHeartbeatInterval()) {
            Long interval = config.getHeartbeatInterval();
            setHeartbeatIntervalMillis(interval != null ? interval : 0L);
        }
        if (config.hasHeartbeatComment()) {
            setHeartbeatComment(config.getHeartbeatComment());
        }
        if (config.hasDefaultTimeout()) {
            setDefaultTimeout(config.getDefaultTimeout());
        }
        if (config.hasMaxEmitters()) {
            setMaxEmitters(config.getMaxEmitters());
        }
        if (config.hasOverflowPolicy()) {
            String policy = config.getOverflowPolicy();
            if (StringUtils.hasText(policy)) {
                setOverflowPolicy(OverflowPolicy.valueOf(policy.trim().toUpperCase(Locale.ROOT)));
            }
        }
        if (config.hasAsyncHeartbeat()) {
            setAsyncHeartbeat(config.isAsyncHeartbeat());
        }
    }

    /**
     * Returns whether automatic emitter tracking and heartbeat delivery are enabled.
     * @return {@code true} if enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets whether automatic emitter tracking and heartbeat delivery are enabled.
     * @param enabled {@code true} to enable; {@code false} to disable
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the heartbeat interval in milliseconds.
     * @return the heartbeat interval in milliseconds (0 or negative means disabled)
     */
    public long getHeartbeatIntervalMillis() {
        return heartbeatIntervalMillis;
    }

    /**
     * Sets the heartbeat interval.
     * @param interval the heartbeat interval ({@code null} or non-positive to disable)
     */
    public void setHeartbeatInterval(@Nullable Duration interval) {
        setHeartbeatIntervalMillis(interval != null ? interval.toMillis() : 0L);
    }

    /**
     * Sets the heartbeat interval in milliseconds.
     * @param heartbeatIntervalMillis the interval in milliseconds (0 or negative to disable)
     */
    public void setHeartbeatIntervalMillis(long heartbeatIntervalMillis) {
        this.heartbeatIntervalMillis = heartbeatIntervalMillis;
    }

    /**
     * Sets the SSE comment text sent in heartbeat frames.
     * <p>An empty string (default) produces {@code :\n\n}; non-empty text produces
     * {@code :<comment>\n\n}.</p>
     * @param comment the comment text, or {@code null} for an empty comment
     */
    public void setHeartbeatComment(@Nullable String comment) {
        String text = (comment != null ? comment : "");
        this.heartbeatFrame = SseEmitter.event().comment(text).build();
    }

    /**
     * Returns the pre-encoded heartbeat frame bytes.
     * @return a copy of the heartbeat frame bytes
     */
    public byte @NonNull [] getHeartbeatFrame() {
        return heartbeatFrame.clone();
    }

    /**
     * Returns the configured default emitter timeout in milliseconds, if any.
     * @return the default timeout in milliseconds, or {@code null}
     */
    @Nullable
    public Long getDefaultTimeout() {
        return defaultTimeout;
    }

    /**
     * Sets the default emitter timeout in milliseconds.
     * @param defaultTimeout the default timeout in milliseconds, or {@code null}
     */
    public void setDefaultTimeout(@Nullable Long defaultTimeout) {
        this.defaultTimeout = defaultTimeout;
    }

    /**
     * Returns the global maximum number of emitters allowed (0 or negative for unlimited).
     * @return the maximum number of emitters
     */
    public int getMaxEmitters() {
        return maxEmitters;
    }

    /**
     * Sets the global maximum number of emitters allowed (0 or negative for unlimited).
     * @param maxEmitters the maximum number of emitters
     */
    public void setMaxEmitters(int maxEmitters) {
        this.maxEmitters = maxEmitters;
    }

    /**
     * Returns the overflow policy applied when {@link #getMaxEmitters()} is exceeded.
     * @return the overflow policy
     */
    @NonNull
    public OverflowPolicy getOverflowPolicy() {
        return overflowPolicy;
    }

    /**
     * Sets the overflow policy applied when {@link #getMaxEmitters()} is exceeded.
     * @param overflowPolicy the overflow policy
     */
    public void setOverflowPolicy(@NonNull OverflowPolicy overflowPolicy) {
        Assert.notNull(overflowPolicy, "overflowPolicy must not be null");
        this.overflowPolicy = overflowPolicy;
    }

    /**
     * Returns whether heartbeat writes are dispatched asynchronously to avoid blocking
     * the shared heartbeat scheduler thread on slow clients.
     * @return {@code true} if asynchronous heartbeat dispatch is enabled
     */
    public boolean isAsyncHeartbeat() {
        return asyncHeartbeat;
    }

    /**
     * Sets whether heartbeat writes should be dispatched asynchronously.
     * @param asyncHeartbeat {@code true} to dispatch heartbeats asynchronously
     */
    public void setAsyncHeartbeat(boolean asyncHeartbeat) {
        this.asyncHeartbeat = asyncHeartbeat;
    }

    /**
     * Sets a custom {@link Executor} used when {@link #isAsyncHeartbeat()} is enabled.
     * @param heartbeatExecutor the executor for heartbeat writes, or {@code null} to use
     *      virtual threads when asynchronous dispatch is enabled
     */
    public void setHeartbeatExecutor(@Nullable Executor heartbeatExecutor) {
        this.heartbeatExecutor = heartbeatExecutor;
    }

    /**
     * Sets an external {@link ScheduledExecutorService} for scheduling heartbeat checks.
     * <p>External schedulers are not shut down when this registry stops.</p>
     * @param scheduledExecutor the shared scheduled executor, or {@code null} to manage
     *      an internal single-thread scheduler lazily
     */
    public void setScheduledExecutor(@Nullable ScheduledExecutorService scheduledExecutor) {
        this.externalScheduler = scheduledExecutor;
    }

    /**
     * Checks whether a new emitter can be accepted under the current capacity policy
     * before response headers are committed.
     * @throws IllegalStateException if the registry is not started or the capacity
     *      limit is reached under {@link OverflowPolicy#REJECT}
     */
    public void checkCapacity() {
        if (!enabled) {
            return;
        }
        Assert.state(isStarted(), "SseEmitterRegistry is not started");
        if (maxEmitters > 0 && overflowPolicy == OverflowPolicy.REJECT) {
            synchronized (registrationLock) {
                Assert.state(isStarted(), "SseEmitterRegistry is not started");
                if (entries.size() >= maxEmitters) {
                    throw new IllegalStateException("Maximum SSE emitters reached: " + maxEmitters);
                }
            }
        }
    }

    /**
     * Registers an {@link SseEmitter} with this registry so that it receives
     * periodic heartbeats (when enabled) and is completed on service shutdown.
     * @param emitter the emitter to register
     * @return the registered emitter
     */
    @NonNull
    public SseEmitter register(@NonNull SseEmitter emitter) {
        Assert.notNull(emitter, "emitter must not be null");
        if (!enabled || emitter.isCompleted()) {
            return emitter;
        }
        Assert.state(isStarted(), "SseEmitterRegistry is not started");

        SseEmitter evicted = null;
        boolean newlyRegistered = false;
        synchronized (registrationLock) {
            Assert.state(isStarted(), "SseEmitterRegistry is not started");
            if (!entries.containsKey(emitter)) {
                if (maxEmitters > 0 && entries.size() >= maxEmitters) {
                    if (overflowPolicy == OverflowPolicy.REJECT) {
                        throw new IllegalStateException("Maximum SSE emitters reached: " + maxEmitters);
                    }
                    RegisteredEntry oldest = orderedEntries.pollFirst();
                    if (oldest != null) {
                        entries.remove(oldest.emitter);
                        evicted = oldest.emitter;
                    }
                }
                RegisteredEntry entry = new RegisteredEntry(emitter);
                entries.put(emitter, entry);
                orderedEntries.addLast(entry);
                newlyRegistered = true;
            }
        }

        if (evicted != null) {
            evicted.complete();
        }

        if (newlyRegistered) {
            emitter.onCompletion(() -> unregister(emitter));
            if (!isStarted()) {
                unregister(emitter);
                emitter.complete();
            } else if (heartbeatIntervalMillis > 0L && emitter.isHeartbeatEnabled() && !emitter.isCompleted()) {
                ensureHeartbeatStarted();
            }
        }
        return emitter;
    }

    /**
     * Unregisters the given {@link SseEmitter} from this registry without completing it.
     * @param emitter the emitter to unregister
     * @return {@code true} if the emitter was present and removed; {@code false} otherwise
     */
    public boolean unregister(@Nullable SseEmitter emitter) {
        if (emitter == null) {
            return false;
        }
        synchronized (registrationLock) {
            RegisteredEntry removed = entries.remove(emitter);
            if (removed == null) {
                return false;
            }
            orderedEntries.remove(removed);
            return true;
        }
    }

    /**
     * Returns the total number of currently registered emitters.
     * @return the number of active registered emitters
     */
    public int size() {
        return entries.size();
    }

    /**
     * Returns an unmodifiable snapshot of all currently registered emitters.
     * @return a snapshot collection of registered emitters
     */
    @NonNull
    public Collection<SseEmitter> getEmitters() {
        return List.copyOf(entries.keySet());
    }

    private void ensureHeartbeatStarted() {
        if (!isStarted() || !enabled || heartbeatIntervalMillis <= 0L) {
            return;
        }
        synchronized (schedulerLock) {
            if (!isStarted() || !enabled || heartbeatIntervalMillis <= 0L) {
                return;
            }
            if (scheduledFuture != null && !scheduledFuture.isCancelled() && !scheduledFuture.isDone()) {
                return;
            }
            ScheduledExecutorService scheduler = externalScheduler;
            if (scheduler == null) {
                if (internalScheduler == null || internalScheduler.isShutdown()) {
                    String threadPrefix = buildThreadNamePrefix();
                    CustomizableThreadFactory threadFactory = new CustomizableThreadFactory(threadPrefix);
                    threadFactory.setDaemon(true);
                    internalScheduler = Executors.newSingleThreadScheduledExecutor(threadFactory);
                }
                scheduler = internalScheduler;
            }
            long checkIntervalMillis = Math.clamp(heartbeatIntervalMillis / 2L, 100L, 5000L);
            scheduledFuture = scheduler.scheduleWithFixedDelay(
                    this::runHeartbeatTick,
                    checkIntervalMillis,
                    checkIntervalMillis,
                    TimeUnit.MILLISECONDS);
        }
    }

    @NonNull
    private String buildThreadNamePrefix() {
        String contextName = (webService != null ? webService.getContextName() : null);
        if (StringUtils.hasText(contextName)) {
            return "SseHeartbeat-" + contextName + "-";
        }
        return "SseHeartbeat-";
    }

    private void runHeartbeatTick() {
        if (!isStarted() || !enabled || heartbeatIntervalMillis <= 0L || entries.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        long intervalNanos = TimeUnit.MILLISECONDS.toNanos(heartbeatIntervalMillis);
        byte[] frame = this.heartbeatFrame;

        for (RegisteredEntry entry : entries.values()) {
            if (!isStarted()) {
                return;
            }
            SseEmitter emitter = entry.emitter;
            if (!emitter.isHeartbeatEnabled()) {
                continue;
            }
            if (!emitter.isInitialized()) {
                if (emitter.isCompleted()) {
                    unregister(emitter);
                }
                continue;
            }
            if ((now - emitter.getLastSentTimeNanos()) < intervalNanos) {
                continue;
            }
            dispatchHeartbeat(entry, frame);
        }
    }

    private void dispatchHeartbeat(@NonNull RegisteredEntry entry, byte @NonNull [] frame) {
        if (!entry.heartbeatInFlight.compareAndSet(false, true)) {
            return;
        }
        Executor executor = resolveHeartbeatExecutor();
        if (executor != null) {
            try {
                executor.execute(() -> {
                    try {
                        sendHeartbeatSafely(entry.emitter, frame);
                    } finally {
                        entry.heartbeatInFlight.set(false);
                    }
                });
            } catch (RuntimeException e) {
                entry.heartbeatInFlight.set(false);
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to schedule async SSE heartbeat for {}: {}", entry.emitter, e.getMessage());
                }
            }
        } else {
            try {
                sendHeartbeatSafely(entry.emitter, frame);
            } finally {
                entry.heartbeatInFlight.set(false);
            }
        }
    }

    @Nullable
    private Executor resolveHeartbeatExecutor() {
        Executor custom = this.heartbeatExecutor;
        if (custom != null) {
            return custom;
        }
        if (!asyncHeartbeat) {
            return null;
        }
        synchronized (schedulerLock) {
            if (!isStarted()) {
                return null;
            }
            if (internalHeartbeatExecutor == null || internalHeartbeatExecutor.isShutdown()) {
                internalHeartbeatExecutor = Executors.newVirtualThreadPerTaskExecutor();
            }
            return internalHeartbeatExecutor;
        }
    }

    private void sendHeartbeatSafely(@NonNull SseEmitter emitter, byte @NonNull [] frame) {
        if (!isStarted() || emitter.isCompleted()) {
            unregister(emitter);
            return;
        }
        try {
            emitter.sendHeartbeat(frame);
        } catch (IOException | IllegalStateException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Removing SSE emitter {} after heartbeat failure: {}", emitter, e.getMessage());
            }
            unregister(emitter);
        }
    }

    /**
     * Completes all currently registered emitters and clears the registry.
     */
    public void completeAll() {
        List<SseEmitter> toComplete;
        synchronized (registrationLock) {
            if (orderedEntries.isEmpty()) {
                return;
            }
            toComplete = new ArrayList<>(orderedEntries.size());
            for (RegisteredEntry entry : orderedEntries) {
                toComplete.add(entry.emitter);
            }
            entries.clear();
            orderedEntries.clear();
        }
        for (SseEmitter emitter : toComplete) {
            try {
                emitter.complete();
            } catch (Exception e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to complete SSE emitter {}: {}", emitter, e.getMessage());
                }
            }
        }
    }

    @Override
    protected void doStart() {
        // State transition handled by AbstractLifeCycle; heartbeat scheduler starts lazily
    }

    @Override
    protected void doStop() {
        ScheduledFuture<?> future;
        ScheduledExecutorService scheduler;
        ExecutorService asyncExecutor;
        synchronized (schedulerLock) {
            future = scheduledFuture;
            scheduledFuture = null;
            scheduler = internalScheduler;
            internalScheduler = null;
            asyncExecutor = internalHeartbeatExecutor;
            internalHeartbeatExecutor = null;
        }
        if (future != null) {
            future.cancel(false);
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (asyncExecutor != null) {
            asyncExecutor.shutdownNow();
        }
        completeAll();
    }

    private static final class RegisteredEntry {

        private final SseEmitter emitter;

        private final AtomicBoolean heartbeatInFlight = new AtomicBoolean(false);

        private RegisteredEntry(@NonNull SseEmitter emitter) {
            this.emitter = emitter;
        }

    }

}
