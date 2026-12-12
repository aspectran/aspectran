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
package com.aspectran.core.activity.response.stream;

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.core.activity.CoreActivity;
import com.aspectran.core.adapter.DefaultResponseAdapter;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.TransletRule;
import com.aspectran.core.context.rule.type.ResponseType;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link StreamingResponse}, {@link StreamingResponder}, and
 * annotated parser / {@link CoreActivity} streaming lifecycle integration.
 */
@AspectranTest(
        basePackages = "com.aspectran.core.activity.response.stream"
)
class StreamingResponseTest {

    @Test
    void testAnnotatedConfigDetectsStreamingResponder(@NonNull ActivityContext context) {
        TransletRule rule = context.getTransletRuleRegistry().getTransletRule("/stream/ok");
        assertNotNull(rule);
        assertNotNull(rule.getResponseRule());
        assertEquals(ResponseType.STREAM, rule.getResponseRule().getResponseType());
    }

    @Test
    void testStreamingLifecycleSkipsCommitAndKeepsStreamOpen(@NonNull ActivityContext context) throws Exception {
        StreamingTestAdapter adapter = new StreamingTestAdapter();
        TestCoreActivity activity = new TestCoreActivity(context, adapter);
        activity.prepare("/stream/ok");
        activity.perform();

        assertFalse(adapter.committed.get(), "commit() must be skipped for streaming responses");
        assertTrue(adapter.isStreaming());
        assertNotNull(adapter.stream);
        assertTrue(adapter.stream.isOpen());
        assertEquals("hello\n", adapter.stream.content());

        adapter.stream.write("world\n".getBytes(StandardCharsets.UTF_8));
        adapter.stream.complete();
        assertEquals("hello\nworld\n", adapter.stream.content());
        assertFalse(adapter.stream.isOpen());
    }

    @Test
    void testStreamingUnsupportedAdapterThrowsException(@NonNull ActivityContext context) throws Exception {
        DefaultResponseAdapter unsupportedAdapter = new DefaultResponseAdapter(null);
        TestCoreActivity activity = new TestCoreActivity(context, unsupportedAdapter);
        activity.prepare("/stream/ok");

        ActivityPerformException ex = assertThrows(ActivityPerformException.class, activity::perform);
        assertTrue(ex.getCause() instanceof UnsupportedOperationException,
                () -> "Unexpected cause: " + ex.getCause());
    }

    @Test
    void testPostStreamInitFailureCompletesStreamWithError(@NonNull ActivityContext context) throws Exception {
        StreamingTestAdapter adapter = new StreamingTestAdapter();
        TestCoreActivity activity = new TestCoreActivity(context, adapter);
        activity.prepare("/stream/init-fail");
        // Post-stream failure should not re-throw into server error-page rendering
        activity.perform();

        assertFalse(adapter.committed.get());
        assertNotNull(adapter.stream);
        assertFalse(adapter.stream.isOpen());
        assertNotNull(adapter.stream.error.get());
    }

    @Test
    void testStreamTimeoutFallsBackToTransletRuleTimeout(@NonNull ActivityContext context) throws Exception {
        StreamingTestAdapter adapter = new StreamingTestAdapter();
        TestCoreActivity activity = new TestCoreActivity(context, adapter);
        activity.prepare("/stream/timeout-fallback");
        assertTrue(activity.isAsync());
        assertEquals(1234L, activity.getTimeout());
        activity.perform();

        assertEquals(1234L, adapter.openedTimeout);
    }

    @Test
    void testResponderTimeoutOverridesTransletRuleTimeout(@NonNull ActivityContext context) throws Exception {
        StreamingTestAdapter adapter = new StreamingTestAdapter();
        TestCoreActivity activity = new TestCoreActivity(context, adapter);
        activity.prepare("/stream/timeout-override");
        assertEquals(1234L, activity.getTimeout());
        activity.perform();

        assertEquals(500L, adapter.openedTimeout);
    }

    private static class TestCoreActivity extends CoreActivity {
        TestCoreActivity(ActivityContext context, ResponseAdapter responseAdapter) {
            super(context);
            setResponseAdapter(responseAdapter);
        }
    }

    private static class StreamingTestAdapter extends DefaultResponseAdapter {
        final AtomicBoolean committed = new AtomicBoolean(false);
        TestResponseStream stream;
        Long openedTimeout;

        StreamingTestAdapter() {
            super(null);
        }

        @Override
        public boolean isStreamingSupported() {
            return true;
        }

        @Override
        public ResponseStream openStream(@Nullable Long timeout) {
            this.openedTimeout = timeout;
            this.stream = new TestResponseStream();
            return this.stream;
        }

        @Override
        public boolean isStreaming() {
            return (this.stream != null);
        }

        @Override
        public ResponseStream getResponseStream() {
            return this.stream;
        }

        @Override
        public void commit() {
            committed.set(true);
        }
    }

    private static class TestResponseStream implements ResponseStream {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final AtomicBoolean open = new AtomicBoolean(true);
        final AtomicReference<Throwable> error = new AtomicReference<>();
        final List<Runnable> closeCallbacks = new ArrayList<>();
        final List<Consumer<Throwable>> errorCallbacks = new ArrayList<>();

        @Override
        public void write(byte[] data) throws IOException {
            out.write(data);
        }

        @Override
        public void flush() {
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                closeCallbacks.forEach(Runnable::run);
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                error.set(cause);
                errorCallbacks.forEach(cb -> cb.accept(cause));
                closeCallbacks.forEach(Runnable::run);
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
            errorCallbacks.add(callback);
        }

        String content() {
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    @Component
    @Bean
    public static class SampleStreamingBean {

        @RequestToGet("/stream/ok")
        public StreamingResponder ok() {
            return new StreamingResponder() {
                @Override
                public Long getTimeout() {
                    return null;
                }

                @Override
                public void prepare(ResponseAdapter responseAdapter) {
                    responseAdapter.setContentType("text/plain");
                }

                @Override
                public void initialize(ResponseStream stream) throws IOException {
                    stream.write("hello\n".getBytes(StandardCharsets.UTF_8));
                    stream.flush();
                }
            };
        }

        @RequestToGet("/stream/init-fail")
        public StreamingResponder initFail() {
            return new StreamingResponder() {
                @Override
                public Long getTimeout() {
                    return null;
                }

                @Override
                public void prepare(ResponseAdapter responseAdapter) {
                }

                @Override
                public void initialize(ResponseStream stream) throws IOException {
                    throw new IOException("init failed");
                }
            };
        }

        @RequestToGet(value = "/stream/timeout-fallback", async = true, timeout = 1234L)
        public StreamingResponder timeoutFallback() {
            return ok();
        }

        @RequestToGet(value = "/stream/timeout-override", timeout = 1234L)
        public StreamingResponder timeoutOverride() {
            return new StreamingResponder() {
                @Override
                public Long getTimeout() {
                    return 500L;
                }

                @Override
                public void prepare(ResponseAdapter responseAdapter) {
                }

                @Override
                public void initialize(ResponseStream stream) {
                }
            };
        }

    }

}
