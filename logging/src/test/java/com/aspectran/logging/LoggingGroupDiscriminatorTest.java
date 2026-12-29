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
package com.aspectran.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Test cases for {@link LoggingGroupDiscriminator}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LoggingGroupDiscriminatorTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
        MDC.clear();
    }

    @Test
    void testThreadLocalTakesPrecedenceOverMdcAndDefault() {
        LoggingGroupDiscriminator discriminator = createDiscriminator("root");
        LoggingEvent event = createEvent();

        assertEquals("root", discriminator.getDiscriminatingValue(event));

        MDC.put(LoggingGroupHelper.LOGGING_GROUP, "mdc-group");
        LoggingEvent mdcEvent = createEvent();
        assertEquals("mdc-group", discriminator.getDiscriminatingValue(mdcEvent));

        LoggingGroupHelper.set("thread-local-group");
        assertEquals("thread-local-group", discriminator.getDiscriminatingValue(mdcEvent));

        LoggingGroupHelper.clear();
        assertEquals("mdc-group", discriminator.getDiscriminatingValue(mdcEvent));
    }

    private LoggingGroupDiscriminator createDiscriminator(String defaultValue) {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        LoggingGroupDiscriminator discriminator = new LoggingGroupDiscriminator();
        discriminator.setContext(context);
        discriminator.setDefaultValue(defaultValue);
        discriminator.start();
        return discriminator;
    }

    private LoggingEvent createEvent() {
        LoggerFactory.getILoggerFactory();
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        Logger logger = context.getLogger("test.logger");
        LoggingEvent event = new LoggingEvent("test.logger", logger, Level.INFO, "hello", null, null);
        event.setMDCPropertyMap(MDC.getCopyOfContextMap());
        return event;
    }

}
