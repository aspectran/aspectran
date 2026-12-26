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
package com.aspectran.core.component.bean.proxy;

import org.jspecify.annotations.NonNull;

import java.lang.reflect.Method;

/**
 * SPI for intercepting method invocations on proxied Aspectran beans using an
 * around-style chain.
 * <p>Interceptors are sorted in ascending {@link #getOrder()} order (lowest order
 * executes outermost).</p>
 */
public interface BeanMethodInterceptor {

    /**
     * Returns the ordering value of this interceptor; lower values have higher
     * precedence and wrap inner interceptors.
     * @return the order value (default {@code 0})
     */
    default int getOrder() {
        return 0;
    }

    /**
     * Determines whether this interceptor applies to the given target class and method.
     * @param targetClass the target bean class
     * @param method the invoked method
     * @return {@code true} if this interceptor should intercept the invocation
     */
    boolean supports(@NonNull Class<?> targetClass, @NonNull Method method);

    /**
     * Intercepts the method invocation represented by {@code invocation}.
     * @param invocation the current method invocation
     * @return the result of the invocation
     * @throws Exception if the target invocation or interception throws
     */
    Object invoke(@NonNull MethodInvocation invocation) throws Exception;

}
