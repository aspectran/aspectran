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
package com.aspectran.web.websocket.jsr356;

import com.aspectran.utils.logging.LoggingGroupHelper;
import jakarta.websocket.CloseReason;
import jakarta.websocket.MessageHandler;
import jakarta.websocket.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test cases verifying {@link LoggingGroupHelper} scoping and leak prevention
 * in {@link AbstractEndpoint}.
 *
 * <p>Created: 2027-01-02</p>
 */
class AbstractEndpointLoggingGroupTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testLifecycleCallbacksScopeAndRestoreLoggingGroup() throws Exception {
        AtomicReference<String> seenInOpen = new AtomicReference<>();
        AtomicReference<String> seenInClose = new AtomicReference<>();
        AtomicReference<String> seenInError = new AtomicReference<>();

        AbstractEndpoint endpoint = new AbstractEndpoint("chat") {
            @Override
            protected void registerMessageHandlers(Session session) {
                seenInOpen.set(LoggingGroupHelper.get());
            }

            @Override
            protected void removeSession(Session session) {
                if (seenInClose.get() == null) {
                    seenInClose.set(LoggingGroupHelper.get());
                } else {
                    seenInError.set(LoggingGroupHelper.get());
                }
            }
        };

        Session session = createMockSession();

        endpoint.doOnOpen(session);
        assertEquals("chat", seenInOpen.get());
        assertNull(LoggingGroupHelper.get());

        endpoint.doOnClose(session, new CloseReason(CloseReason.CloseCodes.NORMAL_CLOSURE, "done"));
        assertEquals("chat", seenInClose.get());
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("outer");
        endpoint.doOnError(session, new RuntimeException("boom"));
        assertEquals("chat", seenInError.get());
        assertEquals("outer", LoggingGroupHelper.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testAddMessageHandlerScopesAndRestoresLoggingGroup() throws Exception {
        AtomicReference<MessageHandler.Whole<String>> registeredWhole = new AtomicReference<>();
        AtomicReference<MessageHandler.Partial<String>> registeredPartial = new AtomicReference<>();
        AtomicReference<String> seenInWhole = new AtomicReference<>();
        AtomicReference<String> seenInPartial = new AtomicReference<>();

        AbstractEndpoint endpoint = new AbstractEndpoint("chat") {
            @Override
            protected void registerMessageHandlers(Session session) {
                addMessageHandler(session, String.class, msg ->
                        seenInWhole.set(LoggingGroupHelper.get()));
                addMessageHandler(session, String.class, (msg, last) ->
                        seenInPartial.set(LoggingGroupHelper.get()));
            }

            @Override
            protected void removeSession(Session session) {
            }
        };

        Session session = (Session) Proxy.newProxyInstance(
                Session.class.getClassLoader(),
                new Class<?>[] { Session.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> "session-1";
                    case "isOpen" -> false;
                    case "addMessageHandler" -> {
                        if (args.length == 2 && args[1] instanceof MessageHandler.Whole<?> whole) {
                            registeredWhole.set((MessageHandler.Whole<String>) whole);
                        } else if (args.length == 2 && args[1] instanceof MessageHandler.Partial<?> partial) {
                            registeredPartial.set((MessageHandler.Partial<String>) partial);
                        }
                        yield null;
                    }
                    default -> null;
                });

        endpoint.doOnOpen(session);
        assertNull(LoggingGroupHelper.get());

        registeredWhole.get().onMessage("hello");
        assertEquals("chat", seenInWhole.get());
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("outer");
        registeredPartial.get().onMessage("part", true);
        assertEquals("chat", seenInPartial.get());
        assertEquals("outer", LoggingGroupHelper.get());
    }

    @Test
    void testLoggingGroupRestoredWhenCallbackThrows() {
        AbstractEndpoint endpoint = new AbstractEndpoint("chat") {
            @Override
            protected void registerMessageHandlers(Session session) {
                throw new IllegalStateException("fail");
            }

            @Override
            protected void removeSession(Session session) {
            }
        };

        Session session = createMockSession();
        assertThrows(IllegalStateException.class, () -> endpoint.doOnOpen(session));
        assertNull(LoggingGroupHelper.get());
    }

    private Session createMockSession() {
        return (Session) Proxy.newProxyInstance(
                Session.class.getClassLoader(),
                new Class<?>[] { Session.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> "session-1";
                    case "isOpen" -> false;
                    default -> null;
                });
    }

}
