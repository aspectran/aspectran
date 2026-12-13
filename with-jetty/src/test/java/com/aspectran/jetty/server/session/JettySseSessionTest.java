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
package com.aspectran.jetty.server.session;

import com.aspectran.core.activity.Translet;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.jetty.server.JettyServer;
import com.aspectran.utils.FileCopyUtils;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.web.sse.SseEmitter;
import org.eclipse.jetty.ee11.servlet.SessionHandler;
import org.eclipse.jetty.server.NetworkConnector;
import org.eclipse.jetty.session.DefaultSessionCache;
import org.eclipse.jetty.session.ManagedSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.BufferedReader;
import java.io.File;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.aspectran.core.context.config.AspectranConfig.BASE_PATH_PROPERTY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests verifying that opening an SSE stream on Jetty completes
 * the initial session transaction via {@link JettySessionHandler} once the
 * activity finishes, rather than holding {@code requests > 0} until disconnect.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JettySseSessionTest {

    private final File baseDir = new File("./target/app-sse-session");

    private EmbeddedAspectran aspectran;

    private JettyServer jettyServer;

    private int port;

    @BeforeAll
    void ready() throws Exception {
        String basePath = baseDir.getCanonicalPath();
        System.setProperty(BASE_PATH_PROPERTY, basePath);
        FileCopyUtils.copyDirectory(ResourceUtils.getResourceAsFile("webroot"), new File(baseDir, "webroot"));

        File configFile = ResourceUtils.getResourceAsFile("config/aspectran-config.apon");
        AspectranConfig aspectranConfig = new AspectranConfig(configFile);
        aspectranConfig.touchContextConfig().setBasePath(basePath);

        aspectran = EmbeddedAspectran.run(aspectranConfig);
        jettyServer = aspectran.getBean("jetty.server");
        if (jettyServer.getConnectors()[0] instanceof NetworkConnector nc) {
            ((org.eclipse.jetty.server.ServerConnector) nc).setPort(0);
        }
        jettyServer.start();
        port = ((NetworkConnector) jettyServer.getConnectors()[0]).getLocalPort();
        assertTrue(port > 0);
    }

    @AfterAll
    void finish() throws Exception {
        if (jettyServer != null && jettyServer.isRunning()) {
            jettyServer.stop();
        }
        if (aspectran != null) {
            aspectran.destroy();
        }
    }

    @Test
    void testJettySseCompletesSessionImmediately() throws Exception {
        SessionHandler sessionHandler = jettyServer.getSessionHandler("/");
        assertInstanceOf(JettySessionHandler.class, sessionHandler);

        verifySessionCompletedWhileStreamOpen((JettySessionHandler) sessionHandler, "/sse-session/stream");
        verifySessionCompletedWhileStreamOpen((JettySessionHandler) sessionHandler, "/sse-session/stream-async");
    }

    private void verifySessionCompletedWhileStreamOpen(
            JettySessionHandler sessionHandler,
            String streamPath) throws Exception {
        SseSessionController controller = aspectran.getBean(SseSessionController.class);
        controller.reset();

        CookieManager cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest loginReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse-session/login"))
                .GET()
                .build();
        HttpResponse<String> loginRes = client.send(loginReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, loginRes.statusCode());
        String sessionId = loginRes.body().trim();

        ManagedSession managedSession = ((DefaultSessionCache) sessionHandler.getSessionCache()).doGet(sessionId);
        assertNotNull(managedSession);
        awaitRequestsZero(managedSession, "Session should have 0 active requests after login");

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

            assertTrue(controller.activityFinishedLatch.await(5, TimeUnit.SECONDS));
            awaitRequestsZero(managedSession,
                    "Session must be completed while SSE stream is still open (" + streamPath + ")");

            // Regular request while SSE stream is open should increment to 1 and return to 0
            HttpRequest pingReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/sse-session/ping"))
                    .GET()
                    .build();
            HttpResponse<String> pingRes = client.send(pingReq, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pingRes.statusCode());
            assertEquals("alice", pingRes.body().trim());
            awaitRequestsZero(managedSession,
                    "Session should return to 0 requests after ping (" + streamPath + ")");

            SseEmitter emitter = controller.lastEmitter.get();
            assertNotNull(emitter);
            emitter.send("bye");
            emitter.complete();

            assertEquals("data:bye", reader.readLine());
            assertEquals("", reader.readLine());
            assertEquals(null, reader.readLine());
            assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
        }

        // Allow Jetty HttpStream completion callbacks to settle and confirm requests remains 0
        Thread.sleep(50);
        assertEquals(0L, managedSession.getRequests(),
                "Session requests must remain 0 after SSE closed (" + streamPath + ")");
    }

    private void awaitRequestsZero(ManagedSession session, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (session.getRequests() > 0L && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(0L, session.getRequests(), message);
    }

    @Component
    @Bean
    public static class SseSessionController {

        volatile CountDownLatch activityFinishedLatch = new CountDownLatch(1);
        volatile CountDownLatch completedLatch = new CountDownLatch(1);
        final AtomicReference<SseEmitter> lastEmitter = new AtomicReference<>();

        void reset() {
            activityFinishedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            lastEmitter.set(null);
        }

        @RequestToGet("/sse-session/login")
        @Transform(FormatType.TEXT)
        public String login(Translet translet) {
            translet.getSessionAdapter().setAttribute("user", "alice");
            return translet.getSessionAdapter().getId();
        }

        @RequestToGet("/sse-session/ping")
        @Transform(FormatType.TEXT)
        public String ping(Translet translet) {
            return String.valueOf(translet.getSessionAdapter().<String>getAttribute("user"));
        }

        @RequestToGet("/sse-session/stream")
        public SseEmitter stream(Translet translet) throws IOException {
            return openStream(translet);
        }

        @RequestToGet(value = "/sse-session/stream-async", async = true)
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
