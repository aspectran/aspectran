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
package com.aspectran.web.servlet.service;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.test.web.servlet.ServletWebAspectranTest;
import com.aspectran.test.web.servlet.mock.MockHttpServletRequest;
import com.aspectran.test.web.servlet.mock.MockHttpServletResponse;
import com.aspectran.utils.logging.LoggingGroupHelper;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Concurrency tests for {@link DefaultServletWebService} verifying that
 * {@code AsyncContext.complete()} is not hijacked by the worker thread when
 * {@code AsyncListener.onTimeout} is actively expiring the request.
 *
 * <p>Created: 2026-12-21</p>
 */
@ServletWebAspectranTest(basePackages = "com.aspectran.web.servlet.service")
class DefaultServletWebServiceAsyncTimeoutTest {

    @Test
    void testWorkerInterruptRaceDoesNotPreventTimeoutCompletionOrOverwrite504(
            @NonNull DefaultServletWebService webService) throws Exception {
        TimeoutTestController controller = webService.getActivityContext().getBeanRegistry()
                .getBean(TimeoutTestController.class);
        controller.reset();

        CountDownLatch workerDoneLatch = new CountDownLatch(1);
        CountDownLatch timeoutEnteredSendErrorCheck = new CountDownLatch(1);

        MockHttpServletResponse response = new MockHttpServletResponse() {
            @Override
            public boolean isCommitted() {
                if (timeoutEnteredSendErrorCheck.getCount() > 0) {
                    timeoutEnteredSendErrorCheck.countDown();
                    // Give the interrupted worker thread a window to race toward finally/complete()
                    try {
                        workerDoneLatch.await(50, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.isCommitted();
            }
        };

        JettyStyleAsyncContext asyncContext = new JettyStyleAsyncContext(response);
        MockHttpServletRequest request = new AsyncMockHttpServletRequest(asyncContext, "/async-timeout/slow");
        asyncContext.setRequest(request);

        webService.service(request, response);

        AtomicReference<Throwable> workerError = new AtomicReference<>();
        Thread workerThread = new Thread(() -> {
            try {
                asyncContext.runStartedTask();
            } catch (Throwable t) {
                workerError.set(t);
            } finally {
                workerDoneLatch.countDown();
            }
        }, "async-worker");
        workerThread.start();

        assertTrue(controller.sleepingLatch.await(5, TimeUnit.SECONDS));

        Thread timeoutThread = new Thread(asyncContext::fireTimeout, "async-timeout");
        timeoutThread.start();

        timeoutThread.join(5000);
        workerThread.join(5000);

        assertFalse(timeoutThread.isAlive());
        assertFalse(workerThread.isAlive());
        if (workerError.get() != null) {
            throw new AssertionError(workerError.get());
        }
        assertFalse(asyncContext.workerCompleteRejected.get(),
                "Worker thread must not call AsyncContext.complete() while onTimeout is active");
        assertTrue(asyncContext.completed.get(),
                "onTimeout must complete AsyncContext");
        assertEquals(1, asyncContext.completeCallCount.get());
        assertEquals(504, response.getStatus());
    }

    @Test
    void testTimeoutAfterWorkerRejectedCompleteStillCompletesWithout500(
            @NonNull DefaultServletWebService webService) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        JettyStyleAsyncContext asyncContext = new JettyStyleAsyncContext(response);
        asyncContext.rejectNonTimeoutComplete.set(true);

        MockHttpServletRequest request = new AsyncMockHttpServletRequest(asyncContext, "/async-timeout/fast");
        asyncContext.setRequest(request);

        webService.service(request, response);

        asyncContext.runStartedTask();
        assertTrue(asyncContext.workerCompleteRejected.get());
        assertFalse(asyncContext.completed.get());

        asyncContext.fireTimeout();

        assertTrue(asyncContext.completed.get());
        assertEquals(200, response.getStatus());
        assertEquals("fast-ok", response.getContentAsString());
    }

    @Test
    void testLoggingGroupPropagatedAndClearedInAsyncDispatch(
            @NonNull DefaultServletWebService webService) throws Exception {
        TimeoutTestController controller = webService.getActivityContext().getBeanRegistry()
                .getBean(TimeoutTestController.class);
        controller.reset();

        MockHttpServletResponse response = new MockHttpServletResponse();
        JettyStyleAsyncContext asyncContext = new JettyStyleAsyncContext(response);
        MockHttpServletRequest request = new AsyncMockHttpServletRequest(asyncContext, "/async-timeout/logging-group");
        asyncContext.setRequest(request);

        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("orders")) {
            webService.service(request, response);
        }
        assertNull(LoggingGroupHelper.get());

        AtomicReference<String> afterWorker = new AtomicReference<>("unset");
        Thread workerThread = new Thread(() -> {
            try {
                asyncContext.runStartedTask();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                afterWorker.set(LoggingGroupHelper.get());
            }
        }, "async-logging-worker");
        workerThread.start();
        workerThread.join(5000);

        assertEquals("orders", controller.capturedLoggingGroup.get());
        assertNull(afterWorker.get());
        assertEquals(200, response.getStatus());
        assertEquals("orders", response.getContentAsString());
    }

    @Component
    @Bean
    public static class TimeoutTestController {

        volatile CountDownLatch sleepingLatch = new CountDownLatch(1);
        final AtomicReference<String> capturedLoggingGroup = new AtomicReference<>();

        void reset() {
            sleepingLatch = new CountDownLatch(1);
            capturedLoggingGroup.set(null);
        }

        @RequestToGet(value = "/async-timeout/slow", timeout = 200L)
        @Transform(FormatType.TEXT)
        public String slow() {
            try {
                sleepingLatch.countDown();
                Thread.sleep(5000L);
                return "too-late";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "interrupted";
            }
        }

        @RequestToGet(value = "/async-timeout/fast", timeout = 2000L)
        @Transform(FormatType.TEXT)
        public String fast() {
            return "fast-ok";
        }

        @RequestToGet(value = "/async-timeout/logging-group", timeout = 2000L)
        @Transform(FormatType.TEXT)
        public String loggingGroup() {
            String group = LoggingGroupHelper.get();
            capturedLoggingGroup.set(group);
            return String.valueOf(group);
        }

    }

    private static final class AsyncMockHttpServletRequest extends MockHttpServletRequest {

        private final AsyncContext asyncContext;
        private boolean asyncStarted;

        AsyncMockHttpServletRequest(@NonNull AsyncContext asyncContext, @NonNull String requestURI) {
            this.asyncContext = asyncContext;
            setMethod("GET");
            setRequestURI(requestURI);
        }

        @Override
        public boolean isAsyncSupported() {
            return true;
        }

        @Override
        public boolean isAsyncStarted() {
            return asyncStarted;
        }

        @Override
        public AsyncContext startAsync() throws IllegalStateException {
            asyncStarted = true;
            return asyncContext;
        }

        @Override
        public AsyncContext getAsyncContext() {
            return asyncContext;
        }

    }

    private static final class JettyStyleAsyncContext implements AsyncContext {

        private final MockHttpServletResponse response;
        private final List<AsyncListener> listeners = new CopyOnWriteArrayList<>();
        private final AtomicBoolean completed = new AtomicBoolean(false);
        private final AtomicBoolean workerCompleteRejected = new AtomicBoolean(false);
        private final AtomicBoolean rejectNonTimeoutComplete = new AtomicBoolean(false);
        private final AtomicInteger completeCallCount = new AtomicInteger(0);
        private final AtomicReference<Runnable> startedTask = new AtomicReference<>();
        private final CountDownLatch taskScheduledLatch = new CountDownLatch(1);
        private volatile ServletRequest request;
        private volatile boolean expiring;
        private volatile Thread onTimeoutThread;
        private volatile long timeout;

        JettyStyleAsyncContext(@NonNull MockHttpServletResponse response) {
            this.response = response;
        }

        void setRequest(ServletRequest request) {
            this.request = request;
        }

        void runStartedTask() throws InterruptedException {
            assertTrue(taskScheduledLatch.await(5, TimeUnit.SECONDS));
            Runnable task = startedTask.get();
            if (task != null) {
                task.run();
            }
        }

        void fireTimeout() {
            expiring = true;
            onTimeoutThread = Thread.currentThread();
            try {
                AsyncEvent event = new AsyncEvent(this, request, response);
                for (AsyncListener listener : listeners) {
                    try {
                        listener.onTimeout(event);
                    } catch (IOException ignored) {
                    }
                }
                // Mimic Jetty ServletChannelState.nextAction(): if onTimeout did not complete(),
                // the container overwrites the response with 500 AsyncContext timeout.
                if (!completed.get()) {
                    try {
                        response.sendError(500, "AsyncContext timeout");
                    } catch (IOException ignored) {
                    }
                }
            } finally {
                onTimeoutThread = null;
                expiring = false;
            }
        }

        @Override
        public ServletRequest getRequest() {
            return request;
        }

        @Override
        public ServletResponse getResponse() {
            return response;
        }

        @Override
        public boolean hasOriginalRequestAndResponse() {
            return true;
        }

        @Override
        public void dispatch() {
        }

        @Override
        public void dispatch(String path) {
        }

        @Override
        public void dispatch(ServletContext context, String path) {
        }

        @Override
        public void complete() {
            if ((expiring && Thread.currentThread() != onTimeoutThread) ||
                    (rejectNonTimeoutComplete.get() && Thread.currentThread() != onTimeoutThread)) {
                workerCompleteRejected.set(true);
                throw new IllegalStateException("s=HANDLING rs=EXPIRING");
            }
            if (completed.compareAndSet(false, true)) {
                completeCallCount.incrementAndGet();
            }
        }

        @Override
        public void start(Runnable run) {
            startedTask.set(run);
            taskScheduledLatch.countDown();
        }

        @Override
        public void addListener(AsyncListener listener) {
            listeners.add(listener);
        }

        @Override
        public void addListener(AsyncListener listener, ServletRequest servletRequest, ServletResponse servletResponse) {
            listeners.add(listener);
        }

        @Override
        public <T extends AsyncListener> T createListener(Class<T> clazz) throws ServletException {
            throw new ServletException("Unsupported");
        }

        @Override
        public void setTimeout(long timeout) {
            this.timeout = timeout;
        }

        @Override
        public long getTimeout() {
            return timeout;
        }

    }

}
