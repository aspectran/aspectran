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
package com.aspectran.netty.server.timeout;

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
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.core.context.rule.type.JoinpointTargetType;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.netty.server.DefaultNettyServer;
import com.aspectran.netty.server.NettyListenerConfig;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.web.activity.response.sse.SseEmitter;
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
 * on Netty over HTTP/1.1 and HTTP/2.
 *
 * <p>Created: 2026-12-12</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NettyRequestTimeoutTest {

    private EmbeddedAspectran aspectran;

    private DefaultNettyServer nettyServer;

    private int http1Port;

    private int h2cPort;

    @BeforeAll
    void ready() throws Exception {
        File configFile = ResourceUtils.getResourceAsFile("config/aspectran-config.apon");
        AspectranConfig aspectranConfig = new AspectranConfig(configFile);
        aspectranConfig.touchContextConfig().addBasePackage("com.aspectran.netty.server.timeout");

        aspectran = EmbeddedAspectran.run(aspectranConfig);
        nettyServer = aspectran.getBean("netty.server");
        nettyServer.stop();

        NettyListenerConfig http1Listener = new NettyListenerConfig("127.0.0.1", 0);
        NettyListenerConfig h2cListener = new NettyListenerConfig("127.0.0.1", 0);
        h2cListener.setHttp2(true);

        nettyServer.setListeners(http1Listener, h2cListener);
        nettyServer.start();

        http1Port = http1Listener.getActualPort();
        h2cPort = h2cListener.getActualPort();
        assertTrue(http1Port > 0);
        assertTrue(h2cPort > 0);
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
    void testTimeoutWithoutAsyncFlagReturns504AndInterruptsWorker() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        TimeoutLifecycleAspect aspect = aspectran.getBean(TimeoutLifecycleAspect.class);
        controller.reset();
        aspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest slowRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/slow"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<String> slowResponse = client.send(slowRequest, HttpResponse.BodyHandlers.ofString());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertEquals(504, slowResponse.statusCode());
        assertTrue(elapsedMillis < 2000L, "Expected prompt 504 timeout, took " + elapsedMillis + " ms");
        assertTrue(controller.interruptedLatch.await(5, TimeUnit.SECONDS),
                "Worker thread should have been interrupted");
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(aspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(aspect.afterExecuted.get(), "After advice must not run on timeout");
        assertTrue(aspect.timeoutAdviceCaught.get(), "Thrown advice must receive ActivityTimeoutException");

        // Subsequent requests must continue to succeed
        aspect.reset();
        HttpRequest fastRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> fastResponse = client.send(fastRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, fastResponse.statusCode());
        assertEquals("fast-ok", fastResponse.body());
        assertTrue(aspect.afterExecuted.get());
        assertFalse(aspect.timeoutAdviceCaught.get());
    }

    @Test
    void testUninterruptibleActionWithBufferedOutputDoesNotDoubleCommit() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        TimeoutLifecycleAspect aspect = aspectran.getBean(TimeoutLifecycleAspect.class);
        controller.reset();
        aspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/uninterruptible"))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, response.statusCode());
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(aspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(aspect.afterExecuted.get(), "After advice must be skipped even when InterruptedException is suppressed");
        assertTrue(aspect.timeoutAdviceCaught.get(), "Thrown advice must receive ActivityTimeoutException");

        // Verify server stays healthy after late worker exit
        HttpRequest fastRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> fastResponse = client.send(fastRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, fastResponse.statusCode());
        assertEquals("fast-ok", fastResponse.body());
    }

    @Test
    void testSseStreamWithExplicitTimeoutIsNotKilledByShortTransletTimeout() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/sse-override"))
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

        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseStreamWithNullTimeoutFallsBackToTransletTimeout() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        controller.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/sse-fallback"))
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

        assertTrue(controller.timedOutLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testHttp2RequestTimeoutReturns504AndKeepsConnectionUsable() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        controller.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        // Warm up connection to h2c before testing timeout on multiplexed HTTP/2
        HttpRequest warmUp = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + h2cPort + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> warmUpRes = client.send(warmUp, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, warmUpRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, warmUpRes.version());

        HttpRequest slowRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + h2cPort + "/timeout/slow"))
                .GET()
                .build();
        HttpResponse<String> slowRes = client.send(slowRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, slowRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, slowRes.version());
        assertTrue(controller.interruptedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));

        // Same multiplexed HTTP/2 connection must remain usable
        HttpRequest nextRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + h2cPort + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> nextRes = client.send(nextRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, nextRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, nextRes.version());
        assertEquals("fast-ok", nextRes.body());
    }

    @Test
    void testForwardPreservesEntryTimeoutAndReturns504() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        TimeoutLifecycleAspect aspect = aspectran.getBean(TimeoutLifecycleAspect.class);
        controller.reset();
        aspect.reset();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + http1Port + "/timeout/forward-slow"))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, response.statusCode());
        assertTrue(controller.interruptedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(aspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(aspect.afterExecuted.get(), "After advice must not run on timeout");
        assertTrue(aspect.timeoutAdviceCaught.get(), "Thrown advice must receive ActivityTimeoutException");
        assertEquals("Request execution timed out after 200 ms", aspect.timeoutMessage);
    }

    @Component
    @Bean
    public static class TimeoutController {

        volatile CountDownLatch interruptedLatch = new CountDownLatch(1);
        volatile CountDownLatch workerFinishedLatch = new CountDownLatch(1);
        volatile CountDownLatch timedOutLatch = new CountDownLatch(1);
        volatile CountDownLatch completedLatch = new CountDownLatch(1);

        void reset() {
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
                    // Deliberately clear interrupt without throwing to test late worker completion
                    Thread.interrupted();
                }
                translet.getResponseAdapter().getWriter().write("done");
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

        @RequestToGet(value = "/timeout/forward-slow", timeout = 200L)
        public void forwardSlow(Translet translet) {
            translet.forward("/timeout/target-no-timeout");
        }

        @RequestToGet("/timeout/target-no-timeout")
        @Transform(FormatType.TEXT)
        public String targetNoTimeout() {
            return slow();
        }

    }

    @Component
    @Aspect(id = "timeoutLifecycleAspect")
    @Joinpoint(
            target = JoinpointTargetType.ACTIVITY,
            pointcut = {
                    "+: /timeout/*"
            }
    )
    public static class TimeoutLifecycleAspect {

        final AtomicBoolean afterExecuted = new AtomicBoolean();
        final AtomicBoolean timeoutAdviceCaught = new AtomicBoolean();
        volatile String timeoutMessage;
        volatile CountDownLatch finallyLatch = new CountDownLatch(1);

        void reset() {
            afterExecuted.set(false);
            timeoutAdviceCaught.set(false);
            timeoutMessage = null;
            finallyLatch = new CountDownLatch(1);
        }

        @After
        public void onAfter() {
            afterExecuted.set(true);
        }

        @ExceptionThrown(ActivityTimeoutException.class)
        public void onTimeout(Translet translet) {
            timeoutAdviceCaught.set(true);
            Throwable raised = translet.getRaisedException();
            if (raised != null) {
                timeoutMessage = raised.getMessage();
            }
        }

        @Finally
        public void onFinally() {
            finallyLatch.countDown();
        }

    }

}
