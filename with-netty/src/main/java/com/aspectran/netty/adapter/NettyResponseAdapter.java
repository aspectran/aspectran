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
package com.aspectran.netty.adapter;

import com.aspectran.core.activity.response.RedirectTarget;
import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.adapter.AbstractResponseAdapter;
import com.aspectran.core.context.rule.RedirectRule;
import com.aspectran.netty.activity.NettyActivity;
import com.aspectran.netty.server.handler.NettyIdleStateHandler;
import com.aspectran.utils.Assert;
import com.aspectran.web.sse.SseEmitter;
import com.aspectran.web.support.http.MediaType;
import com.aspectran.web.support.util.UriUtils;
import com.aspectran.web.support.util.WebUtils;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.handler.codec.http2.Http2StreamChannel;
import io.netty.util.concurrent.ScheduledFuture;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * An adapter that wraps Netty's response mechanism, exposing it as a
 * {@link com.aspectran.core.adapter.ResponseAdapter} for the Aspectran framework.
 *
 * <p>Created: 2026-09-02</p>
 */
public class NettyResponseAdapter extends AbstractResponseAdapter {

    private final ChannelHandlerContext ctx;

    private final FullHttpRequest request;

    private final NettyActivity activity;

    private final HttpHeaders headers = new DefaultHttpHeaders();

    private HttpResponseStatus status = HttpResponseStatus.OK;

    private String contentType;

    private String charset;

    private ByteBuf buffer;

    private ByteBufOutputStream outputStream;

    private Writer writer;

    private ResponseState responseState = ResponseState.NONE;

    private String reservedRedirectLocation;

    private final AtomicBoolean committed;

    private NettyResponseStream responseStream;

    /**
     * Creates a new {@code NettyResponseAdapter}.
     * @param ctx the Netty {@link ChannelHandlerContext} for the client connection
     * @param request the native Netty {@link FullHttpRequest} being responded to
     * @param activity the current {@link NettyActivity}
     */
    public NettyResponseAdapter(ChannelHandlerContext ctx, FullHttpRequest request, NettyActivity activity) {
        super(ctx);
        this.ctx = ctx;
        this.request = request;
        this.activity = activity;
        this.committed = (activity != null ? activity.getResponseCommitted() : new AtomicBoolean(false));
    }

    /**
     * Returns the Netty HTTP response headers.
     * @return the response headers
     */
    public HttpHeaders getNettyHeaders() {
        return headers;
    }

    @Override
    public String getHeader(String name) {
        return headers.get(name);
    }

    @Override
    public Collection<String> getHeaders(String name) {
        return headers.getAll(name);
    }

    @Override
    public Collection<String> getHeaderNames() {
        return headers.names().stream().map(CharSequence::toString).collect(Collectors.toSet());
    }

    @Override
    public boolean containsHeader(String name) {
        return headers.contains(name);
    }

    @Override
    public void setHeader(String name, String value) {
        Assert.notNull(name, "Header name must not be null");
        if (HttpHeaderNames.CONTENT_TYPE.contentEqualsIgnoreCase(name)) {
            setContentType(value);
        } else {
            headers.set(name, value);
        }
    }

    @Override
    public void addHeader(String name, String value) {
        Assert.notNull(name, "Header name must not be null");
        if (HttpHeaderNames.CONTENT_TYPE.contentEqualsIgnoreCase(name) &&
                !headers.contains(HttpHeaderNames.CONTENT_TYPE)) {
            setContentType(value);
        } else {
            headers.add(name, value);
        }
    }

    @Override
    public String getEncoding() {
        if (charset != null) {
            return charset;
        }
        return StandardCharsets.UTF_8.name();
    }

    @Override
    public void setEncoding(String encoding) {
        this.charset = encoding;
        if (contentType != null) {
            headers.set(HttpHeaderNames.CONTENT_TYPE, getContentType());
        }
    }

