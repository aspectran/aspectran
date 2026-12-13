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
package com.aspectran.undertow.adapter;

import com.aspectran.core.activity.response.stream.AbstractResponseStream;
import io.undertow.server.HttpServerExchange;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.xnio.IoUtils;
import org.xnio.XnioExecutor;
import org.xnio.channels.StreamSinkChannel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link com.aspectran.core.activity.response.stream.ResponseStream} implementation
 * backed by an Undertow {@link HttpServerExchange} and {@link StreamSinkChannel}.
 *
 * <p>Created: 2026-12-13</p>
 */
final class TowResponseStream extends AbstractResponseStream {

    private final HttpServerExchange exchange;

    private final StreamSinkChannel sink;

    private final Object stateLock = new Object();

    private final Queue<ByteBuffer> writeQueue = new ConcurrentLinkedQueue<>();

    private final AtomicBoolean drainScheduled = new AtomicBoolean(false);

    private final AtomicBoolean exchangeFinished = new AtomicBoolean(false);

    private volatile boolean started;

    private volatile boolean flushRequested;

    private volatile boolean completing;

    private volatile boolean aborted;

    private volatile XnioExecutor.Key timeoutKey;

    TowResponseStream(@NonNull HttpServerExchange exchange, @NonNull StreamSinkChannel sink) {
        this.exchange = exchange;
        this.sink = sink;
    }

    void start(@Nullable Long timeout) {
        sink.getWriteSetter().set(channel -> drainOnIoThread());
        sink.getCloseSetter().set(channel -> handleChannelClosed());
        exchange.addExchangeCompleteListener((ex, next) -> {
            try {
                handleClose();
            } finally {
                next.proceed();
            }
        });
        if (timeout != null && timeout > 0L) {
            scheduleTimeout(timeout);
        }
        // Defer channel flushing/resuming until after the active handler call returns
        // so that WriteDispatchChannel does not see isInCall() + FLAG_DISPATCHED together
        exchange.dispatch(sink.getIoThread(), this::startOnIoThread);
    }

    private void scheduleTimeout(long timeoutMillis) {
        this.timeoutKey = exchange.getIoThread().executeAfter(
                () -> {
                    try {
                        exchange.getConnection().getWorker().execute(this::handleTimeout);
                    } catch (RejectedExecutionException ignored) {
                        handleTimeout();
                    }
                },
                timeoutMillis,
                TimeUnit.MILLISECONDS);
    }

    private void cancelTimeout() {
        XnioExecutor.Key key = this.timeoutKey;
        if (key != null) {
            key.remove();
        }
    }

