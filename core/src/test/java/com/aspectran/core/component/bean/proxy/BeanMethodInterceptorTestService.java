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

import com.aspectran.core.component.bean.annotation.Advisable;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import org.jspecify.annotations.NonNull;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

@Component
@Bean
public class BeanMethodInterceptorTestService {

    @Advisable
    @Target({ElementType.TYPE, ElementType.METHOD})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Traced {
        String value() default "";
    }

    @Traced("ok")
    public String greet(String name) {
        return "Hello " + name;
    }

    public String plain() {
        return "plain";
    }

    @Component
    @Bean(id = "outerTraceInterceptor")
    public static class OuterTraceInterceptor implements BeanMethodInterceptor {

        public final List<String> events = new ArrayList<>();

        @Override
        public int getOrder() {
            return 1;
        }

        @Override
        public boolean supports(@NonNull Class<?> targetClass, @NonNull Method method) {
            return (method.isAnnotationPresent(Traced.class) || targetClass.isAnnotationPresent(Traced.class));
        }

        @Override
        public Object invoke(@NonNull MethodInvocation invocation) throws Exception {
            events.add("outer:before:" + invocation.getMethod().getName());
            try {
                return invocation.proceed();
            } finally {
                events.add("outer:after:" + invocation.getMethod().getName());
            }
        }

    }

    @Component
    @Bean(id = "innerTraceInterceptor")
    public static class InnerTraceInterceptor implements BeanMethodInterceptor {

        @Override
        public int getOrder() {
            return 2;
        }

        @Override
        public boolean supports(@NonNull Class<?> targetClass, @NonNull Method method) {
            return method.isAnnotationPresent(Traced.class);
        }

        @Override
        public Object invoke(@NonNull MethodInvocation invocation) throws Exception {
            Traced traced = invocation.getMethod().getAnnotation(Traced.class);
            Object res = invocation.proceed();
            return "[" + traced.value() + "]" + res;
        }

    }

}
