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
package com.aspectran.netty.server.handler;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Connection-level idle state handler for HTTP/1.1 and HTTP/2 connections
 * that is aware of long-lived streaming responses (such as Server-Sent Events).
 *
 * <p>This handler is registered once per connection (on the socket channel pipeline)
 * and closes the connection according to the following policy:</p>
 * <ul>
 *   <li><b>No active streaming response</b>: the connection is closed when no inbound
 *       data has been read within the idle timeout ({@link IdleState#READER_IDLE}).
 *       This is the classic keep-alive idle timeout behavior.</li>
 *   <li><b>One or more active streaming responses</b>: reader idle events are ignored,
 *       because a streaming client (e.g. {@code EventSource}) typically sends nothing after
 *       the initial request. Instead, the connection is closed when no outbound data has been
 *       written within the idle timeout ({@link IdleState#WRITER_IDLE}). Therefore, as long as
 *       the application sends events or heartbeat frames more frequently than the idle timeout,
 *       the connection is kept open, while dead or stalled connections are still reclaimed.</li>
 * </ul>
 *
 * <p>For HTTP/2, the handler resides on the parent (connection) channel and is shared by all
 * stream channels, so the number of active streaming responses is counted across all streams
 * of the connection. The connection is closed through {@link Channel#close()} so that the
 * HTTP/2 codec can emit a {@code GOAWAY} frame before closing.</p>
 *
 * <p>Output observation is enabled, so a connection is not considered writer-idle while
 * pending outbound data is still being drained to a slow client.</p>
 *
 * <p>The streaming response counter is only modified on the channel's event loop, which
 * guarantees that state transitions are ordered with respect to idle checks.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public class NettyIdleStateHandler extends IdleStateHandler {

    private static final Logger logger = LoggerFactory.getLogger(NettyIdleStateHandler.class);

    private volatile ChannelHandlerContext context;

    /** The number of active streaming responses; mutated only on the event loop */
    private volatile int activeStreams;

    /**
     * Creates a new {@code NettyIdleStateHandler}.
     * @param idleTimeout the idle timeout in milliseconds; must be greater than zero
     */
    public NettyIdleStateHandler(long idleTimeout) {
        super(true, idleTimeout, idleTimeout, 0, TimeUnit.MILLISECONDS);
        if (idleTimeout <= 0) {
            throw new IllegalArgumentException("idleTimeout must be greater than zero");
        }
    }

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) throws Exception {
        this.context = ctx;
        super.handlerAdded(ctx);
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        super.handlerRemoved(ctx);
        this.context = null;
    }

    /**
     * Returns the number of streaming responses currently active on this connection.
     * @return the number of active streaming responses
     */
    public int getActiveStreamCount() {
        return activeStreams;
    }

    /**
     * Notifies this handler that a streaming response has been opened on this connection.
     * <p>While at least one streaming response is active, the connection is closed only
     * when no outbound data has been written within the idle timeout.</p>
     * <p>This method may be called from any thread.</p>
     */
    @SuppressWarnings("NonAtomicOperationOnVolatileField")
    public void streamOpened() {
        runOnEventLoop(() -> {
            if (activeStreams++ == 0) {
                // Start measuring writer idleness from the moment streaming begins
                resetWriteTimeout();
            }
        });
    }

    /**
     * Notifies this handler that a streaming response has been closed on this connection.
     * <p>When the last streaming response is closed, the reader idle timeout is reset so that
     * the keep-alive idle period starts from the end of the stream rather than from the time
     * the last request was received.</p>
     * <p>This method may be called from any thread. Each call must correspond to exactly
     * one preceding {@link #streamOpened()} call.</p>
     */
    @SuppressWarnings("NonAtomicOperationOnVolatileField")
    public void streamClosed() {
        runOnEventLoop(() -> {
            if (activeStreams > 0) {
                if (--activeStreams == 0) {
                    resetReadTimeout();
                }
            }
        });
    }

    private void runOnEventLoop(Runnable task) {
        ChannelHandlerContext ctx = this.context;
        if (ctx == null) {
            return;
        }
        if (ctx.executor().inEventLoop()) {
            task.run();
        } else {
            try {
                ctx.executor().execute(task);
            } catch (RejectedExecutionException e) {
                // The event loop is shutting down; the connection is going away anyway
                if (logger.isTraceEnabled()) {
                    logger.trace("Event loop rejected idle state update for {}", ctx.channel(), e);
                }
            }
        }
    }

    @Override
    protected void channelIdle(@NonNull ChannelHandlerContext ctx, @NonNull IdleStateEvent evt) throws Exception {
        boolean streaming = (activeStreams > 0);
        IdleState state = evt.state();
        if ((state == IdleState.READER_IDLE && !streaming) ||
                (state == IdleState.WRITER_IDLE && streaming) ||
                state == IdleState.ALL_IDLE) {
            if (logger.isDebugEnabled()) {
                if (streaming) {
                    logger.debug("Closing idle streaming connection (no outbound data within {} ms): {}",
                            getWriterIdleTimeInMillis(), ctx.channel());
                } else {
                    logger.debug("Closing idle HTTP connection (no inbound data within {} ms): {}",
                            getReaderIdleTimeInMillis(), ctx.channel());
                }
            }
            // Close from the tail of the pipeline so that protocol handlers placed after
            // this handler (e.g. the HTTP/2 codec sending GOAWAY) can take part in closing
            ctx.channel().close();
        }
        // Idle state events are consumed here and not propagated further
    }

    /**
     * Finds the {@code NettyIdleStateHandler} responsible for the connection of the given channel.
     * <p>For HTTP/1.1 the handler is located in the channel's own pipeline. For HTTP/2 stream
     * channels, the handler is located in the parent (connection) channel's pipeline.</p>
     * @param channel the channel (connection channel or HTTP/2 stream channel)
     * @return the idle state handler, or {@code null} if idle timeout is not configured
     */
    @Nullable
    public static NettyIdleStateHandler find(@Nullable Channel channel) {
        Channel ch = channel;
        while (ch != null) {
            NettyIdleStateHandler handler = ch.pipeline().get(NettyIdleStateHandler.class);
            if (handler != null) {
                return handler;
            }
            ch = ch.parent();
        }
        return null;
    }

}
