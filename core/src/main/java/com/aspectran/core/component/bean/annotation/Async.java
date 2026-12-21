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
package com.aspectran.core.component.bean.annotation;

import com.aspectran.core.component.bean.async.AsyncTaskExecutor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotation that marks a method as a candidate for asynchronous execution.
 * <p>Methods annotated with {@code @Async} are executed in a background thread managed
 * by an {@link AsyncTaskExecutor} and must declare either a {@code void} or
 * {@link java.util.concurrent.Future} return type.</p>
 *
 * <p>During asynchronous execution, the worker thread runs inside a
 * {@link com.aspectran.core.activity.ProxyActivity}. When invoked from an active
 * {@link com.aspectran.core.activity.Activity}, thread-safe context elements such as
 * {@code ActivityData}, {@code SessionAdapter} (and thus {@code SESSION}-scoped beans),
 * {@code LocaleResolver}, context paths, and settings are delegated to the worker
 * thread. However, {@code RequestAdapter} and {@code REQUEST}-scoped beans are
 * intentionally not shared because request-scoped resources may be destroyed or
 * recycled when the originating request completes; attempting to access a
 * {@code REQUEST}-scoped bean inside an {@code @Async} method throws
 * {@link com.aspectran.core.component.bean.UnsupportedBeanScopeException}.</p>
 *
 * <p>Created: 2024. 8. 24.</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Async {

    /**
     * The bean ID of the {@link AsyncTaskExecutor} to be used.
     * @return the bean ID of the {@link AsyncTaskExecutor}
     */
    String value() default "";

    /**
     * The type of the {@link AsyncTaskExecutor} to be used.
     * @return the type of the {@link AsyncTaskExecutor}
     */
    Class<? extends AsyncTaskExecutor> executor() default AsyncTaskExecutor.class;

}
