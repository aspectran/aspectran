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
package com.aspectran.core.context.logging;

import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.env.EnvironmentProfiles;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ServiceLoader;

/**
 * Discovers and invokes {@link LoggingConfigurator} SPI implementations via {@link ServiceLoader}.
 *
 * <p>Created: 2026-12-29</p>
 */
public final class LoggingConfiguratorSupport {

    private static final Logger logger = LoggerFactory.getLogger(LoggingConfiguratorSupport.class);

    private LoggingConfiguratorSupport() {
    }

    /**
     * Discovers a supporting {@link LoggingConfigurator} and applies the given configuration.
     * @param aspectranConfig the resolved {@link AspectranConfig}
     * @param rootService {@code true} if invoked for the root service
     * @param profiles the resolved {@link EnvironmentProfiles}, or {@code null}
     * @param classLoader the class loader to search for SPI implementations
     * @return {@code true} if a configurator was found and applied, {@code false} otherwise
     */
    @SuppressWarnings("Java9UndeclaredServiceUsage")
    public static boolean configure(
            @NonNull AspectranConfig aspectranConfig,
            boolean rootService,
            @Nullable EnvironmentProfiles profiles,
            @Nullable ClassLoader classLoader) {
        ClassLoader cl = (classLoader != null ? classLoader : LoggingConfiguratorSupport.class.getClassLoader());
        ServiceLoader<LoggingConfigurator> loader = ServiceLoader.load(LoggingConfigurator.class, cl);
        for (LoggingConfigurator configurator : loader) {
            if (safeConfigure(configurator, aspectranConfig, rootService, profiles, cl)) {
                return true;
            }
        }
        ClassLoader fallbackCl = LoggingConfiguratorSupport.class.getClassLoader();
        if (fallbackCl != cl) {
            ServiceLoader<LoggingConfigurator> fallbackLoader = ServiceLoader.load(LoggingConfigurator.class, fallbackCl);
            for (LoggingConfigurator configurator : fallbackLoader) {
                if (safeConfigure(configurator, aspectranConfig, rootService, profiles, cl)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean safeConfigure(
            @NonNull LoggingConfigurator configurator,
            @NonNull AspectranConfig aspectranConfig,
            boolean rootService,
            @Nullable EnvironmentProfiles profiles,
            @Nullable ClassLoader classLoader) {
        try {
            if (configurator.supports(classLoader)) {
                configurator.configure(aspectranConfig, rootService, profiles, classLoader);
                return true;
            }
        } catch (Throwable e) {
            logger.warn("Failed to apply LoggingConfigurator [{}]: {}",
                    configurator.getClass().getName(), e.getMessage(), e);
        }
        return false;
    }

}
