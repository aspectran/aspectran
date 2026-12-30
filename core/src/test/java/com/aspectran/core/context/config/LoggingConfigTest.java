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
package com.aspectran.core.context.config;

import com.aspectran.core.context.builder.HybridActivityContextBuilder;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.core.service.DefaultCoreService;
import com.aspectran.utils.SystemUtils;
import com.aspectran.utils.apon.AponParseException;
import com.aspectran.utils.apon.AponReader;
import com.aspectran.utils.apon.Parameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link LoggingConfig} and directory resolution in {@link DefaultCoreService}.
 *
 * <p>Created: 2026-12-29</p>
 */
class LoggingConfigTest {

    @AfterEach
    void clearProperties() {
        SystemUtils.clearProperty(AspectranConfig.BASE_PATH_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.WORK_PATH_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.TEMP_PATH_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.COMMANDS_PATH_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.LOGS_DIR_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY);
        SystemUtils.clearProperty(AspectranConfig.LOG_CHARSET_PROPERTY);
    }

    @Test
    void testConciseLoggingConfig() throws AponParseException {
        String apon = """
                logging: {
                    console: true
                    level: {
                        root: info
                        com.aspectran.aspectow.demo: debug
                        com.aspectran.aspectow.demo.jpetstore.common.db.mapper: error
                    }
                }
                """;
        AspectranConfig config = new AspectranConfig(apon);
        LoggingConfig logging = config.getLoggingConfig();
        assertNotNull(logging);
        assertTrue(logging.hasConsoleConfig());
        assertTrue(logging.isConsoleEnabled());
        assertNotNull(logging.getConsoleConfig());
        assertTrue(logging.getConsoleConfig().isEnabled());
        assertEquals("info", logging.getLoggerLevel("root"));
        assertEquals("debug", logging.getLoggerLevel("com.aspectran.aspectow.demo"));
        assertEquals("error", logging.getLoggerLevel("com.aspectran.aspectow.demo.jpetstore.common.db.mapper"));

        AspectranConfig roundTrip = AponReader.read(config.toString(false), AspectranConfig.class);
        LoggingConfig roundTripLogging = roundTrip.getLoggingConfig();
        assertNotNull(roundTripLogging);
        assertTrue(roundTripLogging.isConsoleEnabled());
        assertEquals("debug", roundTripLogging.getLoggerLevel("com.aspectran.aspectow.demo"));
    }

    @Test
    void testDetailedLoggingConfig() throws AponParseException {
        String apon = """
                logging: {
                    config: /config/logging/logback.xml
                    logsDir: /logs
                    archivedLogsDir: /logs/archived
                    charset: UTF-8
                    defaultGroup: app
                    console: {
                        enabled: true
                        pattern: "%-5level %msg%n"
                        target: System.err
                    }
                    file: {
                        enabled: true
                        maxFileSize: 20MB
                        maxHistory: 14
                        totalSizeCap: 2GB
                        pattern: "%-5level %msg%n"
                    }
                    scheduler: {
                        enabled: false
                        level: warn
                        loggers: [
                            com.aspectran.core.scheduler.activity
                        ]
                        additivity: false
                    }
                    accesslog: {
                        enabled: true
                        level: info
                        loggers: [
                            com.aspectran.netty.accesslog
                            io.undertow.accesslog
                        ]
                    }
                    groups: {
                        jpetstore: {
                            com.aspectran.mybatis: debug
                        }
                    }
                }
                """;
        AspectranConfig config = new AspectranConfig(apon);
        LoggingConfig logging = config.getLoggingConfig();
        assertNotNull(logging);
        assertEquals("/config/logging/logback.xml", logging.getConfig());
        assertEquals("/logs", logging.getLogsDir());
        assertEquals("/logs/archived", logging.getArchivedLogsDir());
        assertEquals("UTF-8", logging.getCharset());
        assertEquals("app", logging.getDefaultGroup());

        assertTrue(logging.isConsoleEnabled());
        LoggingConsoleConfig console = logging.getConsoleConfig();
        assertNotNull(console);
        assertTrue(console.isEnabled());
        assertEquals("%-5level %msg%n", console.getPattern());
        assertEquals("System.err", console.getTarget());

        LoggingFileConfig file = logging.getFileConfig();
        assertNotNull(file);
        assertTrue(file.isEnabled());
        assertEquals("20MB", file.getMaxFileSize());
        assertEquals(14, file.getMaxHistory());
        assertEquals("2GB", file.getTotalSizeCap());

        LoggingChannelConfig scheduler = logging.getSchedulerConfig();
        assertNotNull(scheduler);
        assertFalse(scheduler.isEnabled());
        assertEquals("warn", scheduler.getLevel());
        assertArrayEquals(new String[] {"com.aspectran.core.scheduler.activity"}, scheduler.getLoggers());

        LoggingChannelConfig accesslog = logging.getAccesslogConfig();
        assertNotNull(accesslog);
        assertTrue(accesslog.isEnabled());
        assertArrayEquals(new String[] {"com.aspectran.netty.accesslog", "io.undertow.accesslog"},
                accesslog.getLoggers());

        Parameters jpetstoreGroup = logging.getGroupLoggerLevels("jpetstore");
        assertNotNull(jpetstoreGroup);
        assertEquals("debug", jpetstoreGroup.getString("com.aspectran.mybatis"));
        assertNull(logging.getGroupLoggerLevels("nonexistent"));
    }

