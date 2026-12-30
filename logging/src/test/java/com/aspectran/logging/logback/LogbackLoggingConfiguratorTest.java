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
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.Configurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.read.ListAppender;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.LoggingConfig;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.core.context.logging.LoggingConfigurator;
import com.aspectran.core.service.DefaultCoreService;
import com.aspectran.utils.SystemUtils;
import com.aspectran.utils.apon.AponParseException;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link AspectranLogbackConfigurator}, {@link LogbackAppenderFactory},
 * {@link LogbackLoggingConfigurator}, and {@link LoggingGroupConverter}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LogbackLoggingConfiguratorTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
        SystemUtils.clearProperty(AspectranConfig.BASE_PATH_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.LOGS_DIR_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.LOG_CHARSET_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.LOGGING_CONSOLE_PROPERTY);
    }

    @Test
    void testServiceLoaderDiscovery() {
        boolean foundCoreSpi = false;
        for (LoggingConfigurator configurator : ServiceLoader.load(LoggingConfigurator.class)) {
            if (configurator instanceof LogbackLoggingConfigurator) {
                foundCoreSpi = true;
                break;
            }
        }
        assertTrue(foundCoreSpi, "LogbackLoggingConfigurator should be registered via ServiceLoader");

        boolean foundLogbackSpi = false;
        for (Configurator configurator : ServiceLoader.load(Configurator.class)) {
            if (configurator instanceof AspectranLogbackConfigurator) {
                foundLogbackSpi = true;
                break;
            }
        }
        assertTrue(foundLogbackSpi, "AspectranLogbackConfigurator should be registered via ServiceLoader");
    }

    @Test
    void testZeroXmlBootBufferingAndReplayToResolvedDirs(@TempDir Path tempDir)
            throws IOException, AponParseException {
        File baseDir = tempDir.toFile();
        File logsDir = new File(baseDir, "custom-logs");
        File archivedDir = new File(logsDir, "archived");
        System.setProperty(AspectranConfig.BASE_PATH_PROPERTY, baseDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGS_DIR_PROPERTY, logsDir.getAbsolutePath());
        System.setProperty(AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY, archivedDir.getAbsolutePath());

        LoggerContext loggerContext = createLoggerContext();
        AspectranLogbackConfigurator bootConfigurator = new AspectranLogbackConfigurator();
        bootConfigurator.setContext(loggerContext);
        Configurator.ExecutionStatus status = bootConfigurator.configure(loggerContext);
        assertEquals(Configurator.ExecutionStatus.DO_NOT_INVOKE_NEXT_IF_ANY, status);

        // Log files must NOT exist yet during early boot
        assertFalse(logsDir.exists());

        Logger demoLogger = loggerContext.getLogger("com.aspectran.demo.SampleService");
        demoLogger.debug("early-debug-before-config");
        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("jpetstore")) {
            demoLogger.info("early-jpetstore-info");
        }
        demoLogger.info("early-root-info");

        AspectranConfig aspectranConfig = new AspectranConfig("""
                logging: {
                    console: false
                    level: {
                        root: info
                        com.aspectran.demo: debug
                    }
                }
                """);

        LogbackLoggingConfigurator loggingConfigurator = new LogbackLoggingConfigurator();
        loggingConfigurator.configure(loggerContext, aspectranConfig, null, null);

        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        assertNull(rootLogger.getAppender(BootLogBufferAppender.APPENDER_NAME));
        assertNotNull(rootLogger.getAppender(LogbackAppenderFactory.SIFT_APPENDER_NAME));
        assertNull(rootLogger.getAppender(LogbackAppenderFactory.CONSOLE_APPENDER_NAME));

        // Additional runtime logs after configuration commit
        loggerContext.getLogger("com.aspectran.core.scheduler.activity").debug("scheduler-activity-log");
        loggerContext.getLogger("io.undertow.accesslog").info("GET /home 200");

        loggerContext.stop();

        String rootLog = Files.readString(new File(logsDir, "root.log").toPath(), StandardCharsets.UTF_8);
        String jpetstoreLog = Files.readString(new File(logsDir, "jpetstore.log").toPath(), StandardCharsets.UTF_8);
        String schedulerLog = Files.readString(new File(logsDir, "root-scheduler.log").toPath(), StandardCharsets.UTF_8);
        String accessLog = Files.readString(new File(logsDir, "root-access.log").toPath(), StandardCharsets.UTF_8);

        assertTrue(rootLog.contains("early-debug-before-config"));
        assertTrue(rootLog.contains("early-root-info"));
        assertFalse(rootLog.contains("early-jpetstore-info"));
        assertTrue(jpetstoreLog.contains("early-jpetstore-info"));
        assertTrue(schedulerLog.contains("scheduler-activity-log"));
        assertTrue(accessLog.contains("GET /home 200"));
    }

    @Test
    void testExternalXmlConfigAndLevelOverrides(@TempDir Path tempDir) throws IOException {
        File xmlFile = tempDir.resolve("custom-logback.xml").toFile();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <configuration>
                    <appender name="LIST" class="ch.qos.logback.core.read.ListAppender"/>
                    <root level="info">
                        <appender-ref ref="LIST"/>
                    </root>
                </configuration>
                """;
        Files.writeString(xmlFile.toPath(), xml, StandardCharsets.UTF_8);

        LoggerContext loggerContext = createLoggerContext();
        AspectranLogbackConfigurator bootConfigurator = new AspectranLogbackConfigurator();
        bootConfigurator.setContext(loggerContext);
        bootConfigurator.configure(loggerContext);

        Logger customLogger = loggerContext.getLogger("com.aspectran.custom.XmlTarget");
        customLogger.debug("buffered-xml-debug");

        AspectranConfig aspectranConfig = new AspectranConfig();
        LoggingConfig loggingConfig = aspectranConfig.touchLoggingConfig();
        loggingConfig.setConfig(xmlFile.toURI().toString());
        loggingConfig.setLoggerLevel("com.aspectran.custom", "debug");

        LogbackLoggingConfigurator configurator = new LogbackLoggingConfigurator();
        configurator.configure(loggerContext, aspectranConfig, null, null);

        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        @SuppressWarnings("unchecked")
        ListAppender<ILoggingEvent> listAppender = (ListAppender<ILoggingEvent>)rootLogger.getAppender("LIST");
        assertNotNull(listAppender);
        assertEquals(1, listAppender.list.size());
        assertEquals("buffered-xml-debug", listAppender.list.get(0).getFormattedMessage());
    }

    @Test
    void testPreserveExistingXmlAppendersWhenNoBootBuffer(@TempDir Path tempDir) {
        LoggerContext loggerContext = createLoggerContext();
        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.setLevel(Level.INFO);

        ListAppender<ILoggingEvent> existingAppender = new ListAppender<>();
        existingAppender.setContext(loggerContext);
        existingAppender.setName("EXISTING");
        existingAppender.start();
        rootLogger.addAppender(existingAppender);

        AspectranConfig aspectranConfig = new AspectranConfig();
        aspectranConfig.touchLoggingConfig().setLoggerLevel("com.aspectran.legacy", "trace");

        LogbackLoggingConfigurator configurator = new LogbackLoggingConfigurator();
        configurator.configure(loggerContext, aspectranConfig, null, null);

        assertNotNull(rootLogger.getAppender("EXISTING"));
        assertNull(rootLogger.getAppender(LogbackAppenderFactory.SIFT_APPENDER_NAME));
        assertEquals(Level.TRACE, loggerContext.getLogger("com.aspectran.legacy").getLevel());
    }

    @Test
    void testLoggingGroupPatternConverter() {
        LoggingGroupConverter.register();
        LoggerContext context = createLoggerContext();
        PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.setPattern("[%loggingGroup{defaultGrp}] %msg");
        layout.start();

        Logger logger = context.getLogger("test.pattern");
        LoggingEvent event = new LoggingEvent("test.pattern", logger, Level.INFO, "hello", null, null);

        assertEquals("[defaultGrp] hello", layout.doLayout(event));

        try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope("orders")) {
            assertEquals("[orders] hello", layout.doLayout(event));
        }

        assertEquals("[defaultGrp] hello", layout.doLayout(event));
    }

    @Test
    void testEndToEndWithDefaultCoreService(@TempDir Path tempDir) throws Exception {
        File baseDir = tempDir.toFile();
        org.slf4j.Logger earlyLogger = LoggerFactory.getLogger("com.aspectran.e2e.StartupCheck");
        earlyLogger.info("e2e-before-core-service-configure");

        AspectranConfig aspectranConfig = new AspectranConfig();
        aspectranConfig.touchContextConfig().setBasePath(baseDir.getAbsolutePath());
        aspectranConfig.touchLoggingConfig()
                .setLogsDir("/e2e-logs")
                .setLoggerLevel("com.aspectran.e2e", "debug");

        TestableCoreService coreService = new TestableCoreService();
        coreService.prepare(aspectranConfig);
        try {
            earlyLogger.debug("e2e-after-core-service-configure");

            File logFile = new File(baseDir, "e2e-logs/root.log");
            assertTrue(logFile.isFile(), "root.log should be created in resolved e2e-logs dir");
            String content = Files.readString(logFile.toPath(), StandardCharsets.UTF_8);
            assertTrue(content.contains("e2e-before-core-service-configure"));
            assertTrue(content.contains("e2e-after-core-service-configure"));
        } finally {
            coreService.cleanup();
        }
    }

    @Test
    void testBootConsoleDoesNotDuplicateReplayedEvents(@TempDir Path tempDir) throws IOException {
        File baseDir = tempDir.toFile();
        File logsDir = new File(baseDir, "logs");
        System.setProperty(AspectranConfig.BASE_PATH_PROPERTY, baseDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGS_DIR_PROPERTY, logsDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGGING_CONSOLE_PROPERTY, "true");

        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            LoggerContext loggerContext = createLoggerContext();
            AspectranLogbackConfigurator bootConfigurator = new AspectranLogbackConfigurator();
            bootConfigurator.setContext(loggerContext);
            bootConfigurator.configure(loggerContext);

            Logger startupLogger = loggerContext.getLogger("com.aspectran.boot.DedupCheck");
            startupLogger.info("boot-dedup-event-1");

            AspectranConfig aspectranConfig = new AspectranConfig();
            aspectranConfig.touchLoggingConfig().setLoggerLevel("com.aspectran.boot", "info");
            new LogbackLoggingConfigurator().configure(loggerContext, aspectranConfig, null, null);

            startupLogger.info("post-commit-event-2");
            loggerContext.stop();
        } finally {
            System.setOut(originalOut);
        }

        String consoleOut = captured.toString(StandardCharsets.UTF_8);
        assertEquals(1, countOccurrences(consoleOut, "boot-dedup-event-1"),
                "Boot event printed via BOOT_CONSOLE must not duplicate on CONSOLE replay");
        assertEquals(1, countOccurrences(consoleOut, "post-commit-event-2"));

        String fileContent = Files.readString(new File(logsDir, "root.log").toPath(), StandardCharsets.UTF_8);
        assertEquals(1, countOccurrences(fileContent, "boot-dedup-event-1"));
        assertEquals(1, countOccurrences(fileContent, "post-commit-event-2"));
    }

    @Test
    void testAccessAndSchedulerLogsDoNotPropagateToConsole(@TempDir Path tempDir) throws IOException {
        File baseDir = tempDir.toFile();
        File logsDir = new File(baseDir, "logs");
        System.setProperty(AspectranConfig.BASE_PATH_PROPERTY, baseDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGS_DIR_PROPERTY, logsDir.getAbsolutePath());

        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            LoggerContext loggerContext = createLoggerContext();
            AspectranLogbackConfigurator bootConfigurator = new AspectranLogbackConfigurator();
            bootConfigurator.setContext(loggerContext);
            bootConfigurator.configure(loggerContext);

            AspectranConfig aspectranConfig = new AspectranConfig();
            aspectranConfig.touchLoggingConfig().setConsoleEnabled(true);
            new LogbackLoggingConfigurator().configure(loggerContext, aspectranConfig, null, null);

            loggerContext.getLogger("com.aspectran.sample.App").info("app-only-console-message");
            loggerContext.getLogger("com.aspectran.core.scheduler.activity").debug("scheduler-only-file-message");
            loggerContext.getLogger("io.undertow.accesslog").info("undertow-access-only-file-message");
            loggerContext.getLogger("com.aspectran.netty.accesslog").info("netty-access-only-file-message");
            loggerContext.getLogger("org.eclipse.jetty.server.RequestLog").info("jetty-access-only-file-message");
            loggerContext.stop();
        } finally {
            System.setOut(originalOut);
        }

        String consoleOut = captured.toString(StandardCharsets.UTF_8);
        assertTrue(consoleOut.contains("app-only-console-message"));
        assertFalse(consoleOut.contains("scheduler-only-file-message"));
        assertFalse(consoleOut.contains("undertow-access-only-file-message"));
        assertFalse(consoleOut.contains("netty-access-only-file-message"));
        assertFalse(consoleOut.contains("jetty-access-only-file-message"));

        String rootLog = Files.readString(new File(logsDir, "root.log").toPath(), StandardCharsets.UTF_8);
        String schedulerLog = Files.readString(new File(logsDir, "root-scheduler.log").toPath(), StandardCharsets.UTF_8);
        String accessLog = Files.readString(new File(logsDir, "root-access.log").toPath(), StandardCharsets.UTF_8);
        assertTrue(rootLog.contains("app-only-console-message"));
        assertFalse(rootLog.contains("scheduler-only-file-message"));
        assertFalse(rootLog.contains("undertow-access-only-file-message"));
        assertFalse(rootLog.contains("jetty-access-only-file-message"));
        assertTrue(schedulerLog.contains("scheduler-only-file-message"));
        assertTrue(accessLog.contains("undertow-access-only-file-message"));
        assertTrue(accessLog.contains("netty-access-only-file-message"));
        assertTrue(accessLog.contains("jetty-access-only-file-message"));
    }

    @Test
    void testIncludedXmlResourcesWithPropertyOverrides(@TempDir Path tempDir) throws Exception {
        File baseDir = tempDir.toFile();
        File logsDir = new File(baseDir, "xml-logs");
        System.setProperty(AspectranConfig.BASE_PATH_PROPERTY, baseDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGS_DIR_PROPERTY, logsDir.getAbsolutePath());

        File xmlFile = tempDir.resolve("custom-include-logback.xml").toFile();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <configuration>
                    <property name="LOGGING_DEFAULT_GROUP" value="mainapp"/>
                    <property name="LOGGING_ASPECTRAN_LEVEL" value="debug"/>
                    <property name="LOGGING_FILE_MAX_SIZE" value="5MB"/>

                    <include resource="com/aspectran/logging/logback/logback-file.xml"/>
                    <include resource="com/aspectran/logging/logback/logback-scheduler.xml"/>
                    <include resource="com/aspectran/logging/logback/logback-accesslog.xml"/>
                    <include resource="com/aspectran/logging/logback/logback-console.xml"/>
                </configuration>
                """;
        Files.writeString(xmlFile.toPath(), xml, StandardCharsets.UTF_8);

        LoggerContext loggerContext = createLoggerContext();
        ch.qos.logback.classic.joran.JoranConfigurator joran = new ch.qos.logback.classic.joran.JoranConfigurator();
        joran.setContext(loggerContext);
        joran.doConfigure(xmlFile);

        // Verify zero ERROR/WARN status messages from Joran substitution
        var errors = loggerContext.getStatusManager().getCopyOfStatusList().stream()
                .filter(s -> s.getLevel() >= ch.qos.logback.core.status.Status.WARN)
                .toList();
        assertTrue(errors.isEmpty(), "Unexpected Joran status warnings/errors: " + errors);

        loggerContext.getLogger("com.aspectran.sample.IncludeCheck").debug("included-debug-app");
        loggerContext.getLogger("com.aspectran.core.scheduler.activity").debug("included-scheduler-msg");
        loggerContext.getLogger("io.undertow.accesslog").info("included-access-msg");
        loggerContext.getLogger("org.eclipse.jetty.server.RequestLog").info("included-jetty-access-msg");
        loggerContext.stop();

        String appLog = Files.readString(new File(logsDir, "mainapp.log").toPath(), StandardCharsets.UTF_8);
        String schedLog = Files.readString(new File(logsDir, "mainapp-scheduler.log").toPath(), StandardCharsets.UTF_8);
        String accLog = Files.readString(new File(logsDir, "mainapp-access.log").toPath(), StandardCharsets.UTF_8);

        assertTrue(appLog.contains("included-debug-app"));
        assertFalse(appLog.contains("included-scheduler-msg"));
        assertFalse(appLog.contains("included-access-msg"));
        assertFalse(appLog.contains("included-jetty-access-msg"));
        assertTrue(schedLog.contains("included-scheduler-msg"));
        assertTrue(accLog.contains("included-access-msg"));
        assertTrue(accLog.contains("included-jetty-access-msg"));
    }

    @Test
    void testProgrammaticLoggingConfigWithProfiles(@TempDir Path tempDir) throws Exception {
        File baseDir = tempDir.toFile();
        File logsDir = new File(baseDir, "logs");
        System.setProperty(AspectranConfig.BASE_PATH_PROPERTY, baseDir.getAbsolutePath());
        System.setProperty(AspectranConfig.LOGS_DIR_PROPERTY, logsDir.getAbsolutePath());

        AspectranConfig aspectranConfig = new AspectranConfig("""
                logging: {
                    console: false
                    level: {
                        root: info
                        com.aspectran.sample: info
                    }
                    profiles: {
                        "(demo, !prod)": {
                            console: true
                            level: {
                                com.aspectran.sample: debug
                            }
                        }
                        prod: {
                            console: false
                            level: {
                                com.aspectran.sample: warn
                            }
                        }
                    }
                }
                """);

        // 1. Demo + Dev (default)
        LoggerContext devContext = createLoggerContext();
        AspectranLogbackConfigurator bootDev = new AspectranLogbackConfigurator();
        bootDev.setContext(devContext);
        bootDev.configure(devContext);

        EnvironmentProfiles devProfiles = new EnvironmentProfiles(null);
        devProfiles.setBaseProfiles("demo");
        devProfiles.setDefaultProfiles("dev");

        new LogbackLoggingConfigurator().configure(devContext, aspectranConfig, devProfiles, null);
        Logger devRoot = devContext.getLogger(Logger.ROOT_LOGGER_NAME);
        assertNotNull(devRoot.getAppender(LogbackAppenderFactory.CONSOLE_APPENDER_NAME));
        assertEquals(Level.DEBUG, devContext.getLogger("com.aspectran.sample").getLevel());
        devContext.stop();

        // 2. Demo + Prod (active)
        LoggerContext prodContext = createLoggerContext();
        AspectranLogbackConfigurator bootProd = new AspectranLogbackConfigurator();
        bootProd.setContext(prodContext);
        bootProd.configure(prodContext);

        EnvironmentProfiles prodProfiles = new EnvironmentProfiles(null);
        prodProfiles.setBaseProfiles("demo");
        prodProfiles.setDefaultProfiles("dev");
        prodProfiles.setActiveProfiles("prod");

        new LogbackLoggingConfigurator().configure(prodContext, aspectranConfig, prodProfiles, null);
        Logger prodRoot = prodContext.getLogger(Logger.ROOT_LOGGER_NAME);
        assertNull(prodRoot.getAppender(LogbackAppenderFactory.CONSOLE_APPENDER_NAME));
        assertEquals(Level.WARN, prodContext.getLogger("com.aspectran.sample").getLevel());
        prodContext.stop();
    }

    @Test
    void testExternalXmlWithAspectranProfileAndIncludes(@TempDir Path tempDir) throws Exception {
        File includedXml = tempDir.resolve("included-profile.xml").toFile();
        String includedContent = """
                <?xml version="1.0" encoding="UTF-8"?>
                <included>
                    <aspectranProfile name="dev">
                        <logger name="com.aspectran.included.dev" level="debug"/>
                    </aspectranProfile>
                    <aspectranProfile name="prod">
                        <logger name="com.aspectran.included.prod" level="error"/>
                    </aspectranProfile>
                </included>
                """;
        Files.writeString(includedXml.toPath(), includedContent, StandardCharsets.UTF_8);

        File mainXml = tempDir.resolve("profile-logback.xml").toFile();
        String mainContent = String.format("""
                <?xml version="1.0" encoding="UTF-8"?>
                <configuration>
                    <aspectranProfile name="(demo, dev)">
                        <property name="APP_LEVEL" value="debug"/>
                        <appender name="DEV_LIST" class="ch.qos.logback.core.read.ListAppender"/>
                        <root level="info">
                            <appender-ref ref="DEV_LIST"/>
                        </root>
                    </aspectranProfile>
                    <aspectranProfile name="prod">
                        <property name="APP_LEVEL" value="warn"/>
                        <appender name="PROD_LIST" class="ch.qos.logback.core.read.ListAppender"/>
                        <root level="warn">
                            <appender-ref ref="PROD_LIST"/>
                        </root>
                    </aspectranProfile>
                    <logger name="com.aspectran.main.target" level="${APP_LEVEL:-info}"/>
                    <include file="%s"/>
                </configuration>
                """, includedXml.getAbsolutePath());
        Files.writeString(mainXml.toPath(), mainContent, StandardCharsets.UTF_8);

        LoggerContext loggerContext = createLoggerContext();
        AspectranLogbackConfigurator bootConfigurator = new AspectranLogbackConfigurator();
        bootConfigurator.setContext(loggerContext);
        bootConfigurator.configure(loggerContext);

        AspectranConfig aspectranConfig = new AspectranConfig();
        aspectranConfig.touchLoggingConfig().setConfig(mainXml.toURI().toString());

        EnvironmentProfiles profiles = new EnvironmentProfiles(null);
        profiles.setBaseProfiles("demo");
        profiles.setDefaultProfiles("dev");

        new LogbackLoggingConfigurator().configure(loggerContext, aspectranConfig, profiles, null);

        var warnings = loggerContext.getStatusManager().getCopyOfStatusList().stream()
                .filter(s -> s.getLevel() >= ch.qos.logback.core.status.Status.WARN)
                .toList();
        assertTrue(warnings.isEmpty(), "Unexpected Joran status warnings/errors: " + warnings);

        Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        assertNotNull(rootLogger.getAppender("DEV_LIST"));
        assertNull(rootLogger.getAppender("PROD_LIST"));
        assertEquals(Level.DEBUG, loggerContext.getLogger("com.aspectran.main.target").getLevel());
        assertEquals(Level.DEBUG, loggerContext.getLogger("com.aspectran.included.dev").getLevel());
        assertNull(loggerContext.getLogger("com.aspectran.included.prod").getLevel());
        assertEquals("demo", loggerContext.getProperty("ASPECTRAN_PROFILES_BASE"));
        assertEquals("dev", loggerContext.getProperty("ASPECTRAN_PROFILES_DEFAULT"));

        @SuppressWarnings("unchecked")
        ListAppender<ILoggingEvent> devList = (ListAppender<ILoggingEvent>)rootLogger.getAppender("DEV_LIST");
        loggerContext.getLogger("com.aspectran.main.target").debug("profile-debug-visible");
        assertTrue(devList.list.stream().anyMatch(e -> "profile-debug-visible".equals(e.getFormattedMessage())));
        loggerContext.stop();
    }

    @Test
    void testEndToEndWithDefaultCoreServiceAndProfiles(@TempDir Path tempDir) throws Exception {
        File baseDir = tempDir.toFile();
        AspectranConfig aspectranConfig = new AspectranConfig("""
                logging: {
                    level: {
                        com.aspectran.e2e.profile: info
                    }
                    profiles: {
                        dev: {
                            level: {
                                com.aspectran.e2e.profile: debug
                            }
                        }
                    }
                }
                """);
        aspectranConfig.touchContextConfig()
                .setBasePath(baseDir.getAbsolutePath())
                .touchProfilesConfig()
                .setBaseProfiles(new String[] { "demo" })
                .setDefaultProfiles(new String[] { "dev" });

        TestableCoreService coreService = new TestableCoreService();
        coreService.prepare(aspectranConfig);
        try {
            LoggerFactory.getLogger("com.aspectran.e2e.profile").debug("e2e-profile-debug-msg");
            File logFile = new File(baseDir, "logs/root.log");
            assertTrue(logFile.isFile());
            String content = Files.readString(logFile.toPath(), StandardCharsets.UTF_8);
            assertTrue(content.contains("e2e-profile-debug-msg"));
        } finally {
            coreService.cleanup();
        }
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) != -1) {
            count++;
            idx += token.length();
        }
        return count;
    }

    private LoggerContext createLoggerContext() {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        context.start();
        return context;
    }

    private static class TestableCoreService extends DefaultCoreService {

        void prepare(AspectranConfig aspectranConfig) {
            configure(aspectranConfig);
        }

        void cleanup() {
            getActivityContextBuilder().clear();
            if (LoggerFactory.getILoggerFactory() instanceof LoggerContext loggerContext) {
                synchronized (loggerContext.getConfigurationLock()) {
                    for (Logger logger : loggerContext.getLoggerList()) {
                        logger.detachAndStopAllAppenders();
                    }
                    LoggingGroupTurboFilter filter = LogbackAppenderFactory.getGroupTurboFilter(loggerContext, false);
                    if (filter != null) {
                        filter.clearAll();
                    }
                }
            }
        }

    }

}
