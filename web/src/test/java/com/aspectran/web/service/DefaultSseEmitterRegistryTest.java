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
package com.aspectran.web.service;

import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.core.context.config.WebSseConfig;
import com.aspectran.utils.apon.AponReader;
import com.aspectran.web.sse.SseEmitter;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link DefaultSseEmitterRegistry} and {@link WebSseConfig}.
 */
class DefaultSseEmitterRegistryTest {

    @Test
    void testRegisterTrackAndAutoUnregister() throws Exception {
        try (DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry()) {
            registry.setHeartbeatIntervalMillis(0L);
            registry.start();

            RecordingStream streamA1 = new RecordingStream();
            RecordingStream streamA2 = new RecordingStream();
            RecordingStream streamB = new RecordingStream();

            SseEmitter a1 = new SseEmitter(0L);
            SseEmitter a2 = new SseEmitter(0L);
            SseEmitter b1 = new SseEmitter(0L);

            a1.initialize(streamA1);
            a2.initialize(streamA2);
            b1.initialize(streamB);

            registry.register(a1);
            registry.register(a1); // idempotent
            registry.register(a2);
            registry.register(b1);

            assertEquals(3, registry.size());
            Collection<SseEmitter> emitters = registry.getEmitters();
            assertEquals(3, emitters.size());
            assertTrue(emitters.contains(a1));
            assertTrue(emitters.contains(a2));
            assertTrue(emitters.contains(b1));

            // Complete b1 -> auto-unregistered
            b1.complete();
            assertEquals(2, registry.size());
            assertFalse(registry.getEmitters().contains(b1));

            // Complete a2 with error -> auto-unregistered
            a2.completeWithError(new IllegalStateException("boom"));
            assertEquals(1, registry.size());
            assertFalse(registry.getEmitters().contains(a2));

            // Manual unregister leaves emitter open
            assertTrue(registry.unregister(a1));
            assertFalse(registry.unregister(a1));
            assertEquals(0, registry.size());
            assertFalse(a1.isCompleted());
        }
    }

    @Test
    void testCapacityLimitsAndOverflowPolicies() throws Exception {
        try (DefaultSseEmitterRegistry rejectRegistry = new DefaultSseEmitterRegistry()) {
            rejectRegistry.setHeartbeatIntervalMillis(0L);
            rejectRegistry.setMaxEmitters(2);
            rejectRegistry.setOverflowPolicy(SseEmitterRegistry.OverflowPolicy.REJECT);
            rejectRegistry.start();

            SseEmitter e1 = new SseEmitter(0L);
            SseEmitter e2 = new SseEmitter(0L);
            SseEmitter e3 = new SseEmitter(0L);
            e1.initialize(new RecordingStream());
            e2.initialize(new RecordingStream());
            e3.initialize(new RecordingStream());

            rejectRegistry.checkCapacity();
            rejectRegistry.register(e1);
            rejectRegistry.checkCapacity();
            rejectRegistry.register(e2);

            assertThrows(IllegalStateException.class, rejectRegistry::checkCapacity);
            assertThrows(IllegalStateException.class, () -> rejectRegistry.register(e3));
        }

        try (DefaultSseEmitterRegistry evictRegistry = new DefaultSseEmitterRegistry()) {
            evictRegistry.setHeartbeatIntervalMillis(0L);
            evictRegistry.setMaxEmitters(2);
            evictRegistry.setOverflowPolicy(SseEmitterRegistry.OverflowPolicy.CLOSE_OLDEST);
            evictRegistry.start();

            SseEmitter e1 = new SseEmitter(0L);
            SseEmitter e2 = new SseEmitter(0L);
            SseEmitter e3 = new SseEmitter(0L);
            e1.initialize(new RecordingStream());
            e2.initialize(new RecordingStream());
            e3.initialize(new RecordingStream());

            evictRegistry.register(e1);
            evictRegistry.register(e2);
            evictRegistry.checkCapacity(); // allows registration by evicting oldest
            evictRegistry.register(e3); // evicts e1

            assertTrue(e1.isCompleted());
            assertFalse(e2.isCompleted());
            assertFalse(e3.isCompleted());
            assertEquals(2, evictRegistry.size());
        }
    }

