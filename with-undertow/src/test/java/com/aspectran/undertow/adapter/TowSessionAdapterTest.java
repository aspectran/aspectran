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

import com.aspectran.undertow.server.session.TowSessionManager;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.session.Session;
import io.undertow.server.session.SessionConfig;
import io.undertow.server.session.SessionManager;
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
 * Tests for {@link TowSessionAdapter}.
 */
class TowSessionAdapterTest {

    private TowSessionManager towSessionManager;

    @BeforeEach
    void setUp() throws Exception {
        towSessionManager = new TowSessionManager();
        towSessionManager.setDeploymentName("test");
        towSessionManager.initialize();
        towSessionManager.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (towSessionManager != null) {
            towSessionManager.stop();
        }
    }

    @Test
    void testGetAdapteeDoesNotCreateSessionImplicitly() {
        SessionConfig simpleConfig = new SessionConfig() {
            private String currentId;

            @Override
            public void setSessionId(HttpServerExchange exchange, String sessionId) {
                this.currentId = sessionId;
            }

            @Override
            public void clearSession(HttpServerExchange exchange, String sessionId) {
                this.currentId = null;
            }

            @Override
            public String findSessionId(HttpServerExchange exchange) {
                return currentId;
            }

            @Override
            public SessionCookieSource sessionCookieSource(HttpServerExchange exchange) {
                return SessionCookieSource.NONE;
            }

            @Override
            public String rewriteUrl(String originalUrl, String sessionId) {
                return originalUrl;
            }
        };

        HttpServerExchange exchange = new HttpServerExchange(null);
        exchange.putAttachment(SessionManager.ATTACHMENT_KEY, towSessionManager);
        exchange.putAttachment(SessionConfig.ATTACHMENT_KEY, simpleConfig);

        TowSessionAdapter adapter = new TowSessionAdapter(exchange);

        assertNull(adapter.getAdaptee());
        assertNull(adapter.getAdaptee(false));
        assertFalse(adapter.isValid());
        assertEquals(0, towSessionManager.getSessionManager().getStatistics().getNumberOfActives());

        Session created = adapter.getAdaptee(true);
        assertNotNull(created);
        assertTrue(adapter.isValid());
        assertEquals(1, towSessionManager.getSessionManager().getStatistics().getNumberOfActives());
        assertSame(created, adapter.getAdaptee());
        assertSame(created, adapter.getAdaptee(false));

        adapter.invalidate();
    }

}
