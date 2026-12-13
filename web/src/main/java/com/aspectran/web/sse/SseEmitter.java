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

import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ObjectUtils;
import com.aspectran.utils.StringifyContext;
import com.aspectran.utils.ToStringBuilder;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A {@link StreamingResponder} for sending Server-Sent Events (SSE) asynchronously
 * over a persistent HTTP connection.
 * <p>Action methods can return an {@code SseEmitter} instance directly without
 * extra response annotations. Once the activity hands off the underlying
 * {@link ResponseStream}, background threads may continue sending events until
 * {@link #complete()}, {@link #completeWithError(Throwable)}, timeout, or client
 * disconnection occurs.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public class SseEmitter implements StreamingResponder {

    /**
     * The media type value for Server-Sent Events ({@code text/event-stream}).
     */
    public static final String TEXT_EVENT_STREAM = MediaType.TEXT_EVENT_STREAM_VALUE;

    /**
     * The standard HTTP request header used by SSE clients when reconnecting
     * to indicate the last received event ID ({@code Last-Event-ID}).
     */
    public static final String LAST_EVENT_ID_HEADER = "Last-Event-ID";

    private static final byte[] DEFAULT_HEARTBEAT_FRAME = ":\n\n".getBytes(StandardCharsets.UTF_8);

    private final Long timeout;

    private final Object lock = new Object();

    private final List<byte[]> earlySendAttempts = new ArrayList<>();

    private final List<Runnable> timeoutCallbacks = new ArrayList<>();

    private final List<Consumer<Throwable>> errorCallbacks = new ArrayList<>();

    private final List<Runnable> completionCallbacks = new ArrayList<>();

    private StringifyContext stringifyContext;

    private volatile ResponseStream stream;

    private volatile boolean complete;

    private boolean timedOut;

    private Throwable failure;

    private boolean timeoutNotified;

    private boolean errorNotified;

    private boolean completionNotified;

    private volatile boolean heartbeatEnabled = true;

    private volatile long lastSentTimeNanos = System.nanoTime();

    /**
     * Creates a new {@code SseEmitter} using the server's default timeout.
     */
    public SseEmitter() {
        this(null);
    }

    /**
     * Creates a new {@code SseEmitter} with the given timeout in milliseconds.
     * @param timeout the timeout in milliseconds (0 or negative for no timeout,
     *      or {@code null} to use the server default)
     */
    public SseEmitter(@Nullable Long timeout) {
        this.timeout = timeout;
    }

    @Override
    @Nullable
    public Long getTimeout() {
        return timeout;
    }

    /**
     * Returns whether this emitter has been bound to an underlying {@link ResponseStream}
     * and has not yet completed.
     * @return {@code true} if initialized and active; {@code false} otherwise
     */
    public boolean isInitialized() {
        return (stream != null && !complete);
    }

    /**
     * Returns whether this emitter has completed (normally, with an error,
     * due to timeout, or on client disconnection).
     * @return {@code true} if completed; {@code false} otherwise
     */
    public boolean isCompleted() {
        return complete;
    }

    /**
     * Returns the {@link System#nanoTime()} timestamp of the most recent stream
     * initialization or successful write.
     * @return the last activity timestamp in nanoseconds
     */
    public long getLastSentTimeNanos() {
        return lastSentTimeNanos;
    }

    /**
     * Returns whether automatic heartbeat delivery is enabled for this emitter.
     * @return {@code true} if automatic heartbeats are enabled (default); {@code false} otherwise
     */
    public boolean isHeartbeatEnabled() {
        return heartbeatEnabled;
    }

    /**
     * Sets whether automatic heartbeat delivery is enabled for this emitter.
     * @param heartbeatEnabled {@code true} to enable automatic heartbeats; {@code false} to opt out
     */
    public void setHeartbeatEnabled(boolean heartbeatEnabled) {
        this.heartbeatEnabled = heartbeatEnabled;
    }

    /**
     * Sets an optional {@link StringifyContext} used when serializing event payloads to JSON.
     * @param stringifyContext the stringify context
     */
    public void setStringifyContext(@Nullable StringifyContext stringifyContext) {
        this.stringifyContext = stringifyContext;
    }

    /**
     * Returns the {@link StringifyContext} used for JSON payload serialization, if configured.
     * @return the stringify context, or {@code null}
     */
    @Nullable
    public StringifyContext getStringifyContext() {
        return stringifyContext;
    }

    @Override
    public void prepare(@NonNull ResponseAdapter responseAdapter) {
        responseAdapter.setContentType(TEXT_EVENT_STREAM);
        responseAdapter.setEncoding(StandardCharsets.UTF_8.name());
        responseAdapter.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
        responseAdapter.setHeader(HttpHeaders.X_ACCEL_BUFFERING, "no");
    }

    @Override
    public void initialize(@NonNull ResponseStream stream) throws IOException {
        Assert.notNull(stream, "stream must not be null");
        Throwable pendingFailure;
        boolean shouldComplete;
        synchronized (lock) {
            this.stream = stream;
            stream.onTimeout(this::handleTimeout);
            stream.onError(this::handleError);
            stream.onClose(this::handleCompletion);

            pendingFailure = this.failure;
            shouldComplete = this.complete;

            if (pendingFailure == null && !earlySendAttempts.isEmpty()) {
                for (byte[] frame : earlySendAttempts) {
                    stream.write(frame);
                }
                earlySendAttempts.clear();
                stream.flush();
            } else {
                earlySendAttempts.clear();
            }
            this.lastSentTimeNanos = System.nanoTime();
        }

        if (pendingFailure != null) {
            stream.completeWithError(pendingFailure);
        } else if (shouldComplete) {
            stream.complete();
        }
    }

    @Override
    public void onInitError(Throwable cause) {
        handleError(cause);
        handleCompletion();
    }

    /**
     * Sends an object as a {@code data:} event.
     * <p>{@link CharSequence} values are written as plain text; other objects are
     * serialized to JSON.</p>
     * @param object the data payload to send
     * @throws IOException if writing or flushing fails
     */
    public void send(@NonNull Object object) throws IOException {
        send(object, null);
    }

    /**
     * Sends an object as a {@code data:} event with an explicit media type hint.
     * @param object the data payload to send
     * @param mediaType the media type hint (e.g. {@link MediaType#APPLICATION_JSON}
     *      or {@link MediaType#TEXT_PLAIN}), or {@code null} for default handling
     * @throws IOException if writing or flushing fails
     */
    public void send(@NonNull Object object, @Nullable MediaType mediaType) throws IOException {
        Assert.notNull(object, "object must not be null");
        send(createEventBuilder().data(object, mediaType));
    }

    /**
     * Sends an SSE event constructed with the given {@link SseEventBuilder}.
     * @param builder the event builder
     * @throws IOException if writing or flushing fails
     */
    public void send(@NonNull SseEventBuilder builder) throws IOException {
        Assert.notNull(builder, "builder must not be null");
        send(builder.build());
    }

    /**
     * Sends an SSE event populated by the given customizer using a builder
     * bound to this emitter's {@link StringifyContext}.
     * @param eventConsumer customizer that populates the {@link SseEventBuilder}
     * @throws IOException if writing or flushing fails
     */
    public void send(@NonNull Consumer<SseEventBuilder> eventConsumer) throws IOException {
        Assert.notNull(eventConsumer, "eventConsumer must not be null");
        SseEventBuilder builder = createEventBuilder();
        eventConsumer.accept(builder);
        send(builder.build());
    }

    /**
     * Sends a pre-encoded SSE event frame.
     * <p>This allows callers such as {@link SseEmitterGroup} to serialize an event once
     * and deliver the resulting UTF-8 bytes to multiple emitters.</p>
     * @param frame the pre-encoded SSE frame bytes
     * @throws IOException if writing or flushing fails
     */
    public void send(byte @NonNull [] frame) throws IOException {
        Assert.notNull(frame, "frame must not be null");
        if (frame.length == 0) {
            return;
        }
        IOException failure = null;
        synchronized (lock) {
            Assert.state(!complete, "SseEmitter has already completed");
            if (stream == null) {
                earlySendAttempts.add(frame.clone());
                return;
            }
            try {
                stream.write(frame);
                stream.flush();
                this.lastSentTimeNanos = System.nanoTime();
            } catch (IOException e) {
                failure = e;
            }
        }
        if (failure != null) {
            completeWithError(failure);
            throw failure;
        }
    }

    /**
     * Sends a lightweight SSE comment heartbeat frame ({@code :\n\n}) if the stream
     * has already been initialized and is still open.
     * <p>Unlike {@link #send(SseEventBuilder)}, this method is a no-op before
     * {@link #initialize(ResponseStream)} or after completion, returning {@code false}.</p>
     * @return {@code true} if the heartbeat frame was written and flushed; {@code false} otherwise
     * @throws IOException if writing or flushing fails
     */
    public boolean sendHeartbeat() throws IOException {
        return sendHeartbeat(DEFAULT_HEARTBEAT_FRAME);
    }

    /**
     * Sends a pre-encoded SSE heartbeat frame if the stream has already been
     * initialized and is still open.
     * @param frame the pre-encoded SSE frame bytes
     * @return {@code true} if the heartbeat frame was written and flushed; {@code false} otherwise
     * @throws IOException if writing or flushing fails
     */
    public boolean sendHeartbeat(byte @NonNull [] frame) throws IOException {
        Assert.notNull(frame, "frame must not be null");
        if (frame.length == 0) {
            return false;
        }
        IOException failure = null;
        synchronized (lock) {
            if (complete || stream == null) {
                return false;
            }
            try {
                stream.write(frame);
                stream.flush();
                this.lastSentTimeNanos = System.nanoTime();
                return true;
            } catch (IOException e) {
                failure = e;
            }
        }
        completeWithError(failure);
        throw failure;
    }

    /**
     * Completes the SSE stream normally.
     */
    public void complete() {
        ResponseStream activeStream;
        synchronized (lock) {
            if (complete) {
                return;
            }
            complete = true;
            activeStream = stream;
        }
        if (activeStream != null) {
            activeStream.complete();
        }
        notifyCompletion();
    }

    /**
     * Completes the SSE stream abnormally with the given error.
     * @param cause the cause of failure
     */
    public void completeWithError(@NonNull Throwable cause) {
        Assert.notNull(cause, "cause must not be null");
        ResponseStream activeStream;
        synchronized (lock) {
            if (complete) {
                return;
            }
            complete = true;
            failure = cause;
            activeStream = stream;
        }
        if (activeStream != null) {
            activeStream.completeWithError(cause);
        }
        notifyError(cause);
        notifyCompletion();
    }

    /**
     * Registers a callback to invoke when the stream times out.
     * <p>Multiple callbacks may be registered; each callback is invoked at most once.</p>
     * @param callback the timeout callback
     */
    public void onTimeout(@NonNull Runnable callback) {
        Assert.notNull(callback, "callback must not be null");
        boolean invokeNow;
        synchronized (lock) {
            if (timedOut) {
                invokeNow = true;
            } else {
                timeoutCallbacks.add(callback);
                invokeNow = false;
            }
        }
        if (invokeNow) {
            callback.run();
        }
    }

    /**
     * Registers a callback to invoke when an error terminates the stream.
     * <p>Multiple callbacks may be registered; each callback is invoked at most once.</p>
     * @param callback the error callback
     */
    public void onError(@NonNull Consumer<Throwable> callback) {
        Assert.notNull(callback, "callback must not be null");
        Throwable existingFailure;
        synchronized (lock) {
            if (failure != null) {
                existingFailure = failure;
            } else {
                errorCallbacks.add(callback);
                existingFailure = null;
            }
        }
        if (existingFailure != null) {
            callback.accept(existingFailure);
        }
    }

    /**
     * Registers a callback to invoke when the stream completes for any reason
     * (normal completion, error, timeout, or client disconnection).
     * <p>Multiple callbacks may be registered; each callback is invoked at most once.</p>
     * @param callback the completion callback
     */
    public void onCompletion(@NonNull Runnable callback) {
        Assert.notNull(callback, "callback must not be null");
        boolean invokeNow;
        synchronized (lock) {
            if (complete) {
                invokeNow = true;
            } else {
                completionCallbacks.add(callback);
                invokeNow = false;
            }
        }
        if (invokeNow) {
            callback.run();
        }
    }

    private void handleTimeout() {
        synchronized (lock) {
            if (timedOut) {
                return;
            }
            timedOut = true;
            complete = true;
        }
        notifyTimeout();
        notifyCompletion();
    }

    private void handleError(Throwable cause) {
        synchronized (lock) {
            complete = true;
            if (failure == null) {
                failure = cause;
            }
        }
        if (cause != null) {
            notifyError(cause);
        }
        notifyCompletion();
    }

    private void handleCompletion() {
        synchronized (lock) {
            complete = true;
        }
        notifyCompletion();
    }

    private void notifyTimeout() {
        List<Runnable> callbacks;
        synchronized (lock) {
            if (timeoutNotified || timeoutCallbacks.isEmpty()) {
                timeoutNotified = true;
                return;
            }
            timeoutNotified = true;
            callbacks = new ArrayList<>(timeoutCallbacks);
        }
        for (Runnable callback : callbacks) {
            callback.run();
        }
    }

    private void notifyError(@NonNull Throwable cause) {
        List<Consumer<Throwable>> callbacks;
        synchronized (lock) {
            if (errorNotified || errorCallbacks.isEmpty()) {
                errorNotified = true;
                return;
            }
            errorNotified = true;
            callbacks = new ArrayList<>(errorCallbacks);
        }
        for (Consumer<Throwable> callback : callbacks) {
            callback.accept(cause);
        }
    }

    private void notifyCompletion() {
        List<Runnable> callbacks;
        synchronized (lock) {
            if (completionNotified || completionCallbacks.isEmpty()) {
                completionNotified = true;
                return;
            }
            completionNotified = true;
            callbacks = new ArrayList<>(completionCallbacks);
        }
        for (Runnable callback : callbacks) {
            callback.run();
        }
    }

    /**
     * Creates a new {@link SseEventBuilder} bound to this emitter's
     * {@link StringifyContext} configuration, if any.
     * @return a new event builder
     */
    @NonNull
    public SseEventBuilder createEventBuilder() {
        return new DefaultSseEventBuilder(stringifyContext);
    }

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder(ObjectUtils.simpleIdentityToString(this));
        tsb.append("timeout", timeout);
        tsb.append("completed", complete);
        return tsb.toString();
    }

    /**
     * Returns a new {@link SseEventBuilder} for constructing an SSE event.
     * @return a new event builder
     */
    @NonNull
    public static SseEventBuilder event() {
        return event(null);
    }

    /**
     * Returns a new {@link SseEventBuilder} configured with the given
     * {@link StringifyContext}.
     * @param stringifyContext the stringify context for JSON serialization, or {@code null}
     * @return a new event builder
     */
    @NonNull
    public static SseEventBuilder event(@Nullable StringifyContext stringifyContext) {
        return new DefaultSseEventBuilder(stringifyContext);
    }

}
