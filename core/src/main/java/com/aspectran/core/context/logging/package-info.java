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
/**
 * Provides Service Provider Interfaces (SPIs) and runtime models for configuring,
 * inspecting, and dynamically controlling the logging subsystem without introducing
 * a compile-time dependency on a concrete logging implementation in {@code aspectran-core}.
 *
 * <p>The main components of this package include:
 * <ul>
 *     <li>{@link com.aspectran.core.context.logging.LoggingConfigurator} and
 *         {@link com.aspectran.core.context.logging.LoggingConfiguratorSupport}:
 *         Discovers and applies logging backend configuration during service startup.</li>
 *     <li>{@link com.aspectran.core.context.logging.LoggingContextManager} and
 *         {@link com.aspectran.core.context.logging.LoggingContextManagerSupport}:
 *         Provides runtime logger inspection, global level updates, and per-group overrides.</li>
 *     <li>{@link com.aspectran.core.context.logging.LoggingStatus} and
 *         {@link com.aspectran.core.context.logging.LoggerInfo}:
 *         Immutable snapshots describing runtime logging status and logger configurations.</li>
 * </ul>
 */
package com.aspectran.core.context.logging;
