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
package com.aspectran.web.sse;

import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.utils.StringifyContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link SseEmitterGroup}.
 */
class SseEmitterGroupTest {

    @Test
    void testAddSendBroadcastPartialFailureIsolationAndAutoRemove() throws IOException {
        SseEmitterGroup<String> group = new SseEmitterGroup<>();
        assertTrue(group.isEmpty());

        RecordingStream streamA1 = new RecordingStream();
        RecordingStream streamA2 = new RecordingStream();
        RecordingStream streamB = new RecordingStream();

        SseEmitter a1 = new SseEmitter(0L);
        SseEmitter a2 = new SseEmitter(0L);
        SseEmitter b1 = new SseEmitter(0L);
        a1.initialize(streamA1);
        a2.initialize(streamA2);
        b1.initialize(streamB);

        group.add("userA", a1);
        group.add("userA", a1); // idempotent
        group.add("userA", a2);
        group.add("userB", b1);

        assertFalse(group.isEmpty());
        assertEquals(3, group.size());
        assertEquals(2, group.size("userA"));
        assertEquals(1, group.size("userB"));
        assertEquals(Set.of("userA", "userB"), group.getKeys());

        // Single-key send
        assertEquals(2, group.send("userA", "hello-A"));
        assertEquals("data:hello-A\n\n", streamA1.content());
        assertEquals("data:hello-A\n\n", streamA2.content());
        assertEquals("", streamB.content());

        // Broadcast builds event frame only once across all recipients
        AtomicInteger builderEvaluations = new AtomicInteger();
        int broadcasted = group.broadcast(builder -> {
            builderEvaluations.incrementAndGet();
            builder.name("notice").data("all");
        });
        assertEquals(1, builderEvaluations.get());
        assertEquals(3, broadcasted);
        assertTrue(streamB.content().contains("event:notice\ndata:all\n\n"));

        // Pre-encoded frame send
        byte[] rawFrame = SseEmitter.event().id("99").data("raw").build();
        assertEquals(1, group.send("userB", rawFrame));
        assertTrue(streamB.content().contains("id:99\ndata:raw\n\n"));

        // Partial failure on a2 must not abort delivery to a1 and must auto-remove a2
        streamA2.failOnWrite = true;
        int sentAfterFailure = group.send("userA", "second");
        assertEquals(1, sentAfterFailure);
        assertTrue(streamA1.content().contains("data:second\n\n"));
        assertTrue(a2.isCompleted());
        assertEquals(1, group.size("userA"));
        assertEquals(2, group.size());

        // Complete b1 -> userB bucket reclaimed cleanly
        b1.complete();
        assertEquals(0, group.size("userB"));
        assertFalse(group.hasKey("userB"));
        assertEquals(Set.of("userA"), group.getKeys());

        // Manual remove leaves emitter open
        assertTrue(group.remove("userA", a1));
        assertFalse(group.remove("userA", a1));
        assertTrue(group.isEmpty());
        assertFalse(a1.isCompleted());
    }

    @Test
    void testMaxEmittersPerKeyAndOverflowPolicies() throws IOException {
        SseEmitterGroup<String> rejectGroup = new SseEmitterGroup<>(1, SseEmitterGroup.OverflowPolicy.REJECT);
        SseEmitter r1 = new SseEmitter(0L);
        SseEmitter r2 = new SseEmitter(0L);
        SseEmitter r3 = new SseEmitter(0L);
        r1.initialize(new RecordingStream());
        r2.initialize(new RecordingStream());
        r3.initialize(new RecordingStream());

        rejectGroup.add("u1", r1);
        assertThrows(IllegalStateException.class, () -> rejectGroup.add("u1", r2));
        rejectGroup.add("u2", r3); // independent key still allowed
        assertEquals(2, rejectGroup.size());

        SseEmitterGroup<String> evictGroup = new SseEmitterGroup<>(2, SseEmitterGroup.OverflowPolicy.CLOSE_OLDEST);
        SseEmitter e1 = new SseEmitter(0L);
        SseEmitter e2 = new SseEmitter(0L);
        SseEmitter e3 = new SseEmitter(0L);
        SseEmitter other = new SseEmitter(0L);
        e1.initialize(new RecordingStream());
        e2.initialize(new RecordingStream());
        e3.initialize(new RecordingStream());
        other.initialize(new RecordingStream());

        evictGroup.add("u1", e1);
        evictGroup.add("u1", e2);
        evictGroup.add("u2", other);
        evictGroup.add("u1", e3); // evicts oldest for u1 (e1), preserves e2 and u2/other

        assertTrue(e1.isCompleted());
        assertFalse(e2.isCompleted());
        assertFalse(e3.isCompleted());
        assertFalse(other.isCompleted());
        assertEquals(2, evictGroup.size("u1"));
        assertEquals(1, evictGroup.size("u2"));
    }

