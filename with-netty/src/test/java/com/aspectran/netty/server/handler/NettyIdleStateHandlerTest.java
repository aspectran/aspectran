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

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.util.ReferenceCountUtil;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link NettyIdleStateHandler}.
 */
class NettyIdleStateHandlerTest {

    private static final long IDLE_TIMEOUT = 1000L;

    private static EmbeddedChannel newChannel(NettyIdleStateHandler handler, AtomicBoolean eventPropagated) {
        EmbeddedChannel channel = new EmbeddedChannel();
        channel.freezeTime();
        channel.pipeline().addLast(NettyChannelInitializer.IDLE_STATE_HANDLER_NAME, handler);
        channel.pipeline().addLast(new ChannelInboundHandlerAdapter() {
            @Override
            public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
                if (evt instanceof IdleStateEvent) {
                    eventPropagated.set(true);
                }
                super.userEventTriggered(ctx, evt);
            }
        });
        return channel;
    }

    private static void advance(EmbeddedChannel channel, long millis) {
        channel.advanceTimeBy(millis, TimeUnit.MILLISECONDS);
        channel.runPendingTasks();
        channel.runScheduledPendingTasks();
    }

    private static void writeHeartbeat(EmbeddedChannel channel) {
        channel.writeAndFlush(Unpooled.wrappedBuffer(new byte[] {':', '\n', '\n'}));
        Object msg;
        while ((msg = channel.readOutbound()) != null) {
            ReferenceCountUtil.release(msg);
        }
    }

    private static void readRequest(EmbeddedChannel channel) {
        channel.writeInbound(Unpooled.wrappedBuffer(new byte[] {'x'}));
        Object msg;
        while ((msg = channel.readInbound()) != null) {
            ReferenceCountUtil.release(msg);
        }
    }

    @Test
    void closesOnReaderIdleWithoutStreaming() {
        AtomicBoolean propagated = new AtomicBoolean();
        NettyIdleStateHandler handler = new NettyIdleStateHandler(IDLE_TIMEOUT);
        EmbeddedChannel channel = newChannel(handler, propagated);

        advance(channel, IDLE_TIMEOUT / 2);
        assertTrue(channel.isOpen());

        // Inbound data resets the reader idle timer
        readRequest(channel);
        advance(channel, IDLE_TIMEOUT / 2 + 100);
        assertTrue(channel.isOpen());

        // Outbound data alone must not keep a non-streaming connection open
        writeHeartbeat(channel);
        advance(channel, IDLE_TIMEOUT / 2 + 100);
        assertFalse(channel.isOpen());
        assertFalse(propagated.get(), "Idle state events must be consumed by the handler");
    }

    @Test
    void keepsStreamingConnectionOpenWhileWriting() {
        AtomicBoolean propagated = new AtomicBoolean();
        NettyIdleStateHandler handler = new NettyIdleStateHandler(IDLE_TIMEOUT);
        EmbeddedChannel channel = newChannel(handler, propagated);

        handler.streamOpened();
        channel.runPendingTasks();
        assertEquals(1, handler.getActiveStreamCount());

        // No inbound data at all, but heartbeats are written more often than the idle timeout
        for (int i = 0; i < 10; i++) {
            advance(channel, IDLE_TIMEOUT / 2);
            writeHeartbeat(channel);
            assertTrue(channel.isOpen(), "Streaming connection must not be closed by reader idle");
        }

        // Heartbeats stop: the connection must be closed by writer idle detection
        advance(channel, IDLE_TIMEOUT + 100);
        assertFalse(channel.isOpen());
        assertFalse(propagated.get());
    }

    @Test
    void restoresReaderIdlePolicyAfterStreamClosed() {
        AtomicBoolean propagated = new AtomicBoolean();
        NettyIdleStateHandler handler = new NettyIdleStateHandler(IDLE_TIMEOUT);
        EmbeddedChannel channel = newChannel(handler, propagated);

        handler.streamOpened();
        channel.runPendingTasks();
        for (int i = 0; i < 6; i++) {
            advance(channel, IDLE_TIMEOUT / 2);
            writeHeartbeat(channel);
        }
        assertTrue(channel.isOpen());

        // The stream completes on a keep-alive connection
        handler.streamClosed();
        channel.runPendingTasks();
        assertEquals(0, handler.getActiveStreamCount());

        // The keep-alive idle period must start from the end of the stream
        advance(channel, IDLE_TIMEOUT / 2);
        assertTrue(channel.isOpen(), "Connection must not be closed right after the stream ends");

        advance(channel, IDLE_TIMEOUT / 2 + 100);
        assertFalse(channel.isOpen());
    }

    @Test
    void countsMultipleStreams() {
        AtomicBoolean propagated = new AtomicBoolean();
        NettyIdleStateHandler handler = new NettyIdleStateHandler(IDLE_TIMEOUT);
        EmbeddedChannel channel = newChannel(handler, propagated);

        handler.streamOpened();
        handler.streamOpened();
        channel.runPendingTasks();
        assertEquals(2, handler.getActiveStreamCount());

        handler.streamClosed();
        channel.runPendingTasks();
        assertEquals(1, handler.getActiveStreamCount());

        // Still streaming: reader idle is ignored
        for (int i = 0; i < 4; i++) {
            advance(channel, IDLE_TIMEOUT / 2);
            writeHeartbeat(channel);
        }
        assertTrue(channel.isOpen());

        handler.streamClosed();
        handler.streamClosed(); // unbalanced call must not drive the counter negative
        channel.runPendingTasks();
        assertEquals(0, handler.getActiveStreamCount());
        channel.finishAndReleaseAll();
    }

    @Test
    void findsHandlerInParentChannel() {
        NettyIdleStateHandler handler = new NettyIdleStateHandler(IDLE_TIMEOUT);
        EmbeddedChannel parent = new EmbeddedChannel();
        parent.pipeline().addLast(NettyChannelInitializer.IDLE_STATE_HANDLER_NAME, handler);
        EmbeddedChannel child = new EmbeddedChannel(parent, parent.id(), true, false);

        assertSame(handler, NettyIdleStateHandler.find(parent));
        assertSame(handler, NettyIdleStateHandler.find(child));
        assertNull(NettyIdleStateHandler.find(new EmbeddedChannel()));
        assertNull(NettyIdleStateHandler.find(null));

        child.finishAndReleaseAll();
        parent.finishAndReleaseAll();
    }

}
