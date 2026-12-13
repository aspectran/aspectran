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

import com.aspectran.core.activity.Translet;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.component.session.DefaultSessionManager;
import com.aspectran.core.component.session.ManagedSession;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.SessionManagerConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.undertow.server.DefaultTowServer;
import com.aspectran.undertow.server.HttpListenerConfig;
import com.aspectran.undertow.server.handler.LightRequestHandlerFactory;
import com.aspectran.undertow.server.handler.ServletRequestHandlerFactory;
import com.aspectran.undertow.server.servlet.TowServlet;
import com.aspectran.undertow.server.servlet.TowServletContext;
import com.aspectran.web.servlet.WebActivityServlet;
import com.aspectran.web.sse.SseEmitter;
import io.undertow.servlet.api.ServletSessionConfig;
import jakarta.servlet.SessionTrackingMode;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests verifying that opening an SSE stream completes the initial
 * session transaction when the activity finishes on both Undertow native
 * ({@code LightRequestHandler}) and Undertow servlet ({@code WebActivityServlet}).
 */
class TowSseSessionTest {

    @Test
    void testNativeUndertowSseCompletesSessionImmediately() throws Exception {
        SessionSseController.reset();
        EmbeddedAspectran aspectran = createAspectran();
        TowSessionManager towSessionManager = createTowSessionManager(aspectran);
        towSessionManager.initialize();

        LightRequestHandlerFactory handlerFactory = new LightRequestHandlerFactory();
        handlerFactory.setActivityContext(aspectran.getBean(SessionSseController.class).activityContext);
        handlerFactory.setSessionManager(towSessionManager);

        DefaultTowServer towServer = startServer(handlerFactory);
        try {
            verifySessionCompletedWhileStreamOpen(towServer.getActivePort(), towSessionManager, "/sse/stream");
            verifySessionCompletedWhileStreamOpen(towServer.getActivePort(), towSessionManager, "/sse/stream-async");
        } finally {
            towServer.stop();
            aspectran.destroy();
        }
    }

    @Test
    void testServletUndertowSseCompletesSessionImmediately() throws Exception {
        SessionSseController.reset();
        EmbeddedAspectran aspectran = createAspectran();
        TowSessionManager towSessionManager = createTowSessionManager(aspectran);

        ActivityContext activityContext = aspectran.getBean(SessionSseController.class).activityContext;
        TowServletContext servletContext = new TowServletContext();
        servletContext.setDeploymentName("root");
        servletContext.setContextPath("/");
        servletContext.setActivityContext(activityContext);
        servletContext.setSessionManager(towSessionManager);

        ServletSessionConfig sessionConfig = new ServletSessionConfig();
        sessionConfig.setSessionTrackingModes(Set.of(SessionTrackingMode.COOKIE));
        servletContext.setServletSessionConfig(sessionConfig);

        TowServlet webActivityServlet = new TowServlet("webActivityServlet", WebActivityServlet.class.getName());
        webActivityServlet.setMappings(new String[] { "/" });
        webActivityServlet.setLoadOnStartup(1);
        webActivityServlet.setAsyncSupported(true);
        servletContext.setServlets(new TowServlet[] { webActivityServlet });

        ServletRequestHandlerFactory handlerFactory = new ServletRequestHandlerFactory();
        handlerFactory.setActivityContext(activityContext);
        handlerFactory.setServletContexts(servletContext);

        DefaultTowServer towServer = startServer(handlerFactory);
        try {
            verifySessionCompletedWhileStreamOpen(towServer.getActivePort(), towSessionManager, "/sse/stream");
            verifySessionCompletedWhileStreamOpen(towServer.getActivePort(), towSessionManager, "/sse/stream-async");
        } finally {
            towServer.stop();
            aspectran.destroy();
        }
    }

