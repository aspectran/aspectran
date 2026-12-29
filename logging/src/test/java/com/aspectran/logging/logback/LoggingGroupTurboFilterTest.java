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
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.read.ListAppender;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.utils.apon.AponParseException;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Test cases for {@link LoggingGroupTurboFilter} and child-service configuration merging.
 *
 * <p>Created: 2026-12-29</p>
 */
class LoggingGroupTurboFilterTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testGroupLevelIsolationAndPackageMatching() throws AponParseException {
        LoggerContext context = createLoggerContext();
        Logger rootLogger = context.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.setLevel(Level.INFO);

        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.setContext(context);
        listAppender.start();
        rootLogger.addAppender(listAppender);

        AspectranConfig config = new AspectranConfig("""
                logging: {
                    level: {
                        root: info
                        com.aspectran.mapper: error
                    }
                    groups: {
                        jpetstore: {
                            com.aspectran.mapper: debug
                            com.aspectran.mapper.quiet: warn
                        }
                    }
                }
                """);

        LogbackLoggingConfigurator configurator = new LogbackLoggingConfigurator();
        configurator.configure(context, config, null, null);

        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(context, false);
        assertNotNull(filter);
        assertEquals("DEBUG", filter.getGroupLoggerLevels().get("jpetstore").get("com.aspectran.mapper"));

        Logger productMapper = context.getLogger("com.aspectran.mapper.ProductMapper");
        Logger quietMapper = context.getLogger("com.aspectran.mapper.quiet.HealthMapper");

        // Outside any group: global level ERROR applies
        productMapper.debug("no-group-debug");
        assertEquals(0, listAppender.list.size());

        // Inside petclinic group: global level ERROR still applies
        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("petclinic")) {
            productMapper.debug("petclinic-debug");
        }
        assertEquals(0, listAppender.list.size());

        // Inside jpetstore group: package override DEBUG applies, while quiet subpackage requires WARN
        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("jpetstore")) {
            productMapper.debug("jpetstore-debug");
            quietMapper.info("jpetstore-quiet-info");
            quietMapper.warn("jpetstore-quiet-warn");
        }

        assertEquals(2, listAppender.list.size());
        assertEquals("jpetstore-debug", listAppender.list.get(0).getFormattedMessage());
        assertEquals("jpetstore-quiet-warn", listAppender.list.get(1).getFormattedMessage());

        context.stop();
    }

    @Test
    void testChildConfigurationMergesWithoutOverwritingRoot() throws AponParseException {
        LoggerContext context = createLoggerContext();
        Logger rootLogger = context.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.setLevel(Level.INFO);
        context.getLogger("com.aspectran.shared").setLevel(Level.WARN);

        AspectranConfig childConfig = new AspectranConfig("""
                logging: {
                    level: {
                        root: trace
                        com.aspectran.shared: debug
                        com.aspectran.child.only: debug
                    }
                    groups: {
                        petclinic: {
                            com.aspectran.petclinic: trace
                        }
                    }
                }
                """);

        LogbackLoggingConfigurator configurator = new LogbackLoggingConfigurator();
        configurator.mergeChildConfiguration(context, childConfig);

        assertEquals(Level.INFO, rootLogger.getLevel(), "Child service must not overwrite root level");
        assertEquals(Level.WARN, context.getLogger("com.aspectran.shared").getLevel(),
                "Child service must not overwrite existing explicit logger level");
        assertEquals(Level.DEBUG, context.getLogger("com.aspectran.child.only").getLevel(),
                "Child service should apply non-conflicting package level");

        LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(context, false);
        assertNotNull(filter);
        assertEquals("TRACE", filter.getGroupLoggerLevels().get("petclinic").get("com.aspectran.petclinic"));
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
