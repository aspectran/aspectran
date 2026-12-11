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

import com.aspectran.web.support.http.MediaType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A builder for constructing a Server-Sent Event (SSE) frame.
 *
 * <p>Created: 2026-12-12</p>
 */
public interface SseEventBuilder {

    /**
     * Adds an SSE {@code id:} field.
     * @param id the event ID
     * @return this builder
     */
    SseEventBuilder id(@NonNull String id);

    /**
     * Adds an SSE {@code event:} field.
     * @param eventName the event name
     * @return this builder
     */
    SseEventBuilder name(@NonNull String eventName);

    /**
     * Adds an SSE {@code retry:} field specifying the reconnection delay in milliseconds.
     * @param reconnectTimeMillis the reconnection time in milliseconds
     * @return this builder
     */
    SseEventBuilder reconnectTime(long reconnectTimeMillis);

    /**
     * Adds an SSE comment line ({@code :comment}).
     * @param comment the comment text
     * @return this builder
     */
    SseEventBuilder comment(@NonNull String comment);

    /**
     * Adds an SSE {@code data:} field for the given payload.
     * @param object the data payload
     * @return this builder
     */
    SseEventBuilder data(@NonNull Object object);

    /**
     * Adds an SSE {@code data:} field for the given payload with an explicit media type hint.
     * @param object the data payload
     * @param mediaType the media type hint, or {@code null} for default handling
     * @return this builder
     */
    SseEventBuilder data(@NonNull Object object, @Nullable MediaType mediaType);

    /**
     * Builds the UTF-8 encoded SSE frame bytes terminated by a blank line.
     * @return the encoded SSE frame bytes
     */
    byte @NonNull [] build();

}
