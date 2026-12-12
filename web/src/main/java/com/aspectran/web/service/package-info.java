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
 * Provides core web service abstractions and shared lifecycle support for running
 * Aspectran across Servlet, Undertow, and Netty web environments.
 * <p>The central components are {@link com.aspectran.web.service.WebService} and
 * {@link com.aspectran.web.service.AbstractWebService}, which specialize
 * {@link com.aspectran.core.service.CoreService} with web configuration handling,
 * context-scoped {@link com.aspectran.web.service.SseEmitterRegistry} management,
 * and graceful shutdown of active streaming responses.</p>
 */
package com.aspectran.web.service;
