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

import com.aspectran.core.activity.response.RedirectTarget;
import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.adapter.AbstractResponseAdapter;
import com.aspectran.core.context.rule.RedirectRule;
import com.aspectran.undertow.activity.TowActivity;
import com.aspectran.utils.Assert;
import com.aspectran.web.sse.SseEmitter;
import com.aspectran.web.support.http.HttpStatus;
import com.aspectran.web.support.http.MediaType;
import com.aspectran.web.support.util.UriUtils;
import com.aspectran.web.support.util.WebUtils;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.handlers.encoding.AllowedContentEncodings;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import io.undertow.util.Methods;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.xnio.channels.StreamSinkChannel;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * An adapter that wraps an Undertow {@link HttpServerExchange}, exposing it as a
 * {@link com.aspectran.core.adapter.ResponseAdapter} for the Aspectran framework.
 * <p>This class acts as a bridge between the Aspectran core and the Undertow API,
 * allowing the framework to write to the Undertow response in a consistent, abstracted manner.</p>
 */
public class TowResponseAdapter extends AbstractResponseAdapter {

    private final TowActivity activity;

    private String contentType;

    private String charset;

    private Writer writer;

    private OutputStream outputStream;

    private TowNoBodyOutputStream noBodyOutputStream;

    private ResponseState responseState = ResponseState.NONE;

    private String reservedRedirectLocation;

    private final AtomicBoolean committed;

    private TowResponseStream responseStream;

    /**
     * Creates a new {@code TowResponseAdapter}.
     * @param exchange the native {@link HttpServerExchange} to wrap
     * @param activity the current activity
     */
    public TowResponseAdapter(HttpServerExchange exchange, TowActivity activity) {
        super(exchange);
        this.activity = activity;
        this.committed = (activity != null ? activity.getResponseCommitted() : new AtomicBoolean(false));
    }

    @Override
    public String getHeader(String name) {
        return getHttpServerExchange().getResponseHeaders().getFirst(name);
    }

    @Override
    public Collection<String> getHeaders(String name) {
        return getHttpServerExchange().getResponseHeaders().get(name);
    }

    @Override
    public Collection<String> getHeaderNames() {
        return getHttpServerExchange()
                .getResponseHeaders()
                .getHeaderNames()
                .stream()
                .map(HttpString::toString)
                .collect(Collectors.toSet());
    }

    @Override
    public boolean containsHeader(String name) {
        return getHttpServerExchange().getResponseHeaders().contains(name);
    }

    @Override
    public void setHeader(String name, String value) {
        setHeader(HttpString.tryFromString(name), value);
    }

    private void setHeader(HttpString name, String value) {
        Assert.notNull(name, "Header name must not be null");
        if (name.equals(Headers.CONTENT_TYPE)) {
            setContentType(value);
        } else {
            getHttpServerExchange().getResponseHeaders().put(name, value);
        }
    }

    @Override
    public void addHeader(String name, String value) {
        addHeader(HttpString.tryFromString(name), value);
    }

    private void addHeader(HttpString name, String value) {
        Assert.notNull(name, "Header name must not be null");
        if (name.equals(Headers.CONTENT_TYPE) &&
                !getHttpServerExchange().getResponseHeaders().contains(Headers.CONTENT_TYPE)) {
            setContentType(value);
        } else {
            getHttpServerExchange().getResponseHeaders().add(name, value);
        }
    }

    @Override
    public String getEncoding() {
        if (charset != null) {
            return charset;
        }
        return StandardCharsets.ISO_8859_1.name();
    }

    @Override
    public void setEncoding(String encoding) {
        this.charset = encoding;
        if (contentType != null) {
            getHttpServerExchange().getResponseHeaders().put(Headers.CONTENT_TYPE, getContentType());
        }
    }

    @Override
    public String getContentType() {
        if (contentType != null) {
            if (charset != null) {
                return contentType + ";charset=" + charset;
            } else {
                return contentType;
            }
        }
        return null;
    }

