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
 * Provides Logback-specific implementations of Aspectran's logging configuration and
 * runtime management SPIs.
 *
 * <p>The main components of this package include:
 * <ul>
 *     <li>{@link com.aspectran.logging.logback.AspectranLogbackConfigurator} and
 *         {@link com.aspectran.logging.logback.BootLogBufferAppender}:
 *         Defers final Logback initialization until {@code AspectranConfig} is resolved,
 *         buffering early bootstrap log events for deterministic replay.</li>
 *     <li>{@link com.aspectran.logging.logback.LogbackLoggingConfigurator} and
 *         {@link com.aspectran.logging.logback.LogbackAppenderFactory}:
 *         Applies Aspectran's logging settings programmatically or via external XML
 *         and assembles console, file, scheduler, and access log appenders.</li>
 *     <li>{@link com.aspectran.logging.logback.LogbackContextManager},
 *         {@link com.aspectran.logging.logback.LoggingGroupTurboFilter}, and
 *         {@link com.aspectran.logging.logback.LoggingGroupConverter}:
 *         Supports runtime logger inspection, per-logging-group level overrides,
 *         and {@code %loggingGroup} pattern resolution.</li>
 * </ul>
 */
package com.aspectran.logging.logback;
