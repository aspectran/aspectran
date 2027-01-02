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
package com.aspectran.netty.server.websocket;

import com.aspectran.netty.server.handler.logging.ChannelLoggingGroupHelper;
import com.aspectran.utils.logging.LoggingGroupHelper;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases verifying {@link NettyWebSocketHandler} cleans up {@link LoggingGroupHelper}
 * even when no channel logging group is assigned.
 *
 * <p>Created: 2027-01-02</p>
 */
class NettyWebSocketLoggingGroupTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testNullGroupClearsThreadLocalSetByListenerInline() {
        EmbeddedChannel channel = new EmbeddedChannel();
        DefaultNettyWebSocketSession session = new DefaultNettyWebSocketSession(
                channel, "/ws", "/ws", new DefaultHttpHeaders(), null, null, null);

        NettyWebSocketListener leakingListener = new AbstractNettyWebSocketEndpoint() {
            @Override
            public void onMessage(NettyWebSocketSession s, String text) {
                LoggingGroupHelper.set("leaked-group");
            }
        };

        channel.pipeline().addLast(new NettyWebSocketHandler(session, leakingListener, null, null));
        assertNull(ChannelLoggingGroupHelper.get(channel));

        LoggingGroupHelper.set("stale-group");
        channel.writeInbound(new TextWebSocketFrame("hello"));
        assertNull(LoggingGroupHelper.get());
        channel.finishAndReleaseAll();
    }

    @Test
    void testNullGroupClearsThreadLocalSetByListenerOnExecutor() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            EmbeddedChannel channel = new EmbeddedChannel();
            DefaultNettyWebSocketSession session = new DefaultNettyWebSocketSession(
                    channel, "/ws", "/ws", new DefaultHttpHeaders(), null, null, null);

            CountDownLatch processedLatch = new CountDownLatch(1);
            NettyWebSocketListener leakingListener = new AbstractNettyWebSocketEndpoint() {
                @Override
                public void onMessage(NettyWebSocketSession s, String text) {
                    LoggingGroupHelper.set("leaked-group");
                    processedLatch.countDown();
                }
            };

            channel.pipeline().addLast(new NettyWebSocketHandler(session, leakingListener, executor, null));
            channel.writeInbound(new TextWebSocketFrame("hello"));
            assertTrue(processedLatch.await(5, TimeUnit.SECONDS));

            AtomicReference<String> workerThreadGroup = new AtomicReference<>("unset");
            executor.submit(() -> workerThreadGroup.set(LoggingGroupHelper.get())).get(5, TimeUnit.SECONDS);
            assertNull(workerThreadGroup.get());
            channel.finishAndReleaseAll();
        } finally {
            executor.shutdownNow();
        }
    }

}
