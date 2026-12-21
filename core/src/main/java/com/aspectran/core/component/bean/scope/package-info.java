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
 * Provides bean scoping mechanisms and implementations (such as Singleton, Request,
 * and Session scopes) for managing the lifecycle and storage of scoped bean instances.
 * <p>Thread-safe scopes ({@link com.aspectran.core.component.bean.scope.SingletonScope} and
 * {@link com.aspectran.core.component.bean.scope.SessionScope}) implement
 * {@link com.aspectran.core.component.bean.scope.ConcurrentScope} via
 * {@link com.aspectran.core.component.bean.scope.AbstractConcurrentScope}, offering lock-free
 * fast-path reads for published beans and per-bean creation locks with cross-thread
 * deadlock detection.</p>
 */
package com.aspectran.core.component.bean.scope;