    @Override
    public String getContentType() {
        if (contentType != null) {
            if (charset != null) {
                return contentType + "; charset=" + charset;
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
        String parsedCharset = type.getParameter(MediaType.PARAM_CHARSET);
        this.contentType = type.getType() + '/' + type.getSubtype();
        if (parsedCharset != null) {
            this.charset = parsedCharset;
        }
        if (this.charset != null) {
            headers.set(HttpHeaderNames.CONTENT_TYPE, this.contentType + "; charset=" + this.charset);
        } else {
            headers.set(HttpHeaderNames.CONTENT_TYPE, this.contentType);
        }
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        Assert.state(responseState != ResponseState.WRITER,
                "Cannot call getOutputStream(), getWriter() already called");
        responseState = ResponseState.STREAM;
        if (outputStream == null) {
            ensureBuffer();
            outputStream = new ByteBufOutputStream(buffer);
        }
        return outputStream;
    }

    @Override
    public Writer getWriter() throws IOException {
        if (writer == null) {
            Assert.state(responseState != ResponseState.STREAM,
                    "Cannot call getWriter(), getOutputStream() already called");
            responseState = ResponseState.WRITER;
            ensureBuffer();
            outputStream = new ByteBufOutputStream(buffer);
            writer = new OutputStreamWriter(outputStream, getEncoding());
        }
        return writer;
    }

    private void ensureBuffer() {
        if (buffer == null) {
            buffer = ctx.alloc().buffer();
        }
    }

    @Override
    public void commit() throws IOException {
        if (responseStream != null || !committed.compareAndSet(false, true)) {
            return;
        }

        if (reservedRedirectLocation != null) {
            headers.set(HttpHeaderNames.LOCATION, reservedRedirectLocation);
            reservedRedirectLocation = null;
        }

        if (writer != null) {
            writer.flush();
        } else if (outputStream != null) {
            outputStream.flush();
        }

        ByteBuf content = (buffer != null ? buffer : Unpooled.EMPTY_BUFFER);
        int contentLength = content.readableBytes();
        this.buffer = null;
        this.outputStream = null;
        this.writer = null;

        final FullHttpResponse response;
        if (isLegacyHead()) {
            response = new DefaultFullHttpResponse(request.protocolVersion(), status, Unpooled.EMPTY_BUFFER);
            if (content != Unpooled.EMPTY_BUFFER) {
                content.release();
            }
        } else {
            response = new DefaultFullHttpResponse(request.protocolVersion(), status, content);
        }
        response.headers().set(headers);

        if (contentType != null && !response.headers().contains(HttpHeaderNames.CONTENT_TYPE)) {
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, getContentType());
        }

        if (!response.headers().contains(HttpHeaderNames.CONTENT_LENGTH)) {
            if (status.code() >= HttpResponseStatus.OK.code() &&
                    !status.equals(HttpResponseStatus.NO_CONTENT) &&
                    !status.equals(HttpResponseStatus.NOT_MODIFIED)) {
                HttpUtil.setContentLength(response, contentLength);
            }
        }

        if (isHttp2()) {
            ctx.writeAndFlush(response);
        } else if (isKeepAlive()) {
            HttpUtil.setKeepAlive(response, true);
            ctx.writeAndFlush(response);
        } else {
            response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ChannelFuture future = ctx.writeAndFlush(response);
            future.addListener(ChannelFutureListener.CLOSE);
        }
    }

    private boolean isLegacyHead() {
        return HttpMethod.HEAD.equals(request.method()) &&
                activity.getNettyService().isLegacyHeadHandling();
    }

    private boolean isHttp2() {
        return (request.protocolVersion() != null && request.protocolVersion().majorVersion() >= 2) ||
                (ctx != null && ctx.channel() instanceof Http2StreamChannel);
    }

    private boolean isKeepAlive() {
        return HttpUtil.isKeepAlive(request) && status.code() < HttpResponseStatus.BAD_REQUEST.code();
    }

    /**
     * Returns whether the response has already been committed and flushed.
     * @return true if the response is committed; false otherwise
     */
    public boolean isCommitted() {
        return committed.get();
    }

    /**
     * Atomically marks this response adapter as committed so that only one party
     * (normal completion, streaming handoff, or timeout handler) can emit a response.
     * @return {@code true} if this call transitioned the state to committed;
     *      {@code false} if already committed
     */
    public boolean tryMarkCommitted() {
        return committed.compareAndSet(false, true);
    }

    /**
     * Releases any buffered response content that was not committed.
     * Must be called only after request processing on the worker thread has finished.
     */
    public void releaseBuffer() {
        ByteBuf buf = this.buffer;
        if (buf != null) {
            this.buffer = null;
            this.outputStream = null;
            this.writer = null;
            if (buf.refCnt() > 0) {
                buf.release();
            }
        }
    }

    @Override
    public void reset() {
        if (committed.get()) {
            throw new IllegalStateException("Cannot reset response; already committed");
        }
        if (buffer != null) {
            buffer.clear();
        }
        headers.clear();
        status = HttpResponseStatus.OK;
        responseState = ResponseState.NONE;
        writer = null;
        outputStream = null;
    }

    @Override
    public void redirect(String location) {
        if (!activity.isResponded() && activity.hasTranslet()) {
            activity.getTranslet().redirect(location);
            return;
        }
        setStatus(HttpResponseStatus.FOUND.code());
        reservedRedirectLocation = UriUtils.makeAbsoluteUrl(activity, location);
    }

    @Override
    public RedirectTarget redirect(RedirectRule redirectRule) {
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
            activity.getNettyService().getSseEmitterRegistry().checkCapacity();
        }
    }

