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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Memory-bounded ring-buffer appender used during early JVM bootstrap before
 * {@code AspectranConfig} and logging directories are resolved.
 * <p>Events captured here are replayed once the final Logback configuration is
 * assembled, preventing premature creation of log files in default paths or loss
 * of startup messages. A JVM shutdown safety hook flushes any un-replayed events
 * to {@code System.err} if startup fails before configuration completes.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class BootLogBufferAppender extends AppenderBase<ILoggingEvent> {

    /** Name of the bootstrap buffer appender attached to the root logger. */
    public static final String APPENDER_NAME = "ASPECTRAN-BOOT-BUFFER";

    /** Default maximum number of buffered startup log events. */
    public static final int DEFAULT_MAX_CAPACITY = 10_000;

    private static final DateTimeFormatter SAFETY_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    private final int maxCapacity;

    private final Deque<BufferedEvent> buffer = new ArrayDeque<>();

    private boolean overflowed;

    private boolean drained;

    @Nullable
    private Thread safetyFlushHook;

    /**
     * Instantiates a new BootLogBufferAppender with the default capacity.
     */
    public BootLogBufferAppender() {
        this(DEFAULT_MAX_CAPACITY);
    }

    /**
     * Instantiates a new BootLogBufferAppender with the specified maximum buffer capacity.
     * @param maxCapacity maximum number of log events retained in memory
     */
    public BootLogBufferAppender(int maxCapacity) {
        this.maxCapacity = Math.max(1, maxCapacity);
        setName(APPENDER_NAME);
    }

    @Override
    public void start() {
        super.start();
        registerSafetyFlushHook();
    }

    @Override
    public void stop() {
        unregisterSafetyFlushHook();
        super.stop();
    }

    @Override
    protected synchronized void append(@NonNull ILoggingEvent eventObject) {
        if (drained) {
            return;
        }
        eventObject.prepareForDeferredProcessing();
        if (buffer.size() >= maxCapacity) {
            buffer.removeFirst();
            overflowed = true;
        }
        buffer.addLast(new BufferedEvent(eventObject, LoggingGroupHelper.get()));
    }

    /**
     * Drains all buffered events and marks the buffer as consumed.
     * @return snapshot result containing captured events and overflow flag
     */
    @NonNull
    public synchronized DrainResult drain() {
        drained = true;
        unregisterSafetyFlushHook();
        List<BufferedEvent> events = new ArrayList<>(buffer);
        buffer.clear();
        boolean wasOverflowed = overflowed;
        overflowed = false;
        return new DrainResult(events, wasOverflowed);
    }

    /**
     * Returns the number of events currently buffered.
     * @return the buffered event count
     */
    public synchronized int size() {
        return buffer.size();
    }

    /**
     * Replays previously drained events into the configured {@link LoggerContext},
     * honoring each target logger's resolved effective level and the logging group
     * captured when the event was emitted.
     * @param loggerContext the target configured {@link LoggerContext}
     * @param drainResult the drained events to replay
     * @return the number of events forwarded to appenders
     */
    public static int replay(@NonNull LoggerContext loggerContext, @NonNull DrainResult drainResult) {
        int replayed = 0;
        for (BufferedEvent entry : drainResult.events()) {
            ILoggingEvent event = entry.event();
            Logger targetLogger = loggerContext.getLogger(event.getLoggerName());
            if (targetLogger.isEnabledFor(event.getLevel())) {
                try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope(entry.loggingGroup())) {
                    targetLogger.callAppenders(event);
                }
                replayed++;
            }
        }
        if (drainResult.overflowed()) {
            Logger log = loggerContext.getLogger(BootLogBufferAppender.class);
            log.warn("Boot log buffer exceeded its maximum capacity; oldest startup log events were discarded.");
        }
        return replayed;
    }

    /**
     * Flushes any un-replayed events to the given print stream (used on abnormal shutdown).
     * @param out the target stream (e.g., {@code System.err})
     */
    public void flushTo(@NonNull PrintStream out) {
        DrainResult result;
        synchronized (this) {
            if (drained || buffer.isEmpty()) {
                return;
            }
            drained = true;
            result = new DrainResult(new ArrayList<>(buffer), overflowed);
            buffer.clear();
        }
        if (result.overflowed()) {
            out.println("WARN [aspectran-logging] Boot log buffer overflowed; oldest startup events were discarded.");
        }
        for (BufferedEvent entry : result.events()) {
            ILoggingEvent event = entry.event();
            String timestamp = SAFETY_TIME_FORMAT.format(Instant.ofEpochMilli(event.getTimeStamp()));
            out.printf("%-5s %s [%s] %s - %s%n",
                    event.getLevel(), timestamp, event.getThreadName(),
                    event.getFormattedMessage(), event.getLoggerName());
            IThrowableProxy throwableProxy = event.getThrowableProxy();
            if (throwableProxy != null) {
                out.print(ThrowableProxyUtil.asString(throwableProxy));
            }
        }
        out.flush();
    }

    private synchronized void registerSafetyFlushHook() {
        if (safetyFlushHook == null) {
            Thread hook = new Thread(() -> flushTo(System.err), "aspectran-boot-log-flush");
            try {
                Runtime.getRuntime().addShutdownHook(hook);
                safetyFlushHook = hook;
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down
            }
        }
    }

    private synchronized void unregisterSafetyFlushHook() {
        if (safetyFlushHook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(safetyFlushHook);
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down
            } finally {
                safetyFlushHook = null;
            }
        }
    }

    /**
     * Captured log event along with the logging group active at the time of emission.
     * @param event the prepared Logback event
     * @param loggingGroup the logging group active on the emitting thread, or {@code null}
     */
    public record BufferedEvent(@NonNull ILoggingEvent event, @Nullable String loggingGroup) {
    }

    /**
     * Result returned when draining {@link BootLogBufferAppender}.
     * @param events the captured events in chronological order
     * @param overflowed whether events were dropped due to capacity limits
     */
    public record DrainResult(@NonNull List<BufferedEvent> events, boolean overflowed) {
    }

}
