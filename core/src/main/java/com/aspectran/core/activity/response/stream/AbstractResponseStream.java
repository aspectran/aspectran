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
package com.aspectran.core.activity.response.stream;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Abstract base implementation of {@link ResponseStream} that manages stream
 * open/closed state and thread-safe registration and notification of lifecycle
 * callbacks (close, timeout, and error).
 *
 * <p>Created: 2026-12-13</p>
 */
public abstract class AbstractResponseStream implements ResponseStream {

    private final AtomicBoolean open = new AtomicBoolean(true);

    private final AtomicBoolean closeNotified = new AtomicBoolean(false);

    private final List<Runnable> closeCallbacks = new CopyOnWriteArrayList<>();

    private final List<Runnable> timeoutCallbacks = new CopyOnWriteArrayList<>();

    private final List<Consumer<Throwable>> errorCallbacks = new CopyOnWriteArrayList<>();

    @Override
    public boolean isOpen() {
        return open.get();
    }

    @Override
    public void onClose(@Nullable Runnable callback) {
        if (callback != null) {
            closeCallbacks.add(callback);
        }
    }

    @Override
    public void onTimeout(@Nullable Runnable callback) {
        if (callback != null) {
            timeoutCallbacks.add(callback);
        }
    }

    @Override
    public void onError(@Nullable Consumer<Throwable> callback) {
        if (callback != null) {
            errorCallbacks.add(callback);
        }
    }

    /**
     * Atomically transitions the stream state from open to closed.
     * @return {@code true} if the state transitioned from open to closed;
     *      {@code false} if the stream was already closed
     */
    protected boolean tryClose() {
        return open.compareAndSet(true, false);
    }

    /**
     * Marks the stream as closed unconditionally.
     */
    protected void markClosed() {
        open.set(false);
    }

    /**
     * Invokes registered timeout callbacks and then completes the stream.
     */
    protected void handleTimeout() {
        for (Runnable callback : timeoutCallbacks) {
            callback.run();
        }
        complete();
    }

    /**
     * Invokes registered error callbacks with the given cause if non-null.
     * @param cause the error cause, may be {@code null}
     */
    protected void fireError(@Nullable Throwable cause) {
        if (cause != null) {
            for (Consumer<Throwable> callback : errorCallbacks) {
                callback.accept(cause);
            }
        }
    }

    /**
     * Invokes {@link #onBeforeClose()} and all registered close callbacks at most once.
     */
    protected void fireClose() {
        if (closeNotified.compareAndSet(false, true)) {
            onBeforeClose();
            for (Runnable callback : closeCallbacks) {
                callback.run();
            }
        }
    }

    /**
     * Hook invoked once immediately before close callbacks are notified.
     */
    protected void onBeforeClose() {
        // no-op by default
    }

}
