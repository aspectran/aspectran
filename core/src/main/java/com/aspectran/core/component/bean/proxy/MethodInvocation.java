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

import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.BeanRule;
import org.jspecify.annotations.NonNull;

import java.lang.reflect.Method;

/**
 * Represents a method invocation on a proxied Aspectran bean, passed to
 * {@link BeanMethodInterceptor} implementations to wrap execution.
 */
public interface MethodInvocation {

    /**
     * Returns the {@link ActivityContext} associated with the proxied bean.
     * @return the activity context
     */
    @NonNull
    ActivityContext getActivityContext();

    /**
     * Returns the {@link BeanRule} describing the proxied bean.
     * @return the bean rule
     */
    @NonNull
    BeanRule getBeanRule();

    /**
     * Returns the target bean or proxy instance on which the method was invoked.
     * @return the target instance
     */
    @NonNull
    Object getTarget();

    /**
     * Returns the target bean class being invoked.
     * @return the target class
     */
    @NonNull
    Class<?> getTargetClass();

    /**
     * Returns the invoked {@link Method}.
     * @return the method
     */
    @NonNull
    Method getMethod();

    /**
     * Returns the method arguments passed to the invocation.
     * @return the arguments array (may be empty or {@code null})
     */
    Object[] getArguments();

    /**
     * Proceeds to the next interceptor in the chain or the underlying target method.
     * @return the result of the method invocation
     * @throws Exception if the underlying method or downstream interceptor throws
     */
    Object proceed() throws Exception;

}
