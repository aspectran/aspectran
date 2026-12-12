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
package com.aspectran.undertow.server.timeout;

import com.aspectran.core.activity.ActivityTimeoutException;
import com.aspectran.core.activity.Translet;
import com.aspectran.core.component.bean.annotation.After;
import com.aspectran.core.component.bean.annotation.Aspect;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.ExceptionThrown;
import com.aspectran.core.component.bean.annotation.Finally;
import com.aspectran.core.component.bean.annotation.Joinpoint;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.RequestToPost;
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.core.context.rule.type.JoinpointTargetType;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.undertow.server.DefaultTowServer;
import com.aspectran.undertow.server.HttpListenerConfig;
import com.aspectran.undertow.server.TowOptions;
import com.aspectran.undertow.server.handler.LightRequestHandlerFactory;
import com.aspectran.web.activity.response.sse.SseEmitter;
import io.undertow.Undertow;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for request execution timeout ({@code @Request(timeout = ...)})
 * on Undertow over HTTP/1.1 and HTTP/2.
 *
 * <p>Created: 2026-12-12</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TowRequestTimeoutTest {

    private EmbeddedAspectran aspectran;

    private DefaultTowServer towServer;

    private int port;

    @BeforeAll
    void ready() throws Exception {
        AspectranConfig rootConfig = new AspectranConfig();
        rootConfig.touchContextConfig().addBasePackage("com.aspectran.undertow.server.timeout");
        WebConfig webConfig = rootConfig.touchWebConfig();
        webConfig.setUriDecoding("utf-8");
        webConfig.touchAcceptableConfig().addIncludePattern("/**");

        aspectran = EmbeddedAspectran.run(rootConfig);

        LightRequestHandlerFactory handlerFactory = new LightRequestHandlerFactory();
        handlerFactory.setActivityContext(aspectran.getBean(TimeoutController.class).activityContext);

        TowOptions serverOptions = new TowOptions();
        serverOptions.setEnableHttp2(true);

        HttpListenerConfig httpListener = new HttpListenerConfig();
        httpListener.setHost("127.0.0.1");
        httpListener.setPort(0);

        towServer = new DefaultTowServer();
        towServer.setServerOptions(serverOptions);
        towServer.setHttpListeners(httpListener);
        towServer.setRequestHandlerFactory(handlerFactory);
        towServer.start();

        Undertow undertow = towServer.getUndertow();
        for (Undertow.ListenerInfo info : undertow.getListenerInfo()) {
            if (info.getAddress() instanceof InetSocketAddress addr) {
                port = addr.getPort();
                break;
            }
        }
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
    void testTimeoutWithoutAsyncFlagReturns504AndInterruptsWorker() throws Exception {
        TimeoutController.reset();
        TimeoutLifecycleAspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest slowRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/slow"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<String> slowResponse = client.send(slowRequest, HttpResponse.BodyHandlers.ofString());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertEquals(504, slowResponse.statusCode());
        assertTrue(elapsedMillis < 2000L, "Expected prompt 504 timeout, took " + elapsedMillis + " ms");
        assertTrue(TimeoutController.interruptedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutController.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutLifecycleAspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(TimeoutLifecycleAspect.afterExecuted.get(), "After advice must not run on timeout");
        assertTrue(TimeoutLifecycleAspect.timeoutAdviceCaught.get(),
                "Thrown advice must receive ActivityTimeoutException");

        // Subsequent request must continue to succeed
        TimeoutLifecycleAspect.reset();
        HttpRequest fastRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> fastResponse = client.send(fastRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, fastResponse.statusCode());
        assertEquals("fast-ok", fastResponse.body());
        assertTrue(TimeoutLifecycleAspect.afterExecuted.get());
        assertFalse(TimeoutLifecycleAspect.timeoutAdviceCaught.get());
    }

    @Test
    void testUninterruptibleActionWithBufferedOutputDoesNotDoubleCommit() throws Exception {
        TimeoutController.reset();
        TimeoutLifecycleAspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/uninterruptible"))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, response.statusCode());
        assertTrue(TimeoutController.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutLifecycleAspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(TimeoutLifecycleAspect.afterExecuted.get());
        assertTrue(TimeoutLifecycleAspect.timeoutAdviceCaught.get());
    }

    @Test
    void testPostRequestWithBodyTimeoutReturns504() throws Exception {
        TimeoutController.reset();
        TimeoutLifecycleAspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/post"))
                .header("Content-Type", "text/plain; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString("payload-body"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, response.statusCode());
        assertTrue(TimeoutController.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutLifecycleAspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(TimeoutLifecycleAspect.afterExecuted.get());
        assertTrue(TimeoutLifecycleAspect.timeoutAdviceCaught.get());
    }

    @Test
    void testResponseStartedTimeoutAbortsConnection() throws Exception {
        TimeoutController.reset();
        TimeoutLifecycleAspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/started"))
                .GET()
                .build();

        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            // If headers were already sent, status is 200 and body is truncated or fails on read
            assertEquals(200, response.statusCode());
        } catch (IOException expected) {
            // Aborted connection mid-response often surfaces as IOException in HttpClient
        }
        assertTrue(TimeoutController.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutLifecycleAspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(TimeoutLifecycleAspect.afterExecuted.get());
        assertTrue(TimeoutLifecycleAspect.timeoutAdviceCaught.get());
    }

    @Test
    void testSseStreamWithExplicitTimeoutIsNotKilledByShortTransletTimeout() throws Exception {
        TimeoutController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/sse-override"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:early", reader.readLine());
            assertEquals("", reader.readLine());
            assertEquals("data:after-wait", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
        }

        assertTrue(TimeoutController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseStreamWithNullTimeoutFallsBackToTransletTimeout() throws Exception {
        TimeoutController.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/sse-fallback"))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:waiting", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
        }

        assertTrue(TimeoutController.timedOutLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testHttp2RequestTimeoutReturns504AndKeepsConnectionUsable() throws Exception {
        TimeoutController.reset();
        TimeoutLifecycleAspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest warmUp = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> warmUpRes = client.send(warmUp, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, warmUpRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, warmUpRes.version());

        TimeoutLifecycleAspect.reset();
        HttpRequest slowRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/slow"))
                .GET()
                .build();
        HttpResponse<String> slowRes = client.send(slowRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, slowRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, slowRes.version());
        assertTrue(TimeoutController.interruptedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutController.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(TimeoutLifecycleAspect.finallyLatch.await(5, TimeUnit.SECONDS));

        HttpRequest nextRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> nextRes = client.send(nextRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, nextRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, nextRes.version());
        assertEquals("fast-ok", nextRes.body());
    }

    @Component
    @Bean
    public static class TimeoutController implements ActivityContextAware {

        ActivityContext activityContext;
        static volatile CountDownLatch interruptedLatch = new CountDownLatch(1);
        static volatile CountDownLatch workerFinishedLatch = new CountDownLatch(1);
        static volatile CountDownLatch timedOutLatch = new CountDownLatch(1);
        static volatile CountDownLatch completedLatch = new CountDownLatch(1);

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        static void reset() {
            interruptedLatch = new CountDownLatch(1);
            workerFinishedLatch = new CountDownLatch(1);
            timedOutLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
        }

        @RequestToGet(value = "/timeout/slow", timeout = 200L)
        @Transform(FormatType.TEXT)
        public String slow() {
            try {
                Thread.sleep(5000L);
                return "too-late";
            } catch (InterruptedException e) {
                interruptedLatch.countDown();
                Thread.currentThread().interrupt();
                return "interrupted";
            } finally {
                workerFinishedLatch.countDown();
            }
        }

        @RequestToGet(value = "/timeout/fast", timeout = 2000L)
        @Transform(FormatType.TEXT)
        public String fast() {
            return "fast-ok";
        }

        @RequestToGet(value = "/timeout/uninterruptible", timeout = 150L)
        public void uninterruptible(Translet translet) throws IOException {
            try {
                translet.getResponseAdapter().getWriter().write("partial-");
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(350L);
                while (System.nanoTime() < deadline) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20L));
                    Thread.interrupted();
                }
                translet.getResponseAdapter().getWriter().write("done");
            } finally {
                workerFinishedLatch.countDown();
            }
        }

        @RequestToPost(value = "/timeout/post", timeout = 150L)
        @Transform(FormatType.TEXT)
        public String post(Translet translet) throws IOException {
            try {
                translet.getRequestAdapter().getInputStream().readAllBytes();
                Thread.sleep(5000L);
                return "too-late";
            } catch (InterruptedException e) {
                interruptedLatch.countDown();
                Thread.currentThread().interrupt();
                return "interrupted";
            } finally {
                workerFinishedLatch.countDown();
            }
        }

        @RequestToGet(value = "/timeout/started", timeout = 150L)
        public void responseStarted(Translet translet) throws IOException {
            try {
                Writer writer = translet.getResponseAdapter().getWriter();
                // Exceed buffer so headers + initial body are flushed to the socket
                writer.write("A".repeat(128 * 1024));
                writer.flush();
                Thread.sleep(5000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                workerFinishedLatch.countDown();
            }
        }

        @RequestToGet(value = "/timeout/sse-override", timeout = 150L)
        public SseEmitter sseOverride() throws IOException {
            SseEmitter emitter = new SseEmitter(2000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("early");

            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(350L);
                    emitter.send("after-wait");
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet(value = "/timeout/sse-fallback", timeout = 150L)
        public SseEmitter sseFallback() throws IOException {
            SseEmitter emitter = new SseEmitter();
            emitter.onTimeout(() -> timedOutLatch.countDown());
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("waiting");
            return emitter;
        }

    }

    @Component
    @Aspect(id = "towTimeoutLifecycleAspect")
    @Joinpoint(
            target = JoinpointTargetType.ACTIVITY,
            pointcut = {
                    "+: /timeout/*"
            }
    )
    public static class TimeoutLifecycleAspect {

        static final AtomicBoolean afterExecuted = new AtomicBoolean();
        static final AtomicBoolean timeoutAdviceCaught = new AtomicBoolean();
        static volatile CountDownLatch finallyLatch = new CountDownLatch(1);

        static void reset() {
            afterExecuted.set(false);
            timeoutAdviceCaught.set(false);
            finallyLatch = new CountDownLatch(1);
        }

        @After
        public void onAfter() {
            afterExecuted.set(true);
        }

        @ExceptionThrown(ActivityTimeoutException.class)
        public void onTimeout() {
            timeoutAdviceCaught.set(true);
        }

        @Finally
        public void onFinally() {
            finallyLatch.countDown();
        }

    }

}
