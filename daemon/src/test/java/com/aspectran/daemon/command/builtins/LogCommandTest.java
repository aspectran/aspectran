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
package com.aspectran.daemon.command.builtins;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingContextManagerSupport;
import com.aspectran.daemon.command.CommandParameters;
import com.aspectran.daemon.command.CommandResult;
import com.aspectran.daemon.command.DaemonCommandRegistry;
import com.aspectran.utils.json.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link LogCommand} in {@code aspectran-daemon}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LogCommandTest {

    private static final String TEST_LOGGER = "com.aspectran.daemon.test.SampleTarget";

    @AfterEach
    void tearDown() {
        LoggingContextManager manager = LoggingContextManagerSupport.find(getClass().getClassLoader());
        if (manager != null) {
            manager.setLoggerLevel(TEST_LOGGER, null);
            manager.resetGroupLoggerLevels(null);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void testDaemonLogCommandJsonAndTextModes() throws Exception {
        DaemonCommandRegistry registry = new DaemonCommandRegistry(null);
        LogCommand command = new LogCommand(registry);

        CommandResult statusResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "status")
                .setParameter("format", "json"));
        assertTrue(statusResult.isSuccess());
        Map<String, Object> statusMap = (Map<String, Object>)JsonParser.parse(statusResult.getResult());
        assertTrue(statusMap.containsKey("engineMode"));

        CommandResult setResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "set")
                .setParameter("loggerName", TEST_LOGGER)
                .setParameter("level", "debug")
                .setParameter("format", "json"));
        assertTrue(setResult.isSuccess());
        Logger logbackLogger = (Logger)LoggerFactory.getLogger(TEST_LOGGER);
        assertEquals(Level.DEBUG, logbackLogger.getLevel());

        CommandResult getResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "get")
                .setParameter("loggerName", TEST_LOGGER));
        assertTrue(getResult.isSuccess());
        assertTrue(getResult.getResult().contains("Configured Level: DEBUG"));

        CommandResult groupSetResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "group-set")
                .setParameter("groupName", "petclinic")
                .setParameter("loggerName", TEST_LOGGER)
                .setParameter("level", "trace")
                .setParameter("format", "json"));
        assertTrue(groupSetResult.isSuccess());
        Map<String, Object> groupSetMap = (Map<String, Object>)JsonParser.parse(groupSetResult.getResult());
        assertTrue(Boolean.TRUE.equals(groupSetMap.get("updated")));

        CommandResult groupResetResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "group-reset")
                .setParameter("groupName", "petclinic"));
        assertTrue(groupResetResult.isSuccess());

        CommandResult resetResult = command.execute(new CommandParameters()
                .setCommandName("log")
                .setParameter("mode", "reset")
                .setParameter("loggerName", TEST_LOGGER));
        assertTrue(resetResult.isSuccess());
        assertNull(logbackLogger.getLevel());
    }

}
