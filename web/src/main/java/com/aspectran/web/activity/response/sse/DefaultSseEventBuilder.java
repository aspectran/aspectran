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

import com.aspectran.utils.Assert;
import com.aspectran.utils.StringifyContext;
import com.aspectran.utils.json.JsonWriter;
import com.aspectran.web.support.http.MediaType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Default implementation of {@link SseEventBuilder}.
 * <p>Serializes non-{@link CharSequence} payloads (or payloads with a JSON media type)
 * to compact JSON using {@link JsonWriter}, splits multi-line text into individual
 * {@code data:} lines, and sanitizes line breaks in {@code id:} and {@code event:} fields.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public class DefaultSseEventBuilder implements SseEventBuilder {

    private static final Pattern LINE_BREAK_PATTERN = Pattern.compile("\r\n|\r|\n");

    private final StringifyContext stringifyContext;

    private final StringBuilder sb = new StringBuilder();

    /**
     * Creates a new {@code DefaultSseEventBuilder}.
     */
    public DefaultSseEventBuilder() {
        this(null);
    }

    /**
     * Creates a new {@code DefaultSseEventBuilder} with the given {@link StringifyContext}.
     * @param stringifyContext the stringify context for JSON serialization, or {@code null}
     */
    public DefaultSseEventBuilder(@Nullable StringifyContext stringifyContext) {
        this.stringifyContext = stringifyContext;
    }

    @Override
    public SseEventBuilder id(@NonNull String id) {
        Assert.notNull(id, "id must not be null");
        sb.append("id:").append(sanitizeFieldValue(id)).append('\n');
        return this;
    }

    @Override
    public SseEventBuilder name(@NonNull String eventName) {
        Assert.notNull(eventName, "eventName must not be null");
        sb.append("event:").append(sanitizeFieldValue(eventName)).append('\n');
        return this;
    }

    @Override
    public SseEventBuilder reconnectTime(long reconnectTimeMillis) {
        sb.append("retry:").append(reconnectTimeMillis).append('\n');
        return this;
    }

    @Override
    public SseEventBuilder comment(@NonNull String comment) {
        Assert.notNull(comment, "comment must not be null");
        String[] lines = LINE_BREAK_PATTERN.split(comment, -1);
        for (String line : lines) {
            sb.append(':').append(line).append('\n');
        }
        return this;
    }

    @Override
    public SseEventBuilder data(@NonNull Object object) {
        return data(object, null);
    }

    @Override
    public SseEventBuilder data(@NonNull Object object, @Nullable MediaType mediaType) {
        Assert.notNull(object, "object must not be null");
        String text;
        if ((mediaType != null && mediaType.isJson()) ||
                (mediaType == null && !(object instanceof CharSequence))) {
            text = toJson(object);
        } else {
            text = object.toString();
        }
        String[] lines = LINE_BREAK_PATTERN.split(text, -1);
        for (String line : lines) {
            sb.append("data:").append(line).append('\n');
        }
        return this;
    }

    @Override
    public byte @NonNull [] build() {
        if (sb.isEmpty()) {
            return new byte[0];
        }
        String frame = sb.toString() + '\n';
        return frame.getBytes(StandardCharsets.UTF_8);
    }

    private String toJson(Object object) {
        StringWriter sw = new StringWriter();
        JsonWriter jsonWriter = new JsonWriter(sw);
        if (stringifyContext != null) {
            jsonWriter.setStringifyContext(stringifyContext);
            if (!stringifyContext.hasPrettyPrint()) {
                jsonWriter.setPrettyPrint(false);
            }
        } else {
            jsonWriter.setPrettyPrint(false);
        }
        try {
            jsonWriter.writeValue(object);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize SSE data to JSON", e);
        }
        return sw.toString();
    }

    @NonNull
    private static String sanitizeFieldValue(@NonNull String value) {
        if (value.indexOf('\r') == -1 && value.indexOf('\n') == -1) {
            return value;
        }
        return LINE_BREAK_PATTERN.matcher(value).replaceAll("");
    }

}
