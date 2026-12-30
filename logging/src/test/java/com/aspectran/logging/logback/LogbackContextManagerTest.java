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
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.logging.LoggerInfo;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingContextManagerSupport;
import com.aspectran.core.context.logging.LoggingStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link LogbackContextManager}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LogbackContextManagerTest {

    @Test
    void testServiceLoaderDiscovery() {
        LoggingContextManager manager = LoggingContextManagerSupport.find(getClass().getClassLoader());
        assertNotNull(manager);
        assertInstanceOf(LogbackContextManager.class, manager);
    }

    @Test
    void testLoggerLifecycleAndGroupOverrides(@TempDir Path tempDir) {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        context.start();

        AspectranConfig config = new AspectranConfig();
        config.touchContextConfig().setBasePath(tempDir.toFile().getAbsolutePath());
        config.touchLoggingConfig().setLoggerLevel("com.aspectran.runtime.test", "warn");

        LogbackAppenderFactory.configure(context, config);
        context.putObject(LogbackLoggingConfigurator.ENGINE_MODE_KEY, "PROGRAMMATIC");
        context.putObject(LogbackLoggingConfigurator.REPLAYED_COUNT_KEY, 7);

        LogbackContextManager manager = new LogbackContextManager();

        LoggingStatus status = manager.getStatus(context);
        assertEquals("PROGRAMMATIC", status.engineMode());
        assertEquals(7, status.replayedBootEventCount());
        assertTrue(status.activeAppenders().contains(LogbackAppenderFactory.SIFT_APPENDER_NAME));

        List<LoggerInfo> filtered = manager.getLoggers(context, "runtime.test", true);
        assertEquals(1, filtered.size());
        assertEquals("WARN", filtered.get(0).configuredLevel());
        assertEquals("WARN", filtered.get(0).initialLevel());

        assertTrue(manager.setLoggerLevel(context, "com.aspectran.runtime.test", "debug"));
        LoggerInfo updated = manager.getLogger(context, "com.aspectran.runtime.test");
        assertNotNull(updated);
        assertEquals("DEBUG", updated.effectiveLevel());
        assertEquals("WARN", updated.initialLevel());

        // Switching an initially configured logger to INHERIT leaves it visible with initialLevel preserved
        assertTrue(manager.setLoggerLevel(context, "com.aspectran.runtime.test", null));
        LoggerInfo inherited = manager.getLogger(context, "com.aspectran.runtime.test");
        assertNotNull(inherited);
        assertNull(inherited.configuredLevel());
        assertEquals("INFO", inherited.effectiveLevel());
        assertEquals("WARN", inherited.initialLevel());
        assertEquals(1, manager.getLoggers(context, "runtime.test", true).size());

        // Reset restores the logger back to its initial configured level
        assertTrue(manager.resetLoggerLevel(context, "com.aspectran.runtime.test"));
        LoggerInfo restored = manager.getLogger(context, "com.aspectran.runtime.test");
        assertNotNull(restored);
        assertEquals("WARN", restored.configuredLevel());
        assertEquals("WARN", restored.effectiveLevel());

        // ROOT can also be reset back to its initial level
        assertTrue(manager.setLoggerLevel(context, "root", "debug"));
        assertEquals(Level.DEBUG, context.getLogger(Logger.ROOT_LOGGER_NAME).getLevel());
        assertTrue(manager.resetLoggerLevel(context, "root"));
        assertEquals(Level.INFO, context.getLogger(Logger.ROOT_LOGGER_NAME).getLevel());

        // A logger without an initial level returns to inherited and leaves configuredOnly
        assertTrue(manager.setLoggerLevel(context, "com.aspectran.runtime.dynamic", "trace"));
        assertEquals(1, manager.getLoggers(context, "runtime.dynamic", true).size());
        assertTrue(manager.resetLoggerLevel(context, "com.aspectran.runtime.dynamic"));
        assertEquals(0, manager.getLoggers(context, "runtime.dynamic", true).size());

        assertFalse(manager.setLoggerLevel(context, "root", "reset"));
        assertThrows(IllegalArgumentException.class,
                () -> manager.setLoggerLevel(context, "com.aspectran.runtime.test", "BOGUS"));

        assertTrue(manager.setGroupLoggerLevel(context, "jpetstore", "com.aspectran.mapper", "trace"));
        Map<String, Map<String, String>> groups = manager.getGroupLoggerLevels(context);
        assertEquals("TRACE", groups.get("jpetstore").get("com.aspectran.mapper"));

        assertTrue(manager.resetGroupLoggerLevels(context, "jpetstore"));
        assertTrue(manager.getGroupLoggerLevels(context).isEmpty());

        assertEquals(Level.INFO, context.getLogger(Logger.ROOT_LOGGER_NAME).getLevel());
        context.stop();
    }

}