    @Test
    void testDirectoryPolicyWithImplicitArchivedLogsDir(@TempDir Path tempDir) throws IOException {
        File baseDir = tempDir.toFile();
        AspectranConfig aspectranConfig = new AspectranConfig();
        aspectranConfig.touchContextConfig().setBasePath(baseDir.getAbsolutePath());
        aspectranConfig.touchLoggingConfig().setLogsDir("/custom-logs").setCharset("ISO-8859-1");

        TestableCoreService service = new TestableCoreService();
        service.applyConfigure(aspectranConfig);

        File expectedLogsDir = new File(baseDir, "custom-logs").getCanonicalFile();
        File expectedArchivedDir = new File(expectedLogsDir, "archived").getCanonicalFile();

        assertTrue(expectedLogsDir.isDirectory());
        assertFalse(expectedArchivedDir.exists(),
                "Implicit archivedLogsDir must not be eagerly created before rollover");
        assertEquals(expectedLogsDir.getCanonicalPath(), System.getProperty(AspectranConfig.LOGS_DIR_PROPERTY));
        assertEquals(expectedArchivedDir.getCanonicalPath(),
                System.getProperty(AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY));
        assertEquals("ISO-8859-1", System.getProperty(AspectranConfig.LOG_CHARSET_PROPERTY));
    }

    @Test
    void testDirectoryPolicyWithExplicitArchivedLogsDir(@TempDir Path tempDir) throws IOException {
        File baseDir = tempDir.toFile();
        AspectranConfig aspectranConfig = new AspectranConfig();
        aspectranConfig.touchContextConfig().setBasePath(baseDir.getAbsolutePath());
        aspectranConfig.touchLoggingConfig().setArchivedLogsDir("/custom-archive");

        TestableCoreService service = new TestableCoreService();
        service.applyConfigure(aspectranConfig);

        File expectedArchivedDir = new File(baseDir, "custom-archive").getCanonicalFile();
        assertTrue(expectedArchivedDir.isDirectory(),
                "Explicitly configured archivedLogsDir should be created");
        assertEquals(expectedArchivedDir.getCanonicalPath(),
                System.getProperty(AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY));
    }

    @Test
    void testProfileResolutionAndMerge() throws AponParseException {
        String apon = """
                logging: {
                    console: false
                    file: {
                        maxFileSize: 10MB
                        maxHistory: 30
                    }
                    level: {
                        root: info
                        com.aspectran: info
                        com.example: debug
                    }
                    groups: {
                        g1: {
                            com.example.dao: info
                        }
                    }
                    profiles: {
                        demo: {
                            level: {
                                com.aspectran: debug
                            }
                        }
                        "dev, local": {
                            console: true
                            groups: {
                                g1: {
                                    com.example.dao: debug
                                }
                            }
                        }
                        prod: {
                            console: false
                            file: {
                                maxHistory: 90
                            }
                            level: {
                                com.aspectran: info
                                com.example: info
                            }
                        }
                    }
                }
                """;

        AspectranConfig config = new AspectranConfig(apon);
        LoggingConfig base = config.getLoggingConfig();
        assertNotNull(base);
        assertTrue(base.hasProfiles());
        assertArrayEquals(new String[] {"demo", "dev, local", "prod"}, base.getProfileNames());

        // 1. Default profile (dev) + base (demo)
        EnvironmentProfiles devProfiles = new EnvironmentProfiles(null);
        devProfiles.setBaseProfiles("demo");
        devProfiles.setDefaultProfiles("dev");
        LoggingConfig devResolved = base.resolve(devProfiles);
        assertFalse(devResolved.hasProfiles());
        assertTrue(devResolved.isConsoleEnabled());
        assertEquals("debug", devResolved.getLoggerLevel("com.aspectran"));
        assertEquals("debug", devResolved.getLoggerLevel("com.example"));
        assertEquals(30, devResolved.getFileConfig().getMaxHistory());
        assertEquals("debug", devResolved.getGroupLoggerLevels("g1").getString("com.example.dao"));

        // 2. Active profile (prod) + base (demo)
        EnvironmentProfiles prodProfiles = new EnvironmentProfiles(null);
        prodProfiles.setBaseProfiles("demo");
        prodProfiles.setDefaultProfiles("dev");
        prodProfiles.setActiveProfiles("prod");
        LoggingConfig prodResolved = base.resolve(prodProfiles);
        assertFalse(prodResolved.hasProfiles());
        assertFalse(prodResolved.isConsoleEnabled());
        assertEquals("info", prodResolved.getLoggerLevel("com.aspectran"));
        assertEquals("info", prodResolved.getLoggerLevel("com.example"));
        assertEquals("10MB", prodResolved.getFileConfig().getMaxFileSize());
        assertEquals(90, prodResolved.getFileConfig().getMaxHistory());
        assertEquals("info", prodResolved.getGroupLoggerLevels("g1").getString("com.example.dao"));

        // Base configuration must remain unmodified
        assertFalse(base.isConsoleEnabled());
        assertEquals("info", base.getLoggerLevel("com.aspectran"));
    }

    private static class TestableCoreService extends DefaultCoreService {

        void applyConfigure(AspectranConfig aspectranConfig) {
            configure(aspectranConfig);
            HybridActivityContextBuilder builder = (HybridActivityContextBuilder)getActivityContextBuilder();
            assertNotNull(builder);
        }

    }

}
