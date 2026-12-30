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
package com.aspectran.core.context.builder;

import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.ContextConfig;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.core.service.DefaultCoreService;
import com.aspectran.utils.ResourceUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test case for building ActivityContext.
 *
 * <p>Created: 2016. 3. 26.</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HybridActivityContextBuilderTest {

    private static final String[] DIRECTORY_PROPERTIES = {
            AspectranConfig.BASE_PATH_PROPERTY,
            AspectranConfig.WORK_PATH_PROPERTY,
            AspectranConfig.TEMP_PATH_PROPERTY,
            AspectranConfig.COMMANDS_PATH_PROPERTY,
            AspectranConfig.LOGS_DIR_PROPERTY,
            AspectranConfig.ARCHIVED_LOGS_DIR_PROPERTY
    };

    private HybridActivityContextBuilder builder;

    private ActivityContext context;

    @BeforeAll
    void ready() throws IOException, ActivityContextBuilderException {
        File baseDir = ResourceUtils.getResourceAsFile(".");

        builder = new HybridActivityContextBuilder();
        builder.setBasePath(baseDir.getCanonicalPath());
        builder.setDebugMode(true);
        builder.setActiveProfiles("dev", "debug");
        context = builder.build("/config/sample/builder-test-config.xml");
    }

    @AfterAll
    void finish() {
        if (builder != null) {
            builder.destroy();
        }
    }

    @Test
    void testEcho() {
        String result = context.getTemplateRenderer().render("echo1");
        assertEquals("ECHO-1", result);

        String result2 = context.getTemplateRenderer().render("echo2");
        assertEquals("ECHO-2", result2);

        String devProp1 = context.getEnvironment().getProperty("prop-1");
        String devProp2 = context.getEnvironment().getProperty("prop-2", context.getDefaultActivity());
        assertEquals("dev-debug-1", devProp1);
        assertEquals("dev-debug-2", devProp2);
    }

    @Test
    void testContextBasePathValidationAndCanonicalization(@TempDir Path tempDir) throws Exception {
        Map<String, String> prevProps = snapshotDirectoryProperties();
        try {
            // 1. Relative path in ContextConfig should be validated and canonicalized
            File subDir = tempDir.resolve("sub").toFile();
            assertTrue(subDir.mkdirs());
            String nonCanonicalPath = tempDir.toFile().getAbsolutePath() + File.separator + "sub" + File.separator + "..";

            ContextConfig validConfig = new ContextConfig();
            validConfig.setBasePath(nonCanonicalPath);
            HybridActivityContextBuilder validBuilder = new HybridActivityContextBuilder();
            validBuilder.configure(validConfig);

            assertTrue(validBuilder.hasOwnBasePath());
            assertEquals(tempDir.toFile().getCanonicalPath(), validBuilder.getBasePath());
            assertEquals(tempDir.toFile().getCanonicalPath(), System.getProperty(AspectranConfig.BASE_PATH_PROPERTY));

            // 2. Non-existent directory in ContextConfig should fail fast with IOException
            ContextConfig invalidConfig = new ContextConfig();
            invalidConfig.setBasePath(tempDir.resolve("non-existent-dir").toString());
            HybridActivityContextBuilder invalidBuilder = new HybridActivityContextBuilder();
            assertThrows(IOException.class, () -> invalidBuilder.configure(invalidConfig));

            // 3. Blank path in ContextConfig should fall back cleanly to temporary base directory
            for (String key : DIRECTORY_PROPERTIES) {
                System.clearProperty(key);
            }

            ContextConfig blankConfig = new ContextConfig();
            blankConfig.setBasePath("   ");
            HybridActivityContextBuilder blankBuilder = new HybridActivityContextBuilder();
            blankBuilder.configure(blankConfig);
            assertFalse(blankBuilder.hasOwnBasePath());
        } finally {
            restoreDirectoryProperties(prevProps);
        }
    }

    @Test
    void testProfileSettersRejectedInCoreServiceAndConfigureMode() throws Exception {
        Map<String, String> prevProps = snapshotDirectoryProperties();
        HybridActivityContextBuilder configuredBuilder = new HybridActivityContextBuilder();
        HybridActivityContextBuilder nullConfiguredBuilder = new HybridActivityContextBuilder();
        try {
            HybridActivityContextBuilder serviceBuilder = new HybridActivityContextBuilder(new DefaultCoreService());
            assertThrows(IllegalStateException.class, () -> serviceBuilder.setBaseProfiles("demo"));
            assertThrows(IllegalStateException.class, () -> serviceBuilder.setDefaultProfiles("dev"));
            assertThrows(IllegalStateException.class, () -> serviceBuilder.setActiveProfiles("prod"));

            ContextConfig contextConfig = new ContextConfig();
            contextConfig.touchProfilesConfig()
                    .setBaseProfiles(new String[] { "demo" })
                    .setDefaultProfiles(new String[] { "dev" });
            configuredBuilder.configure(contextConfig);
            assertThrows(IllegalStateException.class, () -> configuredBuilder.setBaseProfiles("other"));
            assertThrows(IllegalStateException.class, () -> configuredBuilder.setDefaultProfiles("other"));
            assertThrows(IllegalStateException.class, () -> configuredBuilder.setActiveProfiles("prod"));

            nullConfiguredBuilder.configure(null);
            assertThrows(IllegalStateException.class, () -> nullConfiguredBuilder.setActiveProfiles("dev"));
        } finally {
            configuredBuilder.clear();
            nullConfiguredBuilder.clear();
            restoreDirectoryProperties(prevProps);
        }
    }

    @Test
    void testEnvironmentProfilesSingleCreationAndConsumption() throws Exception {
        Map<String, String> prevProps = snapshotDirectoryProperties();
        HybridActivityContextBuilder builder = new HybridActivityContextBuilder();
        try {
            ContextConfig contextConfig = new ContextConfig();
            contextConfig.setName("root");
            contextConfig.touchProfilesConfig()
                    .setBaseProfiles(new String[] { "demo" })
                    .setDefaultProfiles(new String[] { "dev" });
            builder.configure(contextConfig);

            EnvironmentProfiles initial = builder.getOrCreateEnvironmentProfiles();
            assertSame(initial, builder.getOrCreateEnvironmentProfiles("root"));
            assertSame(initial, builder.consumeEnvironmentProfiles("root"));

            EnvironmentProfiles rebuilt = builder.consumeEnvironmentProfiles("root");
            assertNotSame(initial, rebuilt);

            EnvironmentProfiles cachedForRoot = builder.getOrCreateEnvironmentProfiles();
            EnvironmentProfiles mismatched = builder.consumeEnvironmentProfiles("other");
            assertNotSame(cachedForRoot, mismatched);
        } finally {
            builder.clear();
            restoreDirectoryProperties(prevProps);
        }
    }

    private static Map<String, String> snapshotDirectoryProperties() {
        Map<String, String> snapshot = new HashMap<>();
        for (String key : DIRECTORY_PROPERTIES) {
            snapshot.put(key, System.getProperty(key));
        }
        return snapshot;
    }

    private static void restoreDirectoryProperties(Map<String, String> snapshot) {
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            restoreProperty(entry.getKey(), entry.getValue());
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value != null) {
            System.setProperty(key, value);
        } else {
            System.clearProperty(key);
        }
    }

}
