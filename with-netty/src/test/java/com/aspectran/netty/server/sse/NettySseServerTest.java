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
package com.aspectran.netty.server.sse;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.netty.activity.NettyActivity;
import com.aspectran.netty.server.AbstractNettyServer;
import com.aspectran.netty.server.NettyServer;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.web.service.SseEmitterRegistry;
import com.aspectran.web.sse.SseEmitter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link SseEmitter} on Netty.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NettySseServerTest {

    private static final int IDLE_TIMEOUT = 1000;

    private EmbeddedAspectran aspectran;

    private NettyServer nettyServer;

    private int port;

    @BeforeAll
    void ready() throws Exception {
        File configFile = ResourceUtils.getResourceAsFile("config/aspectran-config.apon");
        AspectranConfig aspectranConfig = new AspectranConfig(configFile);
        aspectranConfig.touchContextConfig().addBasePackage("com.aspectran.netty.server.sse");
        aspectranConfig.touchWebConfig().touchSseConfig()
                .setHeartbeatInterval(300L)
                .setHeartbeatComment("alive");

        aspectran = EmbeddedAspectran.run(aspectranConfig);
        nettyServer = aspectran.getBean("netty.server");
        ((AbstractNettyServer)nettyServer).setIdleTimeout(IDLE_TIMEOUT);
        nettyServer.start();
        port = nettyServer.getActivePort();
        assertTrue(port > 0);
    }

    @AfterAll
    void finish() throws Exception {
        if (nettyServer != null && nettyServer.isRunning()) {
            nettyServer.stop();
        }
        if (aspectran != null) {
            aspectran.destroy();
        }
    }

    @Test
    void testSseStreamingAndLifecycle() throws Exception {
        SseController controller = aspectran.getBean(SseController.class);
        controller.reset();

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/stream"))
                .header("Accept", "text/event-stream")
                .header("Accept-Encoding", "gzip")
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.startsWith("text/event-stream"), "Unexpected Content-Type: " + contentType);

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            // Early-sent event must arrive immediately before background send/complete
            assertEquals("event:connected", reader.readLine());
            assertEquals("data:ok", reader.readLine());
            assertEquals("", reader.readLine());

            // Now allow background thread to send second event and complete
            controller.proceedLatch.countDown();

            assertEquals("id:1", reader.readLine());
            assertEquals("event:message", reader.readLine());
            assertEquals("data:{\"text\":\"hello\"}", reader.readLine());
            assertEquals("", reader.readLine());

            // Stream must close cleanly after emitter.complete()
            assertEquals(null, reader.readLine());
        }

        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseTimeout() throws Exception {
        SseController controller = aspectran.getBean(SseController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/timeout"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:waiting", reader.readLine());
            assertEquals("", reader.readLine());
            assertEquals(null, reader.readLine());
        }

        assertTrue(controller.timedOutLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseKeptAliveBeyondIdleTimeoutWithHeartbeat() throws Exception {
        SseController controller = aspectran.getBean(SseController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/heartbeat"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        int heartbeats = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.equals(":ping")) {
                    heartbeats++;
                } else if (line.equals("data:done")) {
                    break;
                }
            }
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        // The stream lasted well beyond the idle timeout although the client sent nothing
        assertTrue(elapsedMillis > IDLE_TIMEOUT * 2L, "Stream ended too early: " + elapsedMillis + " ms");
        assertEquals(SseController.HEARTBEAT_COUNT, heartbeats);
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseClosedByIdleTimeoutWithoutHeartbeat() throws Exception {
        SseController controller = aspectran.getBean(SseController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/silent"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:hello", reader.readLine());
            assertEquals("", reader.readLine());
            // Nothing else is written, so the connection must be closed by writer idle detection
            try {
                assertNull(reader.readLine());
            } catch (IOException e) {
                // A premature close of a chunked response may also surface as an I/O error
            }
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(elapsedMillis >= IDLE_TIMEOUT - 100, "Closed too early: " + elapsedMillis + " ms");

        // The emitter must be notified of the disconnection
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseKeptAliveByWebServiceRegistryHeartbeat() throws Exception {
        SseController controller = aspectran.getBean(SseController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/registry"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        int heartbeats = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:registered", reader.readLine());
            assertEquals("", reader.readLine());

            String line;
            while ((line = reader.readLine()) != null) {
                if (":alive".equals(line)) {
                    heartbeats++;
                    if (heartbeats == 5) {
                        // Trigger push directly via emitter once we have exceeded idleTimeout
                        controller.activeEmitter.send("pushed-after-idle");
                        controller.activeEmitter.complete();
                    }
                } else if ("data:pushed-after-idle".equals(line)) {
                    break;
                }
            }
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(elapsedMillis > IDLE_TIMEOUT, "Stream closed before exceeding idleTimeout: " + elapsedMillis + " ms");
        assertTrue(heartbeats >= 5, "Expected at least 5 registry heartbeats, got " + heartbeats);
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
        assertEquals(0, controller.lastRegistry.size());
    }

    @Component
    @Bean
    public static class SseController implements ActivityContextAware {

        static final int HEARTBEAT_COUNT = 8;

        ActivityContext activityContext;
        volatile CountDownLatch proceedLatch = new CountDownLatch(1);
        volatile CountDownLatch completedLatch = new CountDownLatch(1);
        volatile CountDownLatch timedOutLatch = new CountDownLatch(1);
        volatile SseEmitterRegistry lastRegistry;
        volatile SseEmitter activeEmitter;
        final AtomicBoolean timedOut = new AtomicBoolean();

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        void reset() {
            proceedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            timedOutLatch = new CountDownLatch(1);
            timedOut.set(false);
        }

        @RequestToGet("/sse/stream")
        public SseEmitter stream() throws IOException {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send(SseEmitter.event().name("connected").data("ok"));

            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        emitter.send(SseEmitter.event()
                                .id("1")
                                .name("message")
                                .data(Map.of("text", "hello")));
                        emitter.complete();
                    }
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet("/sse/heartbeat")
        public SseEmitter heartbeat() {
            SseEmitter emitter = new SseEmitter(0L);
            emitter.onCompletion(() -> completedLatch.countDown());
            Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 0; i < HEARTBEAT_COUNT; i++) {
                        Thread.sleep(IDLE_TIMEOUT / 3);
                        emitter.send(SseEmitter.event().comment("ping"));
                    }
                    emitter.send("done");
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet("/sse/silent")
        public SseEmitter silent() throws IOException {
            SseEmitter emitter = new SseEmitter(0L);
            emitter.setHeartbeatEnabled(false);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("hello");
            return emitter;
        }

        @RequestToGet("/sse/timeout")
        public SseEmitter timeout() throws IOException {
            SseEmitter emitter = new SseEmitter(150L);
            emitter.setHeartbeatEnabled(false);
            emitter.onTimeout(() -> {
                timedOut.set(true);
                timedOutLatch.countDown();
            });
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("waiting");
            return emitter;
        }

        @RequestToGet("/sse/registry")
        public SseEmitter registry() throws IOException {
            this.lastRegistry = ((NettyActivity) activityContext.getCurrentActivity())
                    .getNettyService().getSseEmitterRegistry();
            SseEmitter emitter = new SseEmitter(0L);
            this.activeEmitter = emitter;
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("registered");
            return emitter;
        }

    }

}