    private void startOnIoThread() {
        // Flush initial response headers immediately even if nothing has been queued yet
        flushRequested = true;
        started = true;
        if (aborted) {
            abortOnIoThread();
            return;
        }
        if (drainScheduled.compareAndSet(false, true)) {
            drainOnIoThread();
        }
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            return;
        }
        synchronized (stateLock) {
            if (!isOpen()) {
                throw new IOException("Response stream is closed");
            }
            writeQueue.add(ByteBuffer.wrap(data.clone()));
        }
        requestDrain();
    }

    @Override
    public void flush() throws IOException {
        synchronized (stateLock) {
            if (!isOpen()) {
                throw new IOException("Response stream is closed");
            }
            flushRequested = true;
        }
        requestDrain();
    }

    @Override
    public void complete() {
        boolean transitioned;
        synchronized (stateLock) {
            transitioned = tryClose();
            if (transitioned) {
                completing = true;
            }
        }
        if (transitioned) {
            cancelTimeout();
            requestDrain();
            fireClose();
        }
    }

    @Override
    public void completeWithError(Throwable cause) {
        boolean transitioned;
        synchronized (stateLock) {
            transitioned = tryClose();
            if (transitioned) {
                aborted = true;
                writeQueue.clear();
            }
        }
        if (transitioned) {
            cancelTimeout();
            fireError(cause);
            if (started) {
                executeOnIoThread(this::abortOnIoThread);
            }
            fireClose();
        }
    }

    @Override
    public boolean isOpen() {
        return super.isOpen() && sink.isOpen();
    }

    private void requestDrain() {
        if (started && drainScheduled.compareAndSet(false, true)) {
            executeOnIoThread(this::drainOnIoThread);
        }
    }

    private void executeOnIoThread(Runnable task) {
        if (exchange.isInIoThread()) {
            task.run();
        } else {
            try {
                sink.getIoThread().execute(task);
            } catch (RejectedExecutionException e) {
                handleChannelShutdown(e);
            }
        }
    }

    private void drainOnIoThread() {
        try {
            for (;;) {
                if (aborted) {
                    abortOnIoThread();
                    return;
                }

                ByteBuffer current;
                while ((current = writeQueue.peek()) != null) {
                    while (current.hasRemaining()) {
                        int written = sink.write(current);
                        if (written == 0) {
                            sink.resumeWrites();
                            return;
                        }
                    }
                    writeQueue.poll();
                }

                if (flushRequested || completing) {
                    if (!sink.flush()) {
                        sink.resumeWrites();
                        return;
                    }
                    flushRequested = false;
                }

                if (completing) {
                    if (!writeQueue.isEmpty()) {
                        continue;
                    }
                    sink.suspendWrites();
                    drainScheduled.set(false);
                    finishExchange();
                    return;
                }

                sink.suspendWrites();
                drainScheduled.set(false);

                // Re-check after clearing drainScheduled to prevent missed wakeups
                if (aborted || completing || flushRequested || !writeQueue.isEmpty()) {
                    if (drainScheduled.compareAndSet(false, true)) {
                        continue;
                    }
                }
                return;
            }
        } catch (IOException e) {
            handleWriteFailure(e);
        } catch (Throwable t) {
            handleWriteFailure(new IOException("Unexpected error on streaming channel", t));
        }
    }

    private void finishExchange() {
        if (exchange.isBlocking() && exchange.isInIoThread()) {
            try {
                exchange.getConnection().getWorker().execute(this::endExchangeSafely);
            } catch (RejectedExecutionException ignored) {
                IoUtils.safeClose(sink, exchange.getConnection());
            }
        } else {
            endExchangeSafely();
        }
    }

    private void endExchangeSafely() {
        if (exchangeFinished.compareAndSet(false, true)) {
            try {
                if (!exchange.isComplete()) {
                    exchange.endExchange();
                }
            } catch (Throwable ignored) {
                IoUtils.safeClose(exchange.getConnection());
            }
        }
    }

    private void abortOnIoThread() {
        writeQueue.clear();
        sink.suspendWrites();
        drainScheduled.set(false);
        IoUtils.safeClose(sink, exchange.getConnection());
        if (!exchange.isComplete()) {
            finishExchange();
        }
    }

    private void handleWriteFailure(IOException cause) {
        boolean transitioned;
        synchronized (stateLock) {
            transitioned = tryClose();
            aborted = true;
            writeQueue.clear();
        }
        cancelTimeout();
        if (transitioned) {
            fireError(cause);
        }
        abortOnIoThread();
        if (transitioned) {
            fireClose();
        }
    }

    private void handleChannelShutdown(RejectedExecutionException cause) {
        boolean transitioned;
        synchronized (stateLock) {
            transitioned = tryClose();
            aborted = true;
            writeQueue.clear();
            drainScheduled.set(false);
        }
        cancelTimeout();
        if (transitioned) {
            fireError(cause);
        }
        IoUtils.safeClose(sink, exchange.getConnection());
        if (transitioned) {
            fireClose();
        }
    }

    private void handleChannelClosed() {
        handleClose();
        if (started && !exchange.isComplete()) {
            finishExchange();
        }
    }

    private void handleClose() {
        synchronized (stateLock) {
            markClosed();
            writeQueue.clear();
        }
        cancelTimeout();
        fireClose();
    }

}
