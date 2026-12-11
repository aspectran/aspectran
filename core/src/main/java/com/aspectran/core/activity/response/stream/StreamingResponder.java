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

import com.aspectran.core.adapter.ResponseAdapter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/**
 * Contract for objects returned by action methods to produce a long-lived
 * streaming response (such as Server-Sent Events).
 *
 * <p>Created: 2026-12-12</p>
 */
public interface StreamingResponder {

    /**
     * Returns the stream timeout in milliseconds, or {@code null} to use the server default.
     * @return the timeout in milliseconds, or {@code null}
     */
    @Nullable
    Long getTimeout();

    /**
     * Prepares response metadata (such as headers and content type) before the stream is opened.
     * @param responseAdapter the current response adapter
     */
    void prepare(ResponseAdapter responseAdapter);

    /**
     * Binds this responder to the opened {@link ResponseStream}.
     * <p>Any data buffered prior to initialization should be written and flushed here.</p>
     * @param stream the opened response stream
     * @throws IOException if flushing buffered data fails
     */
    void initialize(ResponseStream stream) throws IOException;

    /**
     * Invoked when opening or initializing the stream fails.
     * @param cause the failure cause
     */
    default void onInitError(Throwable cause) {
    }

}