    @Override
    public ResponseStream openStream(@Nullable Long timeout) throws IOException {
        Assert.state(responseStream == null && !committed.get(), "Cannot open stream; response already committed");
        Assert.state(responseState == ResponseState.NONE,
                "Cannot open stream after getOutputStream() or getWriter() has been called");
        if (!committed.compareAndSet(false, true)) {
            throw new IllegalStateException("Cannot open stream; response already committed");
        }

        responseState = ResponseState.STREAM;

        HttpResponse response = new DefaultHttpResponse(request.protocolVersion(), status);
        response.headers().set(headers);
        if (contentType != null && !response.headers().contains(HttpHeaderNames.CONTENT_TYPE)) {
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, getContentType());
        }

        boolean http2 = isHttp2();
        boolean keepAlive = !http2 && isKeepAlive();
        if (!http2) {
            HttpUtil.setTransferEncodingChunked(response, true);
            if (keepAlive) {
                HttpUtil.setKeepAlive(response, true);
            } else {
                response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            }
        }

        // Switch the connection idle policy to writer-idle based detection while streaming,
        // so that a client that sends nothing after the request is not disconnected
        NettyIdleStateHandler idleStateHandler = NettyIdleStateHandler.find(ctx.channel());
        if (idleStateHandler != null) {
            idleStateHandler.streamOpened();
        }

