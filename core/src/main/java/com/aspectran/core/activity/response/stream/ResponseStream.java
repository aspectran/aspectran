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

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Abstraction over a server-specific output channel for streaming responses.
 * <p>Implementations must be thread-safe so that background threads can write,
 * flush, or complete the stream concurrently after the originating
 * {@link com.aspectran.core.activity.Activity} has finished.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public interface ResponseStream {

    /**
     * Writes the given bytes to the underlying output stream.
     * @param data the bytes to write
     * @throws IOException if an I/O error occurs or the stream is closed
     */
    void write(byte[] data) throws IOException;

    /**
     * Flushes any buffered data immediately to the client.
     * @throws IOException if an I/O error occurs or the stream is closed
     */
    void flush() throws IOException;

    /**
     * Completes the streaming response normally and releases underlying resources.
     */
    void complete();

    /**
     * Completes the streaming response abnormally due to an error.
     * @param cause the error that caused termination
     */
    void completeWithError(Throwable cause);

    /**
     * Returns whether this stream is still open for writing.
     * @return {@code true} if the stream is open; {@code false} otherwise
     */
    boolean isOpen();

    /**
     * Registers a callback invoked when the stream closes or completes.
     * @param callback the close callback
     */
    void onClose(Runnable callback);

    /**
     * Registers a callback invoked when the container-level stream timeout expires.
     * @param callback the timeout callback
     */
    void onTimeout(Runnable callback);

    /**
     * Registers a callback invoked when an error occurs on the stream.
     * @param callback the error callback
     */
    void onError(Consumer<Throwable> callback);

}