    @Test
    void testStringifyContextAndCompleteMethods() throws IOException {
        SseEmitterGroup<String> group = new SseEmitterGroup<>();
        StringifyContext stringifyContext = new StringifyContext();
        stringifyContext.setNullWritable(false);
        group.setStringifyContext(stringifyContext);

        RecordingStream stream1 = new RecordingStream();
        RecordingStream stream2 = new RecordingStream();
        SseEmitter e1 = new SseEmitter(0L);
        SseEmitter e2 = new SseEmitter(0L);
        e1.initialize(stream1);
        e2.initialize(stream2);

        group.add("k1", e1);
        group.add("k2", e2);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", "aspectran");
        payload.put("optional", null);
        group.broadcast(payload);

        assertEquals("data:{\"name\":\"aspectran\"}\n\n", stream1.content());
        assertEquals("data:{\"name\":\"aspectran\"}\n\n", stream2.content());

        group.complete("k1");
        assertTrue(e1.isCompleted());
        assertFalse(e2.isCompleted());
        assertEquals(0, group.size("k1"));
        assertEquals(1, group.size("k2"));

        // Already completed emitter must be ignored on add
        group.add("k1", e1);
        assertEquals(0, group.size("k1"));

        group.completeAll();
        assertTrue(e2.isCompleted());
        assertTrue(group.isEmpty());
    }

    @Test
    void testConcurrentAddCompleteAndBroadcast() throws Exception {
        SseEmitterGroup<String> group = new SseEmitterGroup<>(4, SseEmitterGroup.OverflowPolicy.CLOSE_OLDEST);
        int threads = 8;
        int iterations = 100;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            final String key = "user-" + (t % 3);
            executor.submit(() -> {
                try {
                    for (int i = 0; i < iterations; i++) {
                        SseEmitter emitter = new SseEmitter(0L);
                        emitter.initialize(new RecordingStream());
                        group.add(key, emitter);
                        if (i % 5 == 0) {
                            group.send(key, "msg-" + i);
                        }
                        if (i % 3 == 0) {
                            emitter.complete();
                        }
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS));
        executor.shutdown();
        group.completeAll();
        assertTrue(group.isEmpty());
        assertEquals(0, group.size());
    }

    @Test
    void testAddWithInitializerCleansUpOnFailure() throws Exception {
        SseEmitterGroup<String> group = new SseEmitterGroup<>(1, SseEmitterGroup.OverflowPolicy.REJECT);

        // RuntimeException during initialization must remove and complete the emitter
        SseEmitter failedRuntime = new SseEmitter(0L);
        assertThrows(IllegalStateException.class, () -> group.add("u1", failedRuntime, emitter -> {
            emitter.send("early");
            throw new IllegalStateException("db failure");
        }));
        assertTrue(failedRuntime.isCompleted());
        assertEquals(0, group.size("u1"));
        assertTrue(group.isEmpty());

        // Checked IOException during initialization must also clean up cleanly
        SseEmitter failedIo = new SseEmitter(0L);
        RecordingStream brokenStream = new RecordingStream();
        brokenStream.failOnWrite = true;
        failedIo.initialize(brokenStream);
        assertThrows(IOException.class, () -> group.add("u1", failedIo, emitter -> emitter.send("boom")));
        assertTrue(failedIo.isCompleted());
        assertEquals(0, group.size("u1"));

        // Capacity slot for "u1" is free for a subsequent successful add
        SseEmitter ok = group.add("u1", new SseEmitter(0L), emitter -> emitter.send("connected"));
        assertFalse(ok.isCompleted());
        assertEquals(1, group.size("u1"));
        RecordingStream okStream = new RecordingStream();
        ok.initialize(okStream);
        assertEquals("data:connected\n\n", okStream.content());
    }

    private static class RecordingStream implements ResponseStream {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final AtomicBoolean open = new AtomicBoolean(true);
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

}