        NettyResponseStream stream = new NettyResponseStream(ctx, http2, keepAlive, idleStateHandler);
        ChannelFuture headerFuture = ctx.writeAndFlush(response);
        headerFuture.addListener(future -> {
            if (!future.isSuccess()) {
                stream.handleWriteFailure(future.cause());
            }
        });
        ctx.channel().closeFuture().addListener(future -> stream.handleClose());
        if (timeout == null) {
            timeout = activity.getNettyService().getSseEmitterRegistry().getDefaultTimeout();
        }
        if (timeout != null && timeout > 0L) {
            stream.scheduleTimeout(timeout);
        }
        activity.getNettyService().registerResponseStream(stream);
        this.responseStream = stream;
        return stream;
    }

    @Override
    public void onStreamInitialized(StreamingResponder responder) {
        if (responder instanceof SseEmitter emitter) {
            activity.getNettyService().getSseEmitterRegistry().register(emitter);
        }
    }

    /**
     * Sets the reserved redirect location header to be applied when the response is committed.
     * @param reservedRedirectLocation the redirect URL or path
     */
    public void setReservedRedirectLocation(String reservedRedirectLocation) {
        this.reservedRedirectLocation = reservedRedirectLocation;
    }

    @Override
    public int getStatus() {
        return status.code();
    }

    @Override
    public void setStatus(int status) {
        this.status = HttpResponseStatus.valueOf(status);
    }

    private enum ResponseState {
        NONE,
        STREAM,
        WRITER
    }

    private static final class NettyResponseStream implements ResponseStream {

        private final ChannelHandlerContext ctx;

        private final boolean http2;

        private final boolean keepAlive;

        private final AtomicBoolean open = new AtomicBoolean(true);

        private final AtomicBoolean closeNotified = new AtomicBoolean(false);

        private final List<Runnable> closeCallbacks = new CopyOnWriteArrayList<>();

        private final List<Runnable> timeoutCallbacks = new CopyOnWriteArrayList<>();

        private final List<Consumer<Throwable>> errorCallbacks = new CopyOnWriteArrayList<>();

        private final NettyIdleStateHandler idleStateHandler;

        private volatile ScheduledFuture<?> timeoutFuture;

        private NettyResponseStream(
                @NonNull ChannelHandlerContext ctx, boolean http2, boolean keepAlive,
                @Nullable NettyIdleStateHandler idleStateHandler) {
            this.ctx = ctx;
            this.http2 = http2;
            this.keepAlive = keepAlive;
            this.idleStateHandler = idleStateHandler;
        }

        private void scheduleTimeout(long timeoutMillis) {
            this.timeoutFuture = ctx.executor().schedule(
                    this::handleTimeout, timeoutMillis, TimeUnit.MILLISECONDS);
        }

        private void cancelTimeout() {
            ScheduledFuture<?> future = this.timeoutFuture;
            if (future != null) {
                future.cancel(false);
            }
        }

        @Override
        public void write(byte[] data) throws IOException {
            if (data == null || data.length == 0) {
                return;
            }
            if (!open.get() || !ctx.channel().isActive()) {
                throw new IOException("Response stream is closed");
            }
            ByteBuf buf = ctx.alloc().buffer(data.length);
            buf.writeBytes(data);
            ChannelFuture future = ctx.writeAndFlush(new DefaultHttpContent(buf));
            future.addListener(f -> {
                if (!f.isSuccess()) {
                    handleWriteFailure(f.cause());
                }
            });
        }

        @Override
        public void flush() throws IOException {
            if (!open.get() || !ctx.channel().isActive()) {
                throw new IOException("Response stream is closed");
            }
            ctx.flush();
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                cancelTimeout();
                ChannelFuture future = ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT);
                if (!http2 && !keepAlive) {
                    future.addListener(ChannelFutureListener.CLOSE);
                }
                fireClose();
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                cancelTimeout();
                fireError(cause);
                ctx.close();
                fireClose();
            }
        }

        @Override
        public boolean isOpen() {
            return open.get() && ctx.channel().isActive();
        }

        @Override
        public void onClose(Runnable callback) {
            if (callback != null) {
                closeCallbacks.add(callback);
            }
        }

        @Override
        public void onTimeout(Runnable callback) {
            if (callback != null) {
                timeoutCallbacks.add(callback);
            }
        }

        @Override
        public void onError(Consumer<Throwable> callback) {
            if (callback != null) {
                errorCallbacks.add(callback);
            }
        }

        private void handleTimeout() {
            for (Runnable callback : timeoutCallbacks) {
                callback.run();
            }
            complete();
        }

        private void handleWriteFailure(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                cancelTimeout();
                fireError(cause);
                ctx.close();
                fireClose();
            }
        }

        private void handleClose() {
            open.set(false);
            cancelTimeout();
            fireClose();
        }

        private void fireError(Throwable cause) {
            if (cause != null) {
                for (Consumer<Throwable> callback : errorCallbacks) {
                    callback.accept(cause);
                }
            }
        }

        private void fireClose() {
            if (closeNotified.compareAndSet(false, true)) {
                if (idleStateHandler != null) {
                    idleStateHandler.streamClosed();
                }
                for (Runnable callback : closeCallbacks) {
                    callback.run();
                }
            }
        }

    }

}
