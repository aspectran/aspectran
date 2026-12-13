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
package com.aspectran.undertow.server.session;

import com.aspectran.core.component.session.DefaultSessionManager;
import com.aspectran.core.component.session.ManagedSession;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.session.Session;
import io.undertow.server.session.SessionConfig;
import io.undertow.server.session.SessionReference;
import io.undertow.server.session.SessionReferenceConfig;
import io.undertow.servlet.spec.HttpSessionImpl;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test case for {@link TowSessionManager} and {@link TowSession} with {@link SessionReference}.
 */
class TowSessionManagerTest {

    private TowSessionManager towSessionManager;

    private ServletContext servletContext;

    @BeforeEach
    void setUp() throws Exception {
        towSessionManager = new TowSessionManager();
        towSessionManager.setDeploymentName("test");
        towSessionManager.initialize();
        towSessionManager.start();

        servletContext = (ServletContext) Proxy.newProxyInstance(
                ServletContext.class.getClassLoader(),
                new Class<?>[] { ServletContext.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "MockServletContext";
                    default -> null;
                });
    }

    @AfterEach
    void tearDown() throws Exception {
        if (towSessionManager != null) {
            towSessionManager.stop();
        }
    }

    @Test
    void testSessionReferenceAccessOutsideRequestScope() {
        String sessionId = towSessionManager.createSessionId();
        var managedSession = towSessionManager.getSessionManager()
                .createSession(sessionId);
        // Simulate end of initial HTTP request that created the session
        managedSession.complete();

        TowSession towSession = towSessionManager.getSession(sessionId);
        assertNotNull(towSession);

        SessionReference reference = towSession.getReference();
        assertNotNull(reference);
        assertFalse(reference instanceof Session, "SessionReference should not implement Session directly");
        assertEquals(sessionId, reference.getId());
        assertSame(towSessionManager, reference.getSessionManager());
        assertEquals(reference, towSession.getReference());

        // Access via SessionReferenceConfig with null exchange
        SessionConfig refConfig = new SessionReferenceConfig(reference);
        TowSession accessed = towSessionManager.getSession(null, refConfig);
        assertNotNull(accessed);
        accessed.setAttribute("directKey", "directValue");
        accessed.requestDone(null);

        // Access via Servlet 6.1 HttpSession.Accessor
        HttpSession httpSession = HttpSessionImpl.forSession(towSession, servletContext, false);
        HttpSession.Accessor accessor = httpSession.getAccessor();
        assertNotNull(accessor);

        AtomicReference<Object> readValue = new AtomicReference<>();
        accessor.access(session -> {
            assertEquals("directValue", session.getAttribute("directKey"));
            session.setAttribute("accessorKey", "accessorValue");
            readValue.set(session.getAttribute("accessorKey"));
        });
        assertEquals("accessorValue", readValue.get());

        // Verify attribute persisted and session is still valid
        TowSession reloaded = towSessionManager.getSession(sessionId);
        assertNotNull(reloaded);
        assertEquals("accessorValue", reloaded.getAttribute("accessorKey"));
        assertFalse(reloaded.isInvalid());

        // Invalidate session and verify subsequent access throws IllegalStateException
        reloaded.invalidate(null);
        assertTrue(reloaded.isInvalid());
        assertNull(towSessionManager.getSession(null, refConfig));
        assertThrows(IllegalStateException.class, () -> accessor.access(session -> {}));
    }

    @Test
    void testActiveSessionCachingAndIdempotentRequestDone() {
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

        // Request 1: create session and verify repeated getSession returns same instance
        HttpServerExchange exchange1 = new HttpServerExchange(null);
        TowSession created = towSessionManager.createSession(exchange1, simpleConfig);
        assertNotNull(created);
        assertSame(created, towSessionManager.getSession(exchange1, simpleConfig));
        created.setAttribute("k1", "v1");

        // Duplicate requestDone calls should be idempotent
        created.requestDone(exchange1);
        created.requestDone(exchange1);

        // Request 2: retrieve existing session via SessionReferenceConfig with exchange
        HttpServerExchange exchange2 = new HttpServerExchange(null);
        SessionConfig refConfig = new SessionReferenceConfig(created.getReference());
        TowSession first = towSessionManager.getSession(exchange2, refConfig);
        TowSession second = towSessionManager.getSession(exchange2, refConfig);
        assertNotNull(first);
        assertSame(first, second);
        assertEquals("v1", second.getAttribute("k1"));

        // Invalidate in-request and create a new session in the same exchange
        first.invalidate(exchange2);
        assertTrue(first.isInvalid());
        TowSession recreated = towSessionManager.createSession(exchange2, simpleConfig);
        assertNotNull(recreated);
        assertSame(recreated, towSessionManager.getSession(exchange2, simpleConfig));
        recreated.requestDone(exchange2);
    }

    @Test
    void testCompleteActiveSessionPreventsReaccess() throws Exception {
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

        HttpServerExchange exchange1 = new HttpServerExchange(null);
        TowSession created = towSessionManager.createSession(exchange1, simpleConfig);
        String sessionId = created.getId();
        created.requestDone(exchange1);

        // Request 2 simulates a streaming request that accesses the session and completes it early
        HttpServerExchange exchange2 = new HttpServerExchange(null);
        TowSession streamingSession = towSessionManager.getSession(exchange2, simpleConfig);
        assertNotNull(streamingSession);

        DefaultSessionManager coreSessionManager = (DefaultSessionManager) towSessionManager.getSessionManager();
        ManagedSession managed = coreSessionManager.getSession(sessionId);
        assertNotNull(managed);
        assertTrue(managed.toString().contains("requests=1"), "Expected requests=1 while active: " + managed);

        towSessionManager.completeActiveSession(exchange2);
        assertTrue(managed.toString().contains("requests=0"), "Expected requests=0 after completeActiveSession: " + managed);

        // Subsequent getSession on the same exchange must not re-access the session
        assertNull(towSessionManager.getSession(exchange2, simpleConfig));
        assertTrue(managed.toString().contains("requests=0"), "Expected requests=0 without re-access: " + managed);

        // Subsequent requestDone on the cached TowSession reference must remain idempotent
        streamingSession.requestDone(exchange2);
        assertTrue(managed.toString().contains("requests=0"), "Expected requests=0 after duplicate requestDone: " + managed);
    }

}
