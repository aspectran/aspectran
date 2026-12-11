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
package com.aspectran.jetty.server.sse;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.jetty.server.JettyServer;
import com.aspectran.utils.FileCopyUtils;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.web.activity.response.sse.SseEmitter;
import org.eclipse.jetty.server.NetworkConnector;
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

import static com.aspectran.core.context.config.AspectranConfig.BASE_PATH_PROPERTY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link SseEmitter} on Jetty (Servlet {@code AsyncContext}).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JettySseServerTest {

    private final File baseDir = new File("./target/app-sse");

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
        aspectranConfig.touchContextConfig().addBasePackage("com.aspectran.jetty.server.sse");

        aspectran = EmbeddedAspectran.run(aspectranConfig);
        jettyServer = aspectran.getBean("jetty.server");
        if (jettyServer.getConnectors()[0] instanceof NetworkConnector nc) {
            // Use ephemeral port to avoid collisions with JettyServerTest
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
        if (!contentType.startsWith("text/event-stream")) {
            String body = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            org.junit.jupiter.api.Assertions.fail("Unexpected Content-Type: " + contentType + ", body:\n" + body);
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:connected", reader.readLine());
            assertEquals("data:ok", reader.readLine());
            assertEquals("", reader.readLine());

            controller.proceedLatch.countDown();

            assertEquals("id:1", reader.readLine());
            assertEquals("event:message", reader.readLine());
            assertEquals("data:{\"text\":\"hello\"}", reader.readLine());
            assertEquals("", reader.readLine());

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

    @Component
    @Bean
    public static class SseController {

        volatile CountDownLatch proceedLatch = new CountDownLatch(1);
        volatile CountDownLatch completedLatch = new CountDownLatch(1);
        volatile CountDownLatch timedOutLatch = new CountDownLatch(1);

        void reset() {
            proceedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            timedOutLatch = new CountDownLatch(1);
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

    }

}
