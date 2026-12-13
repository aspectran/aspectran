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
import com.aspectran.core.adapter.DefaultResponseAdapter;
import com.aspectran.utils.ObjectUtils;
import com.aspectran.utils.StringifyContext;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link SseEmitter}, {@link SseEventBuilder}, and {@link DefaultSseEventBuilder}.
 */
class SseEmitterTest {

    @Test
    void testEventBuilderFormatting() {
        byte[] frame1 = SseEmitter.event()
                .id("42")
                .name("notification")
                .reconnectTime(3000L)
                .data("hello\nworld")
                .build();
        assertEquals("id:42\nevent:notification\nretry:3000\ndata:hello\ndata:world\n\n",
                new String(frame1, StandardCharsets.UTF_8));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("count", 1);
        payload.put("ok", true);
        byte[] frame2 = SseEmitter.event()
                .name("json")
                .data(payload)
                .build();
        assertEquals("event:json\ndata:{\"count\":1,\"ok\":true}\n\n",
                new String(frame2, StandardCharsets.UTF_8));

        byte[] commentFrame = SseEmitter.event()
                .comment("keep-alive")
                .build();
        assertEquals(":keep-alive\n\n", new String(commentFrame, StandardCharsets.UTF_8));

        byte[] sanitized = SseEmitter.event()
                .id("1\r\n2")
                .name("ev\nname")
                .data("text", MediaType.TEXT_PLAIN)
                .build();
        assertEquals("id:12\nevent:evname\ndata:text\n\n",
                new String(sanitized, StandardCharsets.UTF_8));
    }

    @Test
    void testPrepareSetsExpectedHeaders() {
        RecordingResponseAdapter adapter = new RecordingResponseAdapter();
        SseEmitter emitter = new SseEmitter(5000L);
        emitter.prepare(adapter);

        assertEquals(SseEmitter.TEXT_EVENT_STREAM, adapter.contentType);
        assertEquals("UTF-8", adapter.encoding);
        assertEquals("no-cache", adapter.headers.get(HttpHeaders.CACHE_CONTROL));
        assertEquals("no", adapter.headers.get(HttpHeaders.X_ACCEL_BUFFERING));
        assertEquals(5000L, emitter.getTimeout());
    }

    @Test
    void testEarlySendAndCompleteBeforeInitialize() throws IOException {
        SseEmitter emitter = new SseEmitter();
        assertFalse(emitter.isInitialized());
        assertFalse(emitter.sendHeartbeat()); // no-op before initialization
        emitter.send("first");
        emitter.send(SseEmitter.event().name("second").data("payload"));
        emitter.complete();
        assertTrue(emitter.isCompleted());

        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);

