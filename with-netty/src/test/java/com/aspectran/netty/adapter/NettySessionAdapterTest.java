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

import com.aspectran.core.component.session.DefaultSessionManager;
import com.aspectran.core.component.session.Session;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.builder.HybridActivityContextBuilder;
import com.aspectran.netty.activity.NettyActivity;
import com.aspectran.netty.server.session.NettySessionConfig;
import com.aspectran.netty.service.AbstractNettyService;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link NettySessionAdapter}.
 */
class NettySessionAdapterTest {

    private HybridActivityContextBuilder contextBuilder;
    private DefaultSessionManager sessionManager;

    @BeforeEach
    void setUp() throws Exception {
        contextBuilder = new HybridActivityContextBuilder();
        ActivityContext context = contextBuilder.build();

        sessionManager = new DefaultSessionManager();
        sessionManager.initialize();

        testService = new TestNettyService(context);
        testService.setSessionManager(sessionManager);
        testService.setSessionConfig(new NettySessionConfig());
    }

    private TestNettyService testService;

    @AfterEach
    void tearDown() throws Exception {
        if (sessionManager != null) {
            sessionManager.destroy();
        }
        if (contextBuilder != null) {
            contextBuilder.destroy();
        }
    }

    @Test
    void testGetAdapteeDoesNotCreateSessionImplicitly() {
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
        NettyActivity activity = new NettyActivity(testService, null, request);
        NettySessionAdapter adapter = new NettySessionAdapter(null, request, null, activity);

        assertNull(adapter.getAdaptee());
        assertNull(adapter.getAdaptee(false));
        assertFalse(adapter.isValid());
        assertEquals(0, sessionManager.getStatistics().getNumberOfActives());

        Session created = adapter.getAdaptee(true);
        assertNotNull(created);
        assertTrue(adapter.isValid());
        assertEquals(1, sessionManager.getStatistics().getNumberOfActives());
        assertSame(created, adapter.getAdaptee());
        assertSame(created, adapter.getAdaptee(false));

        adapter.invalidate();
    }

    private static class TestNettyService extends AbstractNettyService {

        private final ActivityContext activityContext;

        TestNettyService(ActivityContext activityContext) {
            super(null, false);
            this.activityContext = activityContext;
        }

        @Override
        public ActivityContext getActivityContext() {
            return activityContext;
        }

        @Override
        public boolean service(ChannelHandlerContext ctx, FullHttpRequest request) {
            return false;
        }
    }

}
