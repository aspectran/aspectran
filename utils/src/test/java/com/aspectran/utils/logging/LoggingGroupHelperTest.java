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
package com.aspectran.utils.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Test case for {@link LoggingGroupHelper}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LoggingGroupHelperTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testSetGetAndClear() {
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("jpetstore");
        assertEquals("jpetstore", LoggingGroupHelper.get());

        LoggingGroupHelper.set(null);
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("petclinic");
        assertEquals("petclinic", LoggingGroupHelper.get());

        LoggingGroupHelper.clear();
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testNestedScopeRestoresPreviousGroup() {
        assertNull(LoggingGroupHelper.get());

        try (LoggingGroupHelper.Scope outer = LoggingGroupHelper.scope("outer")) {
            assertEquals("outer", LoggingGroupHelper.get());

            try (LoggingGroupHelper.Scope inner = LoggingGroupHelper.scope("inner")) {
                assertEquals("inner", LoggingGroupHelper.get());

                try (LoggingGroupHelper.Scope cleared = LoggingGroupHelper.scope(null)) {
                    assertNull(LoggingGroupHelper.get());
                }
                assertEquals("inner", LoggingGroupHelper.get());
            }

            assertEquals("outer", LoggingGroupHelper.get());
        }

        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testThreadIsolation() throws InterruptedException {
        LoggingGroupHelper.set("main-group");

        AtomicReference<String> childInitial = new AtomicReference<>("unset");
        AtomicReference<String> childAfterSet = new AtomicReference<>("unset");
        Thread worker = new Thread(() -> {
            childInitial.set(LoggingGroupHelper.get());
            try (LoggingGroupHelper.Scope scope = LoggingGroupHelper.scope("worker-group")) {
                childAfterSet.set(LoggingGroupHelper.get());
            }
        });
        worker.start();
        worker.join();

        assertNull(childInitial.get());
        assertEquals("worker-group", childAfterSet.get());
        assertEquals("main-group", LoggingGroupHelper.get());
    }

}
