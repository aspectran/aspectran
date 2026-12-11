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
package com.aspectran.web.activity.response.sse;

import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringifyContext;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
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

    private final Long timeout;

    private final Object lock = new Object();

    private final List<byte[]> earlySendAttempts = new ArrayList<>();

    private final AtomicBoolean timeoutNotified = new AtomicBoolean(false);

    private final AtomicBoolean errorNotified = new AtomicBoolean(false);

    private final AtomicBoolean completionNotified = new AtomicBoolean(false);

    private StringifyContext stringifyContext;

    private ResponseStream stream;

    private boolean complete;

    private boolean timedOut;

    private Throwable failure;

    private Runnable timeoutCallback;

    private Consumer<Throwable> errorCallback;

    private Runnable completionCallback;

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
        send(eventBuilder().data(object, mediaType));
    }

    /**
     * Sends an SSE event constructed with the given {@link SseEventBuilder}.
     * @param builder the event builder
     * @throws IOException if writing or flushing fails
     */
    public void send(@NonNull SseEventBuilder builder) throws IOException {
        Assert.notNull(builder, "builder must not be null");
        byte[] frame = builder.build();
        if (frame.length == 0) {
            return;
        }
        IOException failure = null;
        synchronized (lock) {
            Assert.state(!complete, "SseEmitter has already completed");
            if (stream == null) {
                earlySendAttempts.add(frame);
                return;
            }
            try {
                stream.write(frame);
                stream.flush();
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
     * @param callback the timeout callback
     */
    public void onTimeout(@NonNull Runnable callback) {
        Assert.notNull(callback, "callback must not be null");
        boolean invokeNow;
        synchronized (lock) {
            this.timeoutCallback = callback;
            invokeNow = this.timedOut;
        }
        if (invokeNow && timeoutNotified.compareAndSet(false, true)) {
            callback.run();
        }
    }

    /**
     * Registers a callback to invoke when an error terminates the stream.
     * @param callback the error callback
     */
    public void onError(@NonNull Consumer<Throwable> callback) {
        Assert.notNull(callback, "callback must not be null");
        Throwable existingFailure;
        synchronized (lock) {
            this.errorCallback = callback;
            existingFailure = this.failure;
        }
        if (existingFailure != null && errorNotified.compareAndSet(false, true)) {
            callback.accept(existingFailure);
        }
    }

    /**
     * Registers a callback to invoke when the stream completes for any reason
     * (normal completion, error, timeout, or client disconnection).
     * @param callback the completion callback
     */
    public void onCompletion(@NonNull Runnable callback) {
        Assert.notNull(callback, "callback must not be null");
        boolean alreadyCompleted;
        synchronized (lock) {
            this.completionCallback = callback;
            alreadyCompleted = this.complete;
        }
        if (alreadyCompleted && completionNotified.compareAndSet(false, true)) {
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
        Runnable callback;
        synchronized (lock) {
            callback = timeoutCallback;
        }
        if (callback != null && timeoutNotified.compareAndSet(false, true)) {
            callback.run();
        }
    }

    private void notifyError(@NonNull Throwable cause) {
        Consumer<Throwable> callback;
        synchronized (lock) {
            callback = errorCallback;
        }
        if (callback != null && errorNotified.compareAndSet(false, true)) {
            callback.accept(cause);
        }
    }

    private void notifyCompletion() {
        Runnable callback;
        synchronized (lock) {
            callback = completionCallback;
        }
        if (callback != null && completionNotified.compareAndSet(false, true)) {
            callback.run();
        }
    }

    @Override
    public String toString() {
        return "SseEmitter [timeout=" + timeout + "]";
    }

    /**
     * Returns a new {@link SseEventBuilder} for constructing an SSE event.
     * @return a new event builder
     */
    @NonNull
    public static SseEventBuilder event() {
        return new DefaultSseEventBuilder();
    }

    /**
     * Returns a new {@link SseEventBuilder} bound to this emitter's
     * {@link StringifyContext} configuration.
     * @return a new event builder
     */
    @NonNull
    public SseEventBuilder eventBuilder() {
        return new DefaultSseEventBuilder(stringifyContext);
    }

}
