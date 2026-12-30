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
package com.aspectran.shell.command.builtins;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingContextManagerSupport;
import com.aspectran.shell.command.CommandLineParser;
import com.aspectran.shell.command.TestShellCommander;
import com.aspectran.shell.console.DefaultShellConsole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link LogCommand} in {@code aspectran-shell}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LogCommandTest {

    private static final String TEST_LOGGER = "com.aspectran.shell.test.SampleTarget";

    @AfterEach
    void tearDown() {
        LoggingContextManager manager = LoggingContextManagerSupport.find(getClass().getClassLoader());
        if (manager != null) {
            manager.setLoggerLevel(TEST_LOGGER, null);
            manager.resetGroupLoggerLevels(null);
        }
    }

    @Test
    void testLogStatusListSetResetAndGroupCommands() throws Exception {
        CapturingShellConsole console = new CapturingShellConsole();
        TestShellCommander commander = new TestShellCommander();
        LogCommand command = new LogCommand(commander.getCommandRegistry());

        execute(command, console, "log status");
        assertTrue(console.takeOutput().contains("Engine Mode"));

        execute(command, console, "log set " + TEST_LOGGER + " debug");
        Logger logbackLogger = (Logger)LoggerFactory.getLogger(TEST_LOGGER);
        assertEquals(Level.DEBUG, logbackLogger.getLevel());
        assertTrue(console.takeOutput().contains("DEBUG"));

        execute(command, console, "log get " + TEST_LOGGER);
        assertTrue(console.takeOutput().contains("Configured Level: DEBUG"));

        execute(command, console, "log list SampleTarget");
        assertTrue(console.takeOutput().contains(TEST_LOGGER));

        execute(command, console, "log reset " + TEST_LOGGER);
        assertNull(logbackLogger.getLevel());
        console.takeOutput();

        execute(command, console, "log -l SampleTarget");
        assertFalse(console.takeOutput().contains(TEST_LOGGER));

        execute(command, console, "log -la SampleTarget");
        assertTrue(console.takeOutput().contains(TEST_LOGGER));

        execute(command, console, "log --list-all SampleTarget");
        assertTrue(console.takeOutput().contains(TEST_LOGGER));

        execute(command, console, "log list-all SampleTarget");
        assertTrue(console.takeOutput().contains(TEST_LOGGER));

        execute(command, console, "log group set jpetstore " + TEST_LOGGER + " trace");
        assertTrue(console.takeOutput().contains("[group=jpetstore]"));

        execute(command, console, "log group list");
        assertTrue(console.takeOutput().contains("jpetstore"));

        execute(command, console, "log group reset jpetstore");
        assertTrue(console.takeOutput().contains("Cleared overrides for logging group: jpetstore"));
    }

    private void execute(LogCommand command, DefaultShellConsole console, String line) throws Exception {
        CommandLineParser parser = new CommandLineParser(line);
        command.execute(parser.parseOptions(command.getOptions()), console);
    }

    private static class CapturingShellConsole extends DefaultShellConsole {

        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void write(String str) {
            buffer.append(str);
        }

        @Override
        public void write(String format, Object... args) {
            buffer.append(String.format(format, args));
        }

        @Override
        public void writeLine(String str) {
            buffer.append(str).append('\n');
        }

        @Override
        public void writeLine(String format, Object... args) {
            buffer.append(String.format(format, args)).append('\n');
        }

        @Override
        public void writeLine() {
            buffer.append('\n');
        }

        @Override
        public void writeError(String str) {
            buffer.append("[ERR] ").append(str).append('\n');
        }

        String takeOutput() {
            String out = buffer.toString();
            buffer.setLength(0);
            return out;
        }

    }

}
