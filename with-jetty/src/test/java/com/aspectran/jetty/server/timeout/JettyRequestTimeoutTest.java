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
package com.aspectran.jetty.server.timeout;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static com.aspectran.core.context.config.AspectranConfig.BASE_PATH_PROPERTY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for request execution timeout ({@code @Request(timeout = ...)})
 * on Jetty (Servlet {@code AsyncContext}).
 *
 * <p>Created: 2026-12-12</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JettyRequestTimeoutTest {

    private final File baseDir = new File("./target/app-timeout");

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
        aspectranConfig.touchContextConfig().addBasePackage("com.aspectran.jetty.server.timeout");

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
    void testTimeoutWithoutAsyncFlagReturns504AndInterruptsWorker() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        TimeoutLifecycleAspect aspect = aspectran.getBean(TimeoutLifecycleAspect.class);
        controller.reset();
        aspect.reset();

        HttpClient client = HttpClient.newBuilder()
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
        assertTrue(elapsedMillis < 2500L, "Expected prompt 504 timeout, took " + elapsedMillis + " ms");
        assertTrue(controller.interruptedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(aspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(aspect.afterExecuted.get(), "After advice must not run on timeout");
        assertTrue(aspect.timeoutAdviceCaught.get(), "Thrown advice must receive ActivityTimeoutException");

        aspect.reset();
        HttpRequest fastRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/fast"))
                .GET()
                .build();
        HttpResponse<String> fastResponse = client.send(fastRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, fastResponse.statusCode());
        assertEquals("fast-ok", fastResponse.body());
        assertTrue(aspect.afterExecuted.get());
        assertFalse(aspect.timeoutAdviceCaught.get());
    }

    @Test
    void testUninterruptibleActionDoesNotDoubleCompleteOrCommit() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        TimeoutLifecycleAspect aspect = aspectran.getBean(TimeoutLifecycleAspect.class);
        controller.reset();
        aspect.reset();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/timeout/uninterruptible"))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(504, response.statusCode());
        assertTrue(controller.workerFinishedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(aspect.finallyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(aspect.afterExecuted.get());
        assertTrue(aspect.timeoutAdviceCaught.get());
    }

    @Test
    void testSseStreamWithExplicitTimeoutIsNotKilledByShortTransletTimeout() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        controller.reset();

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

        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseStreamWithNullTimeoutFallsBackToTransletTimeout() throws Exception {
        TimeoutController controller = aspectran.getBean(TimeoutController.class);
        controller.reset();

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

        assertTrue(controller.timedOutLatch.await(5, TimeUnit.SECONDS));
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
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

    }

    @Component
    @Aspect(id = "jettyTimeoutLifecycleAspect")
    @Joinpoint(
            target = JoinpointTargetType.ACTIVITY,
            pointcut = {
                    "+: /timeout/*"
            }
    )
    public static class TimeoutLifecycleAspect {

        final AtomicBoolean afterExecuted = new AtomicBoolean();
        final AtomicBoolean timeoutAdviceCaught = new AtomicBoolean();
        volatile CountDownLatch finallyLatch = new CountDownLatch(1);

        void reset() {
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
