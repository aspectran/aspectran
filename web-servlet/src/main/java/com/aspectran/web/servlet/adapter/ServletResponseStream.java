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
package com.aspectran.web.servlet.adapter;

import com.aspectran.core.activity.response.stream.AbstractResponseStream;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import org.jspecify.annotations.NonNull;

import java.io.IOException;

/**
 * {@link com.aspectran.core.activity.response.stream.ResponseStream} implementation
 * backed by a Servlet {@link AsyncContext} and {@link ServletOutputStream}.
 *
 * <p>Created: 2026-12-13</p>
 */
final class ServletResponseStream extends AbstractResponseStream {

    private final AsyncContext asyncContext;

    private final ServletOutputStream outputStream;

    private final Object writeLock = new Object();

    ServletResponseStream(@NonNull AsyncContext asyncContext, @NonNull ServletOutputStream outputStream) {
        this.asyncContext = asyncContext;
        this.outputStream = outputStream;
    }

    void attachAsyncListener() {
        asyncContext.addListener(new AsyncListener() {
            @Override
            public void onComplete(AsyncEvent event) {
                handleClose();
            }

            @Override
            public void onTimeout(AsyncEvent event) {
                handleTimeout();
            }

            @Override
            public void onError(AsyncEvent event) {
                completeWithError(event.getThrowable());
            }

            @Override
            public void onStartAsync(AsyncEvent event) {
                // no-op
            }
        });
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            return;
        }
        synchronized (writeLock) {
            if (!isOpen()) {
                throw new IOException("Response stream is closed");
            }
            outputStream.write(data);
        }
    }

    @Override
    public void flush() throws IOException {
        synchronized (writeLock) {
            if (!isOpen()) {
                throw new IOException("Response stream is closed");
            }
            outputStream.flush();
        }
    }

    @Override
    public void complete() {
        if (tryClose()) {
            completeAsyncContext();
            fireClose();
        }
    }

    @Override
    public void completeWithError(Throwable cause) {
        if (tryClose()) {
            fireError(cause);
            completeAsyncContext();
            fireClose();
        }
    }

    private void completeAsyncContext() {
        try {
            asyncContext.complete();
        } catch (IllegalStateException ignored) {
            // AsyncContext may already be completed or dispatched
        }
    }

    private void handleClose() {
        markClosed();
        fireClose();
    }

}
