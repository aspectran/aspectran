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
package com.aspectran.core.component.bean.async;

import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases verifying logging group propagation in {@link SimpleAsyncTaskExecutor}.
 *
 * <p>Created: 2026-12-29</p>
 */
class SimpleAsyncTaskExecutorLoggingGroupTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testLoggingGroupPropagatedToAsyncThread() throws Exception {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("async-log-test-");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> capturedGroup = new AtomicReference<>();

        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("orders")) {
            executor.execute(() -> {
                capturedGroup.set(LoggingGroupHelper.get());
                latch.countDown();
            });
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals("orders", capturedGroup.get());
        assertNull(LoggingGroupHelper.get());
        executor.close();
    }

}
