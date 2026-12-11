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
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.undertow.server.DefaultTowServer;
import com.aspectran.undertow.server.HttpListenerConfig;
import com.aspectran.undertow.server.handler.LightRequestHandlerFactory;
import com.aspectran.undertow.server.handler.encoding.ContentEncodingPredicates;
import com.aspectran.undertow.server.handler.encoding.EncodingHandlerWrapper;
import com.aspectran.web.activity.response.sse.SseEmitter;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @Component
    @Bean
    public static class SseController implements ActivityContextAware {

        ActivityContext activityContext;
        static volatile CountDownLatch proceedLatch = new CountDownLatch(1);
        static volatile CountDownLatch completedLatch = new CountDownLatch(1);
        static volatile CountDownLatch timedOutLatch = new CountDownLatch(1);

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        static void reset() {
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