    @Test
    void testHeartbeatSentToIdleEmittersOnlyAndFailedEmittersRemoved() throws Exception {
        try (DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry()) {
            registry.setHeartbeatInterval(Duration.ofMillis(220));
            registry.setHeartbeatComment("keepalive");
            registry.start();

            RecordingStream activeStream = new RecordingStream();
            RecordingStream idleStream = new RecordingStream();
            RecordingStream optOutStream = new RecordingStream();
            RecordingStream failingStream = new RecordingStream();

            SseEmitter activeEmitter = new SseEmitter(0L);
            SseEmitter idleEmitter = new SseEmitter(0L);
            SseEmitter optOutEmitter = new SseEmitter(0L);
            optOutEmitter.setHeartbeatEnabled(false);
            SseEmitter failingEmitter = new SseEmitter(0L);

            activeEmitter.initialize(activeStream);
            idleEmitter.initialize(idleStream);
            optOutEmitter.initialize(optOutStream);
            failingEmitter.initialize(failingStream);
            failingStream.failOnWrite = true;

            registry.register(activeEmitter);
            registry.register(idleEmitter);
            registry.register(optOutEmitter);
            registry.register(failingEmitter);

            // Keep activeEmitter busy so its lastSentTimeNanos stays fresh
            Thread.sleep(150);
            activeEmitter.send("fresh-event");

            // Wait long enough for idleEmitter and failingEmitter to trigger heartbeat
            long deadline = System.currentTimeMillis() + 3000L;
            while (System.currentTimeMillis() < deadline &&
                    (!idleStream.content().contains(":keepalive") || registry.getEmitters().contains(failingEmitter))) {
                Thread.sleep(40);
            }

            assertTrue(idleStream.content().contains(":keepalive\n\n"));
            assertFalse(activeStream.content().contains(":keepalive"),
                    "Active emitter should skip redundant heartbeat");
            assertFalse(optOutStream.content().contains(":keepalive"),
                    "Emitter with heartbeatEnabled=false should not receive heartbeats");
            assertFalse(registry.getEmitters().contains(failingEmitter));
            assertTrue(failingEmitter.isCompleted());
        }
    }

    @Test
    void testSlowClientDoesNotBlockOtherHeartbeatsWhenAsyncEnabled() throws Exception {
        try (DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry()) {
            registry.setHeartbeatInterval(Duration.ofMillis(200));
            registry.setAsyncHeartbeat(true);
            registry.start();

            CountDownLatch slowWriteEntered = new CountDownLatch(1);
            CountDownLatch releaseSlowWrite = new CountDownLatch(1);

            ResponseStream slowStream = new BlockingStream(slowWriteEntered, releaseSlowWrite);
            RecordingStream fastStream = new RecordingStream();

            SseEmitter slowEmitter = new SseEmitter(0L);
            SseEmitter fastEmitter = new SseEmitter(0L);
            slowEmitter.initialize(slowStream);
            fastEmitter.initialize(fastStream);

            registry.register(slowEmitter);
            registry.register(fastEmitter);

            try {
                assertTrue(slowWriteEntered.await(3, TimeUnit.SECONDS));

                long deadline = System.currentTimeMillis() + 3000L;
                while (System.currentTimeMillis() < deadline && !fastStream.content().contains(":\n\n")) {
                    Thread.sleep(30);
                }
                assertTrue(fastStream.content().contains(":\n\n"),
                        "Fast emitter must still receive heartbeats while slow emitter is blocked");
            } finally {
                releaseSlowWrite.countDown();
            }
        }
    }

    @Test
    void testWebSseConfigParsingAndRegistryConfiguration() throws Exception {
        String apon = """
                uriDecoding: utf-8
                sse: {
                    enabled: true
                    heartbeatInterval: 5000
                    heartbeatComment: ping
                    defaultTimeout: 30000
                    maxEmitters: 500
                    overflowPolicy: CLOSE_OLDEST
                    asyncHeartbeat: true
                }
                """;
        WebConfig webConfig = new WebConfig();
        AponReader.read(apon, webConfig);

        assertTrue(webConfig.hasSseConfig());
        WebSseConfig sseConfig = webConfig.getSseConfig();
        assertTrue(sseConfig.isEnabled());
        assertEquals(5000L, sseConfig.getHeartbeatInterval());
        assertEquals("ping", sseConfig.getHeartbeatComment());
        assertEquals(30000L, sseConfig.getDefaultTimeout());
        assertEquals(500, sseConfig.getMaxEmitters());
        assertEquals("CLOSE_OLDEST", sseConfig.getOverflowPolicy());
        assertTrue(sseConfig.isAsyncHeartbeat());

        try (DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry()) {
            registry.configure(sseConfig);
            assertTrue(registry.isEnabled());
            assertEquals(5000L, registry.getHeartbeatIntervalMillis());
            assertEquals(":ping\n\n", new String(registry.getHeartbeatFrame(), StandardCharsets.UTF_8));
            assertEquals(30000L, registry.getDefaultTimeout());
            assertEquals(500, registry.getMaxEmitters());
            assertEquals(SseEmitterRegistry.OverflowPolicy.CLOSE_OLDEST, registry.getOverflowPolicy());
            assertTrue(registry.isAsyncHeartbeat());
        }
    }

