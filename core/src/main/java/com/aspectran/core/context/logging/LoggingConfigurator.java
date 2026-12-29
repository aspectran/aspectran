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

/**
 * Service Provider Interface (SPI) for integrating a concrete logging backend
 * (such as Logback via {@code aspectran-logging}) with Aspectran's lifecycle
 * without introducing a direct compile-time dependency in {@code aspectran-core}.
 *
 * <p>Implementations are discovered via {@link java.util.ServiceLoader} during
 * {@link com.aspectran.core.service.DefaultCoreService} configuration.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public interface LoggingConfigurator {

    /**
     * Checks whether this configurator supports the active SLF4J logging backend
     * visible to the given class loader.
     * @param classLoader the class loader to inspect, or {@code null} for the default class loader
     * @return {@code true} if this configurator can configure the active logging backend
     */
    boolean supports(@Nullable ClassLoader classLoader);

    /**
     * Applies Aspectran's resolved logging configuration, system properties, and active profiles
     * to the underlying logging backend.
     * @param aspectranConfig the resolved {@link AspectranConfig}
     * @param rootService {@code true} if invoked for the root {@code CoreService}; {@code false} for child/derived services
     * @param profiles the active {@link EnvironmentProfiles}, or {@code null} if unavailable
     * @param classLoader the associated service class loader, or {@code null}
     */
    void configure(@NonNull AspectranConfig aspectranConfig,
                   boolean rootService,
                   @Nullable EnvironmentProfiles profiles,
                   @Nullable ClassLoader classLoader);

}
