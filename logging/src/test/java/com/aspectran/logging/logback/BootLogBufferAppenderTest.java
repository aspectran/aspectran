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
package com.aspectran.logging.logback;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.read.ListAppender;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link BootLogBufferAppender}.
 *
 * <p>Created: 2026-12-29</p>
 */
class BootLogBufferAppenderTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testRingBufferOverflowAndSafetyFlush() {
        LoggerContext context = createLoggerContext();
        Logger logger = context.getLogger("com.aspectran.test");

        BootLogBufferAppender buffer = new BootLogBufferAppender(3);
        buffer.setContext(context);
        buffer.start();

        for (int i = 1; i <= 5; i++) {
            LoggingEvent event = new LoggingEvent("com.aspectran.test", logger, Level.INFO, "msg-" + i, null, null);
            buffer.doAppend(event);
        }

        assertEquals(3, buffer.size());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        buffer.flushTo(new PrintStream(baos, true, StandardCharsets.UTF_8));
        String output = baos.toString(StandardCharsets.UTF_8);

        assertTrue(output.contains("overflowed"));
        assertFalse(output.contains("msg-1"));
        assertFalse(output.contains("msg-2"));
        assertTrue(output.contains("msg-3"));
        assertTrue(output.contains("msg-4"));
        assertTrue(output.contains("msg-5"));
        assertEquals(0, buffer.size());
    }

    @Test
    void testReplayHonorsResolvedLevelAndCapturedGroup() {
        LoggerContext context = createLoggerContext();
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        root.setLevel(Level.TRACE);

        BootLogBufferAppender buffer = new BootLogBufferAppender();
        buffer.setContext(context);
        buffer.start();
        root.addAppender(buffer);

        Logger appLogger = context.getLogger("com.aspectran.sample");
        appLogger.debug("boot-debug-message");
        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("jpetstore")) {
            appLogger.info("boot-info-message");
        }
        assertNull(LoggingGroupHelper.get());

        BootLogBufferAppender.DrainResult drained = buffer.drain();
        root.detachAppender(buffer);
        buffer.stop();

        // Finalize logger levels and attach list appender
        root.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.setContext(context);
        listAppender.start();
        root.addAppender(listAppender);

        int replayed = BootLogBufferAppender.replay(context, drained);
        assertEquals(1, replayed, "DEBUG event should be filtered once root level is INFO");
        assertEquals(1, listAppender.list.size());
        assertEquals("boot-info-message", listAppender.list.get(0).getFormattedMessage());
        assertNull(LoggingGroupHelper.get());
        context.stop();
    }

    private LoggerContext createLoggerContext() {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        context.start();
        return context;
    }

}