    @Test
    void testStopIdempotentRestartableAndCompletesAllEmitters() throws Exception {
        DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry();
        registry.setHeartbeatInterval(Duration.ofMillis(200));
        registry.start();
        assertTrue(registry.isStarted());

        RecordingStream s1 = new RecordingStream();
        RecordingStream s2 = new RecordingStream();
        SseEmitter e1 = new SseEmitter(0L);
        SseEmitter e2 = new SseEmitter(0L);
        e1.initialize(s1);
        e2.initialize(s2);
        registry.register(e1);
        registry.register(e2);

        registry.stop();
        registry.stop(); // idempotent

        assertTrue(registry.isStopped());
        assertEquals(0, registry.size());
        assertTrue(e1.isCompleted());
        assertTrue(e2.isCompleted());
        assertTrue(s1.completed.get());
        assertTrue(s2.completed.get());

        SseEmitter rejected = new SseEmitter(0L);
        rejected.initialize(new RecordingStream());
        assertThrows(IllegalStateException.class, registry::checkCapacity);
        assertThrows(IllegalStateException.class, () -> registry.register(rejected));

        // Can be cleanly restarted (e.g. on WebService context reload)
        registry.start();
        assertTrue(registry.isStarted());
        SseEmitter e3 = new SseEmitter(0L);
        e3.initialize(new RecordingStream());
        registry.register(e3);
        assertEquals(1, registry.size());
        registry.stop();
    }

    @Test
    void testDisabledRegistryDoesNotRegisterOrEnforceCapacity() throws Exception {
        try (DefaultSseEmitterRegistry registry = new DefaultSseEmitterRegistry()) {
            registry.setEnabled(false);
            registry.setMaxEmitters(1);
            registry.start();

            SseEmitter e1 = new SseEmitter(0L);
            e1.initialize(new RecordingStream());
            registry.checkCapacity();
            registry.register(e1);
            assertEquals(0, registry.size());
        }
    }

    private static class RecordingStream implements ResponseStream {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final AtomicBoolean open = new AtomicBoolean(true);
        final AtomicBoolean completed = new AtomicBoolean(false);
        final List<Runnable> closeCallbacks = new ArrayList<>();
        volatile boolean failOnWrite;

        @Override
        public synchronized void write(byte[] data) throws IOException {
            if (!open.get() || failOnWrite) {
                throw new IOException("write failed");
            }
            out.write(data);
        }

        @Override
        public synchronized void flush() throws IOException {
            if (!open.get() || failOnWrite) {
                throw new IOException("flush failed");
            }
            out.flush();
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                completed.set(true);
                for (Runnable cb : closeCallbacks) {
                    cb.run();
                }
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                for (Runnable cb : closeCallbacks) {
                    cb.run();
                }
            }
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public void onClose(Runnable callback) {
            closeCallbacks.add(callback);
        }

        @Override
        public void onTimeout(Runnable callback) {
        }

        @Override
        public void onError(Consumer<Throwable> callback) {
        }

        synchronized String content() {
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static class BlockingStream implements ResponseStream {
        private final CountDownLatch entered;
        private final CountDownLatch release;
        private final AtomicBoolean open = new AtomicBoolean(true);
        private final List<Runnable> closeCallbacks = new ArrayList<>();

        BlockingStream(CountDownLatch entered, CountDownLatch release) {
            this.entered = entered;
            this.release = release;
        }

        @Override
        public void write(byte[] data) throws IOException {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                release.countDown();
                for (Runnable cb : closeCallbacks) {
                    cb.run();
                }
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            complete();
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public void onClose(Runnable callback) {
            closeCallbacks.add(callback);
        }

        @Override
        public void onTimeout(Runnable callback) {
        }

        @Override
        public void onError(Consumer<Throwable> callback) {
        }
    }

}
