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

import com.aspectran.core.activity.response.stream.AbstractResponseStream;
import com.aspectran.netty.server.handler.NettyIdleStateHandler;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.concurrent.ScheduledFuture;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * {@link com.aspectran.core.activity.response.stream.ResponseStream} implementation
 * backed by a Netty {@link ChannelHandlerContext}.
 *
 * <p>Created: 2026-12-13</p>
 */
final class NettyResponseStream extends AbstractResponseStream {

    private final ChannelHandlerContext ctx;

    private final boolean http2;

    private final boolean keepAlive;

    private final NettyIdleStateHandler idleStateHandler;

    private volatile ScheduledFuture<?> timeoutFuture;

    NettyResponseStream(
            @NonNull ChannelHandlerContext ctx, boolean http2, boolean keepAlive,
            @Nullable NettyIdleStateHandler idleStateHandler) {
        this.ctx = ctx;
        this.http2 = http2;
        this.keepAlive = keepAlive;
        this.idleStateHandler = idleStateHandler;
    }

    void start(@NonNull ChannelFuture headerFuture, @Nullable Long timeout) {
        headerFuture.addListener(future -> {
            if (!future.isSuccess()) {
                completeWithError(future.cause());
            }
        });
        ctx.channel().closeFuture().addListener(future -> handleClose());
        if (timeout != null && timeout > 0L) {
            scheduleTimeout(timeout);
        }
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
        if (!isOpen()) {
            throw new IOException("Response stream is closed");
        }
        ByteBuf buf = ctx.alloc().buffer(data.length);
        buf.writeBytes(data);
        ChannelFuture future = ctx.writeAndFlush(new DefaultHttpContent(buf));
        future.addListener(f -> {
            if (!f.isSuccess()) {
                completeWithError(f.cause());
            }
        });
    }

    @Override
    public void flush() throws IOException {
        if (!isOpen()) {
            throw new IOException("Response stream is closed");
        }
        ctx.flush();
    }

    @Override
    public void complete() {
        if (tryClose()) {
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
        if (tryClose()) {
            cancelTimeout();
            fireError(cause);
            ctx.close();
            fireClose();
        }
    }

    @Override
    public boolean isOpen() {
        return super.isOpen() && ctx.channel().isActive();
    }

    private void handleClose() {
        markClosed();
        cancelTimeout();
        fireClose();
    }

    @Override
    protected void onBeforeClose() {
        if (idleStateHandler != null) {
            idleStateHandler.streamClosed();
        }
    }

}