    private void verifySessionCompletedWhileStreamOpen(
            int port,
            TowSessionManager towSessionManager,
            String streamPath) throws Exception {
        SessionSseController.reset();

        CookieManager cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest loginReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/session/login"))
                .GET()
                .build();
        HttpResponse<String> loginRes = client.send(loginReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, loginRes.statusCode());
        String sessionId = loginRes.body().trim();

        DefaultSessionManager coreSessionManager = (DefaultSessionManager) towSessionManager.getSessionManager();
        ManagedSession sessionAfterLogin = coreSessionManager.getSession(sessionId);
        assertNotNull(sessionAfterLogin);
        awaitRequestsZero(sessionAfterLogin, "Session should have 0 active requests after login");

        HttpRequest sseReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + streamPath))
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<InputStream> sseRes = client.send(sseReq, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, sseRes.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(sseRes.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:connected", reader.readLine());
            assertEquals("data:alice", reader.readLine());
            assertEquals("", reader.readLine());

            // Wait briefly for removeCurrentActivity() to finish after flushing initial headers/event
            assertTrue(SessionSseController.activityFinishedLatch.await(5, TimeUnit.SECONDS));
            awaitRequestsZero(sessionAfterLogin,
                    "Session must be completed while SSE stream is still open (" + streamPath + ")");

            // Regular request while SSE stream is open should increment to 1 and return to 0
            HttpRequest pingReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/session/ping"))
                    .GET()
                    .build();
            HttpResponse<String> pingRes = client.send(pingReq, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pingRes.statusCode());
            assertEquals("alice", pingRes.body().trim());
            awaitRequestsZero(sessionAfterLogin,
                    "Session should return to requests=0 after ping (" + streamPath + ")");

            // Now complete the SSE emitter and verify no double-complete or re-access occurs
            SseEmitter emitter = SessionSseController.lastEmitter.get();
            assertNotNull(emitter);
            emitter.send("bye");
            emitter.complete();

            assertEquals("data:bye", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
            assertTrue(SessionSseController.completedLatch.await(5, TimeUnit.SECONDS));
        }

        // Allow exchange completion listener to settle and confirm requests remains 0
        Thread.sleep(50);
        assertEquals(0L, sessionAfterLogin.getRequests(),
                () -> "Session requests must remain 0 after SSE closed (" + streamPath + "): " + sessionAfterLogin);
    }

    private void awaitRequestsZero(ManagedSession session, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (session.getRequests() > 0L && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(0L, session.getRequests(), () -> message + ": " + session);
    }

    private EmbeddedAspectran createAspectran() throws Exception {
        AspectranConfig config = new AspectranConfig();
        config.touchContextConfig().addBasePackage("com.aspectran.undertow.server.session");
        WebConfig webConfig = config.touchWebConfig();
        webConfig.setUriDecoding("utf-8");
        webConfig.touchAcceptableConfig().addIncludePattern("/**");
        return EmbeddedAspectran.run(config);
    }

    private TowSessionManager createTowSessionManager(EmbeddedAspectran aspectran) {
        TowSessionManager towSessionManager = new TowSessionManager();
        towSessionManager.setActivityContext(aspectran.getBean(SessionSseController.class).activityContext);
        towSessionManager.setDeploymentName("root");
        SessionManagerConfig smConfig = new SessionManagerConfig();
        smConfig.setMaxIdleSeconds(600);
        towSessionManager.setSessionManagerConfig(smConfig);
        return towSessionManager;
    }

    private DefaultTowServer startServer(com.aspectran.undertow.server.handler.RequestHandlerFactory handlerFactory)
            throws Exception {
        HttpListenerConfig listenerConfig = new HttpListenerConfig();
        listenerConfig.setHost("127.0.0.1");
        listenerConfig.setPort(0);

        DefaultTowServer towServer = new DefaultTowServer();
        towServer.setHttpListeners(new HttpListenerConfig[] { listenerConfig });
        towServer.setRequestHandlerFactory(handlerFactory);
        towServer.start();
        assertTrue(towServer.getActivePort() > 0);
        return towServer;
    }

    @Component
    @Bean
    public static class SessionSseController implements ActivityContextAware {

        ActivityContext activityContext;
        static volatile CountDownLatch activityFinishedLatch = new CountDownLatch(1);
        static volatile CountDownLatch completedLatch = new CountDownLatch(1);
        static final AtomicReference<SseEmitter> lastEmitter = new AtomicReference<>();

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        static void reset() {
            activityFinishedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            lastEmitter.set(null);
        }

        @RequestToGet("/session/login")
        @Transform(FormatType.TEXT)
        public String login(Translet translet) {
            translet.getSessionAdapter().setAttribute("user", "alice");
            return translet.getSessionAdapter().getId();
        }

        @RequestToGet("/session/ping")
        @Transform(FormatType.TEXT)
        public String ping(Translet translet) {
            return String.valueOf(translet.getSessionAdapter().<String>getAttribute("user"));
        }

        @RequestToGet("/sse/stream")
        public SseEmitter stream(Translet translet) throws IOException {
            return openStream(translet);
        }

        @RequestToGet(value = "/sse/stream-async", async = true)
        public SseEmitter streamAsync(Translet translet) throws IOException {
            return openStream(translet);
        }

        private SseEmitter openStream(Translet translet) throws IOException {
            String user = translet.getSessionAdapter().getAttribute("user");
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send(SseEmitter.event().name("connected").data(String.valueOf(user)));
            lastEmitter.set(emitter);
            activityFinishedLatch.countDown();
            return emitter;
        }

    }

}
