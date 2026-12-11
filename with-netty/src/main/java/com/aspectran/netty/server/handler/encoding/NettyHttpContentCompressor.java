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
package com.aspectran.netty.server.handler.encoding;

import com.aspectran.web.support.http.MediaType;
import io.netty.handler.codec.compression.CompressionOptions;
import io.netty.handler.codec.http.HttpContentCompressor;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponse;
import org.jspecify.annotations.NonNull;

/**
 * An {@link HttpContentCompressor} that excludes Server-Sent Events
 * ({@code text/event-stream}) responses from compression so that streaming
 * chunks are flushed immediately without encoder buffering.
 *
 * <p>Created: 2026-12-12</p>
 */
public class NettyHttpContentCompressor extends HttpContentCompressor {

    /**
     * Creates a new content compressor with default compression options.
     */
    public NettyHttpContentCompressor() {
        super();
    }

    /**
     * Creates a new content compressor with the given compression options.
     * @param compressionOptions variable compression options to apply when encoding
     */
    public NettyHttpContentCompressor(CompressionOptions... compressionOptions) {
        super(compressionOptions != null && compressionOptions.length > 0
                ? compressionOptions
                : new CompressionOptions[0]);
    }

    @Override
    protected Result beginEncode(@NonNull HttpResponse headers, String acceptEncoding) throws Exception {
        if (isEventStream(headers)) {
            return null;
        }
        return super.beginEncode(headers, acceptEncoding);
    }

    /**
     * Returns whether the response has a {@code text/event-stream} content type.
     * @param headers the HTTP response
     * @return {@code true} if the response is an SSE stream; {@code false} otherwise
     */
    protected boolean isEventStream(@NonNull HttpResponse headers) {
        String contentType = headers.headers().get(HttpHeaderNames.CONTENT_TYPE);
        if (contentType == null) {
            return false;
        }
        String sseType = MediaType.TEXT_EVENT_STREAM_VALUE;
        int len = sseType.length();
        if (!contentType.regionMatches(true, 0, sseType, 0, len)) {
            return false;
        }
        if (contentType.length() == len) {
            return true;
        }
        char next = contentType.charAt(len);
        return (next == ';' || Character.isWhitespace(next));
    }

}
