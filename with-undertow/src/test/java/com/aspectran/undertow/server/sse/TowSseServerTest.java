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
package com.aspectran.undertow.server.sse;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.RequestToPost;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.activity.Translet;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.undertow.activity.TowActivity;
import com.aspectran.undertow.server.DefaultTowServer;
import com.aspectran.undertow.server.HttpListenerConfig;
import com.aspectran.undertow.server.handler.LightRequestHandlerFactory;
import com.aspectran.undertow.server.handler.encoding.ContentEncodingPredicates;
import com.aspectran.undertow.server.handler.encoding.EncodingHandlerWrapper;
import com.aspectran.web.service.SseEmitterRegistry;
import com.aspectran.web.sse.SseEmitter;
import io.undertow.server.HandlerWrapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.BufferedReader;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link SseEmitter} on Undertow (light request handler).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TowSseServerTest {

    private EmbeddedAspectran aspectran;

    private DefaultTowServer towServer;

    private int port;

    @BeforeAll
    void ready() throws Exception {
        AspectranConfig rootConfig = new AspectranConfig();
        rootConfig.touchContextConfig().addBasePackage("com.aspectran.undertow.server.sse");
        WebConfig webConfig = rootConfig.touchWebConfig();
        webConfig.setUriDecoding("utf-8");
        webConfig.touchAcceptableConfig().addIncludePattern("/**");

        aspectran = EmbeddedAspectran.run(rootConfig);

        EncodingHandlerWrapper encodingWrapper = new EncodingHandlerWrapper();
        encodingWrapper.setEncodingProviders("gzip");
        ContentEncodingPredicates predicates = new ContentEncodingPredicates();
        predicates.setMediaTypes(new String[] { "text/plain", "application/json" });
        encodingWrapper.setEncodingPredicates(predicates);

        LightRequestHandlerFactory handlerFactory = new LightRequestHandlerFactory();
        handlerFactory.setActivityContext(aspectran.getBean(SseController.class).activityContext);
        handlerFactory.setHandlerChainWrappers(new HandlerWrapper[] { encodingWrapper });

        HttpListenerConfig listenerConfig = new HttpListenerConfig();
        listenerConfig.setHost("127.0.0.1");
        listenerConfig.setPort(0);

        towServer = new DefaultTowServer();
        towServer.setHttpListeners(new HttpListenerConfig[] { listenerConfig });
        towServer.setRequestHandlerFactory(handlerFactory);
        towServer.start();

        port = towServer.getActivePort();
        assertTrue(port > 0);
    }

    @AfterAll
    void finish() throws Exception {
        if (towServer != null && towServer.isRunning()) {
            towServer.stop();
        }
        if (aspectran != null) {
            aspectran.destroy();
        }
    }

    @Test
    void testSseStreamingAndLifecycle() throws Exception {
        SseController.reset();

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
            assertEquals("event:connected", reader.readLine());
            assertEquals("data:ok", reader.readLine());
            assertEquals("", reader.readLine());

            SseController.proceedLatch.countDown();

            assertEquals("id:1", reader.readLine());
            assertEquals("event:message", reader.readLine());
            assertEquals("data:{\"text\":\"hello\"}", reader.readLine());
            assertEquals("", reader.readLine());

            assertEquals(null, reader.readLine());
        }

        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseTimeout() throws Exception {
        SseController.reset();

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

        assertTrue(SseController.timedOutLatch.await(5, TimeUnit.SECONDS));
        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testDelayedFirstSendFlushesHeadersImmediately() throws Exception {
        SseController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/delayed"))
                .GET()
                .build();

        // Headers must arrive immediately even before any event is sent
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.startsWith("text/event-stream"));

        SseController.proceedLatch.countDown();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:delayed", reader.readLine());
            assertEquals("data:first", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
        }

        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testBurstStreamingDrainsCompletelyBeforeCompletion() throws Exception {
        SseController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/burst"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        int received = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("id:")) {
                    assertEquals("id:" + received, line);
                    String dataLine = reader.readLine();
                    assertNotNull(dataLine);
                    assertTrue(dataLine.startsWith("data:chunk-" + received + "-"));
                    assertEquals("", reader.readLine());
                    received++;
                }
            }
        }

        assertEquals(SseController.BURST_COUNT, received);
        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testPostStreamingWithRequestBody() throws Exception {
        SseController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/post"))
                .header("Content-Type", "text/plain; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString("hello-undertow"))
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:echo:hello-undertow", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
        }

        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testCompleteWithErrorAbortsStream() throws Exception {
        SseController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/error"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:before-error", reader.readLine());
            assertEquals("", reader.readLine());

            SseController.proceedLatch.countDown();

            try {
                // Chunked stream aborted mid-way without final terminator
                String next = reader.readLine();
                assertNull(next);
            } catch (IOException expected) {
                // Premature EOF / connection reset is expected on aborted HTTP/1.1 chunked stream
            }
        }

        assertTrue(SseController.errorLatch.await(5, TimeUnit.SECONDS));
        assertNotNull(SseController.lastError.get());
        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testClientDisconnectDetectedOnWrite() throws Exception {
        SseController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/sse/disconnect"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:initial", reader.readLine());
            assertEquals("", reader.readLine());
        } // Client closes response stream abruptly

        SseController.proceedLatch.countDown();
        assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testGracefulShutdownDrainsOpenSseWithoutHanging() throws Exception {
        SseController.reset();

        AspectranConfig localConfig = new AspectranConfig();
        localConfig.touchContextConfig().addBasePackage("com.aspectran.undertow.server.sse");
        WebConfig webConfig = localConfig.touchWebConfig();
        webConfig.setUriDecoding("utf-8");
        webConfig.touchAcceptableConfig().addIncludePattern("/**");
        webConfig.touchSseConfig().setHeartbeatInterval(150L).setHeartbeatComment("tow-ping");

        EmbeddedAspectran localAspectran = EmbeddedAspectran.run(localConfig);
        DefaultTowServer localServer = new DefaultTowServer();
        try {
            LightRequestHandlerFactory handlerFactory = new LightRequestHandlerFactory();
            handlerFactory.setActivityContext(localAspectran.getBean(SseController.class).activityContext);

            HttpListenerConfig listenerConfig = new HttpListenerConfig();
            listenerConfig.setHost("127.0.0.1");
            listenerConfig.setPort(0);

            localServer.setHttpListeners(new HttpListenerConfig[] { listenerConfig });
            localServer.setRequestHandlerFactory(handlerFactory);
            localServer.setShutdownGracefully(true);
            localServer.setShutdownTimeoutSecs(0); // wait indefinitely unless SSE streams drain cleanly
            localServer.start();

            int localPort = localServer.getActivePort();
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + localPort + "/sse/hold"))
                    .GET()
                    .build();

            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode());

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                assertEquals("data:open", reader.readLine());
                assertEquals("", reader.readLine());

                // Wait for at least one registry heartbeat
                String line;
                while ((line = reader.readLine()) != null) {
                    if (":tow-ping".equals(line)) {
                        assertEquals("", reader.readLine());
                        break;
                    }
                }

                // Stop server while SSE stream is still open; must not hang
                CountDownLatch stopDone = new CountDownLatch(1);
                Thread.ofVirtual().start(() -> {
                    try {
                        localServer.stop();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    } finally {
                        stopDone.countDown();
                    }
                });

                assertTrue(stopDone.await(5, TimeUnit.SECONDS),
                        "Undertow graceful shutdown hung with open SSE stream");
                assertNull(reader.readLine());
            }

            assertTrue(SseController.completedLatch.await(5, TimeUnit.SECONDS));
            assertEquals(0, SseController.lastRegistry.size());
        } finally {
            if (localServer.isRunning()) {
                localServer.stop();
            }
            localAspectran.destroy();
        }
    }

    @Component
    @Bean
    public static class SseController implements ActivityContextAware {

        static final int BURST_COUNT = 80;

        ActivityContext activityContext;
        static volatile CountDownLatch proceedLatch = new CountDownLatch(1);
        static volatile CountDownLatch completedLatch = new CountDownLatch(1);
        static volatile CountDownLatch timedOutLatch = new CountDownLatch(1);
        static volatile CountDownLatch errorLatch = new CountDownLatch(1);
        static volatile SseEmitterRegistry lastRegistry;
        static final AtomicReference<Throwable> lastError = new AtomicReference<>();

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        static void reset() {
            proceedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            timedOutLatch = new CountDownLatch(1);
            errorLatch = new CountDownLatch(1);
            lastError.set(null);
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

        @RequestToGet("/sse/timeout")
        public SseEmitter timeout() throws IOException {
            SseEmitter emitter = new SseEmitter(150L);
            emitter.onTimeout(() -> timedOutLatch.countDown());
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("waiting");
            return emitter;
        }

        @RequestToGet("/sse/delayed")
        public SseEmitter delayed() {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        emitter.send(SseEmitter.event().name("delayed").data("first"));
                        emitter.complete();
                    }
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet("/sse/burst")
        public SseEmitter burst() {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            String padding = "x".repeat(2048);
            Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 0; i < BURST_COUNT; i++) {
                        emitter.send(SseEmitter.event()
                                .id(String.valueOf(i))
                                .data("chunk-" + i + "-" + padding));
                    }
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToPost("/sse/post")
        public SseEmitter post(Translet translet) throws IOException {
            String body = new String(translet.getRequestAdapter().getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("echo:" + body);
            Thread.ofVirtual().start(emitter::complete);
            return emitter;
        }

        @RequestToGet("/sse/error")
        public SseEmitter error() throws IOException {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onError(t -> {
                lastError.set(t);
                errorLatch.countDown();
            });
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("before-error");
            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        emitter.completeWithError(new IllegalStateException("stream failure"));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            return emitter;
        }

        @RequestToGet("/sse/disconnect")
        public SseEmitter disconnect() throws IOException {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("initial");
            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        for (int i = 0; i < 40; i++) {
                            emitter.send("ping-" + i);
                            Thread.sleep(50);
                        }
                        emitter.complete();
                    }
                } catch (Exception ignored) {
                    // Expected once client closes the socket
                }
            });
            return emitter;
        }

        @RequestToGet("/sse/hold")
        public SseEmitter hold() throws IOException {
            lastRegistry = ((TowActivity) activityContext.getCurrentActivity())
                    .getTowService().getSseEmitterRegistry();
            SseEmitter emitter = new SseEmitter(0L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("open");
            return emitter;
        }

    }

}
