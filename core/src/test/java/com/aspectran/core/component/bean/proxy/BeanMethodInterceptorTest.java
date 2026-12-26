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

import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@AspectranTest(
        basePackages = "com.aspectran.core.component.bean.proxy"
)
class BeanMethodInterceptorTest {

    @Test
    void testInterceptorChainAndOrdering(@NonNull ActivityTester tester) throws Exception {
        BeanMethodInterceptorTestService.OuterTraceInterceptor[] outerRef =
                new BeanMethodInterceptorTestService.OuterTraceInterceptor[1];
        BeanMethodInterceptorTestService[] serviceRef = new BeanMethodInterceptorTestService[1];
        tester.perform(activity -> {
            outerRef[0] = activity.getBean("outerTraceInterceptor");
            serviceRef[0] = activity.getBean(BeanMethodInterceptorTestService.class);
            return null;
        });

        BeanMethodInterceptorTestService.OuterTraceInterceptor outer = outerRef[0];
        BeanMethodInterceptorTestService service = serviceRef[0];

        outer.events.clear();
        // Works without an active Activity as well
        assertEquals("[ok]Hello World", service.greet("World"));
        assertEquals("plain", service.plain());
        assertEquals(List.of("outer:before:greet", "outer:after:greet"), outer.events);

        // Works inside an active Activity as well
        outer.events.clear();
        tester.perform(activity -> {
            assertEquals("[ok]Hello Aspectran", service.greet("Aspectran"));
            return null;
        });
        assertEquals(List.of("outer:before:greet", "outer:after:greet"), outer.events);
    }

}