    @Override
    public void setContentType(String contentType) {
        if (contentType == null) {
            return;
        }
        MediaType type = MediaType.parseMediaType(contentType);
        String charset = type.getParameter(MediaType.PARAM_CHARSET);
        this.contentType = type.getType() + '/' + type.getSubtype();
        if (charset != null) {
            this.charset = charset;
        }
        if (this.charset != null) {
            String fullContentType = this.contentType + "; " + MediaType.PARAM_CHARSET + "=" + this.charset;
            getHttpServerExchange().getResponseHeaders().put(Headers.CONTENT_TYPE, fullContentType);
        } else {
            getHttpServerExchange().getResponseHeaders().put(Headers.CONTENT_TYPE, this.contentType);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if {@link #getWriter()} has already been called
     */
    @Override
    public OutputStream getOutputStream() throws IOException {
        Assert.state(responseStream == null,
                "Cannot call getOutputStream(), streaming already started");
        Assert.state(responseState != ResponseState.WRITER,
                "Cannot call getOutputStream(), getWriter() already called");
        responseState = ResponseState.STREAM;
        if (outputStream == null) {
            if (isLegacyHead()) {
                noBodyOutputStream = new TowNoBodyOutputStream();
                outputStream = noBodyOutputStream;
            } else {
                ifStartBlocking();
                outputStream = getHttpServerExchange().getOutputStream();
            }
        }
        return outputStream;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if {@link #getOutputStream()} has already been called
     */
    @Override
    public Writer getWriter() throws IOException {
        if (writer == null) {
            Assert.state(responseStream == null,
                    "Cannot call getWriter(), streaming already started");
            Assert.state(responseState != ResponseState.STREAM,
                    "Cannot call getWriter(), getOutputStream() already called");
            responseState = ResponseState.WRITER;
            if (outputStream == null) {
                if (isLegacyHead()) {
                    noBodyOutputStream = new TowNoBodyOutputStream();
                    outputStream = noBodyOutputStream;
                } else {
                    ifStartBlocking();
                    outputStream = getHttpServerExchange().getOutputStream();
                }
            }
            writer = new OutputStreamWriter(outputStream, getEncoding());
        }
        return writer;
    }

    /**
     * {@inheritDoc}
     * <p>If a redirect location has been reserved, this method sets the Location header.
     * It also flushes the underlying writer or output stream.</p>
     */
    @Override
    public void commit() throws IOException {
        if (responseStream != null || !committed.compareAndSet(false, true)) {
            return;
        }
        if (reservedRedirectLocation != null) {
            getHttpServerExchange().getResponseHeaders().put(Headers.LOCATION, reservedRedirectLocation);
            reservedRedirectLocation = null;
        }
        if (writer != null) {
            writer.flush();
        } else if (outputStream != null) {
            outputStream.flush();
        }

        if (noBodyOutputStream != null) {
            int status = getStatus();
            if (!getHttpServerExchange().getResponseHeaders().contains(Headers.CONTENT_LENGTH)) {
                if (status >= HttpStatus.OK.value() &&
                        status != HttpStatus.NO_CONTENT.value() &&
                        status != HttpStatus.NOT_MODIFIED.value()) {
                    getHttpServerExchange().setResponseContentLength(noBodyOutputStream.getContentLength());
                }
            }
        }
    }

    /**
     * {@inheritDoc}
     * <p>This implementation clears all response headers and resets the status to 200 OK.</p>
     */
    @Override
    public void reset() {
        Assert.state(responseStream == null && !committed.get(), "Cannot reset response; already committed");
        if (responseState == ResponseState.WRITER) {
            writer = null;
        }
        outputStream = null;
        noBodyOutputStream = null;
        getHttpServerExchange().getResponseHeaders().clear();
        setStatus(HttpStatus.OK.value());
    }

    /**
     * {@inheritDoc}
     * <p>This implementation reserves the redirect location. The actual redirect is
     * sent when {@link #commit()} is called.</p>
     */
    @Override
    public void redirect(String location) throws IOException {
        if (!activity.isResponded() && activity.hasTranslet()) {
            activity.getTranslet().redirect(location);
            return;
        }
        setStatus(HttpStatus.FOUND.value());
        reservedRedirectLocation = UriUtils.makeAbsoluteUrl(activity, location);
    }

    /**
     * {@inheritDoc}
     * <p>This implementation builds a redirect URL and reserves it.</p>
     */
    @Override
    public RedirectTarget redirect(RedirectRule redirectRule) throws IOException {
        if (!activity.isResponded() && activity.hasTranslet()) {
            activity.getTranslet().redirect(redirectRule);
            return WebUtils.getRedirectTarget(redirectRule, activity);
        }
        RedirectTarget redirectTarget = WebUtils.getRedirectTarget(redirectRule, activity);
        String path = redirectTarget.getLocation();
        redirect(path);
        return redirectTarget;
    }

    @Override
    public int getStatus() {
        return getHttpServerExchange().getStatusCode();
    }

    @Override
    public void setStatus(int status) {
        getHttpServerExchange().setStatusCode(status);
    }

    /**
     * {@inheritDoc}
     * <p>This implementation returns the path unchanged.</p>
     */
    @Override
    public String transformPath(String path) {
        return path;
    }

    @Override
    public boolean isStreamingSupported() {
        return true;
    }

    @Override
    public boolean isStreaming() {
        return (responseStream != null);
    }

    @Override
    @Nullable
    public ResponseStream getResponseStream() {
        return responseStream;
    }

    @Override
    public void prepareStream(StreamingResponder responder) {
        if (responder instanceof SseEmitter) {
            activity.getTowService().getSseEmitterRegistry().checkCapacity();
        }
    }

    @Override
    public ResponseStream openStream(@Nullable Long timeout) throws IOException {
        Assert.state(responseStream == null && !committed.get(), "Streaming response already opened");
        Assert.state(responseState == ResponseState.NONE,
                "Cannot open stream after getOutputStream() or getWriter() has been called");
        if (!committed.compareAndSet(false, true)) {
            throw new IllegalStateException("Cannot open stream; response already committed");
        }

        HttpServerExchange exchange = getHttpServerExchange();
        responseState = ResponseState.STREAM;

        if (exchange.getAttachment(AllowedContentEncodings.ATTACHMENT_KEY) != null &&
                !exchange.getResponseHeaders().contains(Headers.CONTENT_ENCODING)) {
            exchange.getResponseHeaders().put(Headers.CONTENT_ENCODING, Headers.IDENTITY.toString());
        }

        StreamSinkChannel sink = exchange.getResponseChannel();
        if (sink == null) {
            throw new IOException("Response channel is not available");
        }

        TowResponseStream stream = new TowResponseStream(exchange, sink);
        if (timeout == null) {
            timeout = activity.getTowService().getSseEmitterRegistry().getDefaultTimeout();
        }
        stream.start(timeout);
        activity.getTowService().registerResponseStream(stream);
        this.responseStream = stream;
        return stream;
    }

    @Override
    public void onStreamInitialized(StreamingResponder responder) {
        if (responder instanceof SseEmitter emitter) {
            activity.getTowService().getSseEmitterRegistry().register(emitter);
        }
    }

    private void ifStartBlocking() {
        if (!getHttpServerExchange().isBlocking()) {
            getHttpServerExchange().startBlocking();
        }
    }

    private HttpServerExchange getHttpServerExchange() {
        return getAdaptee();
    }

    private boolean isLegacyHead() {
        return Methods.HEAD.equals(getHttpServerExchange().getRequestMethod()) &&
                activity.getTowService().isLegacyHeadHandling();
    }

    /**
     * Represents the state of the response output.
     */
    private enum ResponseState {
        NONE,
        STREAM,
        WRITER
    }

    /**
     * An {@link OutputStream} that swallows all its data and counts bytes.
     */
    private static class TowNoBodyOutputStream extends OutputStream {

        private long contentLength = 0;

        @Override
        public void write(int b) {
            contentLength++;
        }

        @Override
        public void write(byte @NonNull [] b, int off, int len) {
            if (off < 0 || len < 0 || off + len > b.length) {
                throw new IndexOutOfBoundsException();
            }
            contentLength += len;
        }

        public long getContentLength() {
            return contentLength;
        }

    }

}