        assertEquals("data:first\n\nevent:second\ndata:payload\n\n", stream.content());
        assertTrue(stream.completed.get());
        assertFalse(stream.isOpen());
        assertFalse(emitter.isInitialized());
    }

    @Test
    void testCallbacksFireOnceAndSupportMultipleListeners() throws IOException {
        SseEmitter emitter = new SseEmitter();
        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);
        assertTrue(emitter.isInitialized());

        AtomicInteger completionCount1 = new AtomicInteger();
        AtomicInteger completionCount2 = new AtomicInteger();
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        emitter.onCompletion(completionCount1::incrementAndGet);
        emitter.onCompletion(completionCount2::incrementAndGet);
        emitter.onTimeout(() -> timedOut.set(true));
        emitter.onError(errorRef::set);

        emitter.send("msg1");
        emitter.complete();
        emitter.complete(); // idempotent
        stream.fireClose(); // duplicate close notification

        assertEquals(1, completionCount1.get());
        assertEquals(1, completionCount2.get());
        assertFalse(timedOut.get());
        assertTrue(emitter.isCompleted());
        assertFalse(emitter.isInitialized());
        assertEquals("data:msg1\n\n", stream.content());
        assertThrows(IllegalStateException.class, () -> emitter.send("after-complete"));
        assertFalse(emitter.sendHeartbeat());

        // Late onCompletion registration fires once for the newly registered listener only
        AtomicInteger lateCount = new AtomicInteger();
        emitter.onCompletion(lateCount::incrementAndGet);
        assertEquals(1, lateCount.get());
        assertEquals(1, completionCount1.get());
        assertEquals(1, completionCount2.get());
    }

    @Test
    void testTimeoutAndErrorCallbacks() {
        SseEmitter emitter1 = new SseEmitter(1000L);
        InMemoryResponseStream stream1 = new InMemoryResponseStream();
        try {
            emitter1.initialize(stream1);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        AtomicInteger completionCount = new AtomicInteger();
        AtomicInteger timeoutCount1 = new AtomicInteger();
        AtomicInteger timeoutCount2 = new AtomicInteger();
        emitter1.onTimeout(timeoutCount1::incrementAndGet);
        emitter1.onTimeout(timeoutCount2::incrementAndGet);
        emitter1.onCompletion(completionCount::incrementAndGet);

        stream1.fireTimeout();
        stream1.fireTimeout(); // duplicate
        assertEquals(1, timeoutCount1.get());
        assertEquals(1, timeoutCount2.get());
        assertEquals(1, completionCount.get());

        SseEmitter emitter2 = new SseEmitter();
        InMemoryResponseStream stream2 = new InMemoryResponseStream();
        try {
            emitter2.initialize(stream2);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        AtomicReference<Throwable> errorRef1 = new AtomicReference<>();
        AtomicReference<Throwable> errorRef2 = new AtomicReference<>();
        AtomicInteger completionCount2 = new AtomicInteger();
        emitter2.onError(errorRef1::set);
        emitter2.onError(errorRef2::set);
        emitter2.onCompletion(completionCount2::incrementAndGet);

        RuntimeException boom = new RuntimeException("boom");
        emitter2.completeWithError(boom);
        assertEquals(boom, errorRef1.get());
        assertEquals(boom, errorRef2.get());
        assertEquals(1, completionCount2.get());
        assertEquals(boom, stream2.error.get());
    }

    @Test
    void testSendHeartbeatAndLastSentTime() throws Exception {
        SseEmitter emitter = new SseEmitter();
        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);

        long t0 = emitter.getLastSentTimeNanos();
        Thread.sleep(5);
        assertTrue(emitter.sendHeartbeat());
        long t1 = emitter.getLastSentTimeNanos();
        assertTrue(t1 > t0);
        assertEquals(":\n\n", stream.content());

        byte[] customPing = SseEmitter.event().comment("ping").build();
        assertTrue(emitter.sendHeartbeat(customPing));
        assertEquals(":\n\n:ping\n\n", stream.content());
    }

    @Test
    void testConcurrentSends() throws Exception {
        SseEmitter emitter = new SseEmitter();
        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);

        int threads = 8;
        int perThread = 25;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int tid = t;
            executor.submit(() -> {
                try {
                    for (int i = 0; i < perThread; i++) {
                        emitter.send("t" + tid + "-" + i);
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        executor.shutdown();
        emitter.complete();

        String content = stream.content();
        for (int t = 0; t < threads; t++) {
            for (int i = 0; i < perThread; i++) {
                assertTrue(content.contains("data:t" + t + "-" + i + "\n\n"));
            }
        }
    }

    @Test
    void testSendPreEncodedFrameBeforeAndAfterInitialize() throws Exception {
        byte[] preEncoded = SseEmitter.event()
                .id("10")
                .name("batch")
                .data("payload")
                .build();

        SseEmitter emitter = new SseEmitter();
        emitter.send(preEncoded);
        assertEquals(0, SseEmitter.event().build().length);
        emitter.send(new byte[0]); // empty frame ignored

        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);
        emitter.send(preEncoded);

        String expected = "id:10\nevent:batch\ndata:payload\n\n";
        assertEquals(expected + expected, stream.content());
    }

    @Test
    void testStringifyContextWithEventBuildersAndSendConsumer() throws IOException {
        StringifyContext stringifyContext = new StringifyContext();
        stringifyContext.setNullWritable(false);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", "aspectran");
        payload.put("optional", null);

        byte[] staticFrame = SseEmitter.event(stringifyContext)
                .name("static")
                .data(payload)
                .build();
        assertEquals("event:static\ndata:{\"name\":\"aspectran\"}\n\n",
                new String(staticFrame, StandardCharsets.UTF_8));

        SseEmitter emitter = new SseEmitter();
        emitter.setStringifyContext(stringifyContext);
        InMemoryResponseStream stream = new InMemoryResponseStream();
        emitter.initialize(stream);

        emitter.send(event -> event.id("1").name("custom").data(payload));
        emitter.send(emitter.createEventBuilder().name("builder").data(payload));

        assertEquals(
                "id:1\nevent:custom\ndata:{\"name\":\"aspectran\"}\n\n" +
                "event:builder\ndata:{\"name\":\"aspectran\"}\n\n",
                stream.content());
    }

    @Test
    void testToStringFormat() {
        SseEmitter defaultEmitter = new SseEmitter();
        assertEquals(ObjectUtils.simpleIdentityToString(defaultEmitter) + " {}",
                defaultEmitter.toString());

        SseEmitter emitter = new SseEmitter(0L);
        assertEquals(ObjectUtils.simpleIdentityToString(emitter) + " {timeout=0}",
                emitter.toString());

        emitter.complete();
        assertEquals(ObjectUtils.simpleIdentityToString(emitter) + " {timeout=0, completed=true}",
                emitter.toString());
    }

    private static class RecordingResponseAdapter extends DefaultResponseAdapter {
        final Map<String, String> headers = new LinkedHashMap<>();
        String contentType;
        String encoding;

        RecordingResponseAdapter() {
            super(null);
        }

        @Override
        public void setHeader(String name, String value) {
            headers.put(name, value);
        }

        @Override
        public void setContentType(String contentType) {
            this.contentType = contentType;
        }

        @Override
        public void setEncoding(String encoding) {
            this.encoding = encoding;
        }
    }

    private static class InMemoryResponseStream implements ResponseStream {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final AtomicBoolean open = new AtomicBoolean(true);
        final AtomicBoolean completed = new AtomicBoolean(false);
        final AtomicReference<Throwable> error = new AtomicReference<>();
        final List<Runnable> closeCallbacks = new ArrayList<>();
        final List<Runnable> timeoutCallbacks = new ArrayList<>();
        final List<Consumer<Throwable>> errorCallbacks = new ArrayList<>();

        @Override
        public synchronized void write(byte[] data) throws IOException {
            if (!open.get()) {
                throw new IOException("closed");
            }
            out.write(data);
        }

        @Override
        public synchronized void flush() throws IOException {
            out.flush();
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                completed.set(true);
                fireClose();
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                error.set(cause);
                for (Consumer<Throwable> cb : errorCallbacks) {
                    cb.accept(cause);
                }
                fireClose();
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
            timeoutCallbacks.add(callback);
        }

        @Override
        public void onError(Consumer<Throwable> callback) {
            errorCallbacks.add(callback);
        }

        void fireClose() {
            for (Runnable cb : closeCallbacks) {
                cb.run();
            }
        }

        void fireTimeout() {
            for (Runnable cb : timeoutCallbacks) {
                cb.run();
            }
        }

        String content() {
            return out.toString(StandardCharsets.UTF_8);
        }
    }

}
