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
package com.aspectran.core.component.bean.collection;

import com.aspectran.core.component.bean.BeanRegistry;
import com.aspectran.core.component.bean.TestNeverDefinedBean;
import com.aspectran.core.component.bean.annotation.Autowired;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.Profile;
import com.aspectran.core.component.bean.annotation.Qualifier;
import com.aspectran.core.component.bean.annotation.Value;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.builder.ActivityContextBuilder;
import com.aspectran.core.context.builder.ActivityContextBuilderException;
import com.aspectran.core.context.builder.HybridActivityContextBuilder;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for multi-bean collection, set, map, and array autowiring.
 */
@AspectranTest(
    basePackages = "com.aspectran.core.component.bean.collection"
)
class CollectionAutowireBeanTest {

    public interface GreetingService {
        String greet();
    }

    @Component
    @Bean("korean")
    public static class KoreanGreetingService implements GreetingService {
        @Override
        public String greet() {
            return "안녕하세요";
        }
    }

    @Component
    @Bean("english")
    public static class EnglishGreetingService implements GreetingService {
        @Override
        public String greet() {
            return "Hello";
        }
    }

    @Component
    public static class UnnamedGreetingService implements GreetingService {
        @Override
        public String greet() {
            return "Bonjour";
        }
    }

    @Component
    public static class SingleComponentBean {
        public String ping() {
            return "pong";
        }
    }

    @Component
    public static class ExplicitListProvider {
        @Bean("explicitStringList")
        public List<String> explicitStringList() {
            return List.of("one", "two");
        }
    }

    @Component
    public static class CollectionConsumer {

        private final GreetingService[] ctorArray;
        private final List<GreetingService> ctorList;
        private final Collection<GreetingService> ctorCollection;
        private final Set<GreetingService> ctorSet;
        private final Map<String, GreetingService> ctorMap;
        private final List<? extends GreetingService> ctorWildcardList;
        private final List<SingleComponentBean> ctorSingleComponentList;

        @Autowired
        public GreetingService[] fieldArray;

        @Autowired
        public List<GreetingService> fieldList;

        @Autowired
        public Map<String, GreetingService> fieldMap;

        @Autowired
        @Qualifier("explicitStringList")
        public List<String> qualifiedExplicitList;

        @Value("{\"X\", \"Y\", \"Z\"}")
        public List<String> stringListFromValue;

        private Set<GreetingService> setterSet;
        private List<TestNeverDefinedBean> optionalEmptyList;
        private Set<TestNeverDefinedBean> optionalEmptySet;
        private Map<String, TestNeverDefinedBean> optionalEmptyMap;
        private TestNeverDefinedBean[] optionalEmptyArray;

        @Autowired
        public CollectionConsumer(
                GreetingService[] ctorArray,
                List<GreetingService> ctorList,
                Collection<GreetingService> ctorCollection,
                Set<GreetingService> ctorSet,
                Map<String, GreetingService> ctorMap,
                List<? extends GreetingService> ctorWildcardList,
                List<SingleComponentBean> ctorSingleComponentList) {
            this.ctorArray = ctorArray;
            this.ctorList = ctorList;
            this.ctorCollection = ctorCollection;
            this.ctorSet = ctorSet;
            this.ctorMap = ctorMap;
            this.ctorWildcardList = ctorWildcardList;
            this.ctorSingleComponentList = ctorSingleComponentList;
        }

        @Autowired
        public void setSetterSet(Set<GreetingService> setterSet) {
            this.setterSet = setterSet;
        }

        @Autowired(required = false)
        public void setOptionalEmptyList(List<TestNeverDefinedBean> optionalEmptyList) {
            this.optionalEmptyList = optionalEmptyList;
        }

        @Autowired(required = false)
        public void setOptionalEmptySet(Set<TestNeverDefinedBean> optionalEmptySet) {
            this.optionalEmptySet = optionalEmptySet;
        }

        @Autowired(required = false)
        public void setOptionalEmptyMap(Map<String, TestNeverDefinedBean> optionalEmptyMap) {
            this.optionalEmptyMap = optionalEmptyMap;
        }

        @Autowired(required = false)
        public void setOptionalEmptyArray(TestNeverDefinedBean[] optionalEmptyArray) {
            this.optionalEmptyArray = optionalEmptyArray;
        }

        public GreetingService[] getCtorArray() {
            return ctorArray;
        }

        public List<GreetingService> getCtorList() {
            return ctorList;
        }

        public Collection<GreetingService> getCtorCollection() {
            return ctorCollection;
        }

        public Set<GreetingService> getCtorSet() {
            return ctorSet;
        }

        public Map<String, GreetingService> getCtorMap() {
            return ctorMap;
        }

        public List<? extends GreetingService> getCtorWildcardList() {
            return ctorWildcardList;
        }

        public List<SingleComponentBean> getCtorSingleComponentList() {
            return ctorSingleComponentList;
        }

        public Set<GreetingService> getSetterSet() {
            return setterSet;
        }

        public List<TestNeverDefinedBean> getOptionalEmptyList() {
            return optionalEmptyList;
        }

        public Set<TestNeverDefinedBean> getOptionalEmptySet() {
            return optionalEmptySet;
        }

        public Map<String, TestNeverDefinedBean> getOptionalEmptyMap() {
            return optionalEmptyMap;
        }

        public TestNeverDefinedBean[] getOptionalEmptyArray() {
            return optionalEmptyArray;
        }
    }

    public interface Worker {
        String work();
    }

    @Component
    public static class SimpleWorker implements Worker {
        @Override
        public String work() {
            return "unnamed-worker";
        }
    }

    @Component
    public static class ExplicitFqcnWorkerConfig {
        @Bean("com.aspectran.core.component.bean.collection.CollectionAutowireBeanTest$SimpleWorker")
        public Worker explicitFqcnWorker() {
            return () -> "explicit-fqcn-worker";
        }
    }

    @Component
    @Profile("missing-required-collection")
    public static class MissingRequiredCollectionConsumer {
        @Autowired
        public MissingRequiredCollectionConsumer(List<TestNeverDefinedBean> missing) {
        }
    }

    @Test
    void testMultiBeanAutowiring(@NonNull ActivityContext context) {
        BeanRegistry beanRegistry = context.getBeanRegistry();
        CollectionConsumer consumer = beanRegistry.getBean(CollectionConsumer.class);
        assertNotNull(consumer);

        Set<String> expectedGreetings = Set.of("안녕하세요", "Hello", "Bonjour");

        // Constructor injection
        assertEquals(3, consumer.getCtorArray().length);
        assertEquals(3, consumer.getCtorList().size());
        assertEquals(3, consumer.getCtorCollection().size());
        assertEquals(3, consumer.getCtorSet().size());
        assertEquals(3, consumer.getCtorMap().size());
        assertEquals(3, consumer.getCtorWildcardList().size());

        assertEquals(expectedGreetings, consumer.getCtorList().stream()
                .map(GreetingService::greet).collect(Collectors.toSet()));
        assertEquals(expectedGreetings, consumer.getCtorSet().stream()
                .map(GreetingService::greet).collect(Collectors.toSet()));

        // Map keys: explicit bean IDs and FQCN fallback for unnamed @Component bean
        Map<String, GreetingService> ctorMap = consumer.getCtorMap();
        assertEquals("안녕하세요", ctorMap.get("korean").greet());
        assertEquals("Hello", ctorMap.get("english").greet());
        assertEquals("Bonjour", ctorMap.get(UnnamedGreetingService.class.getName()).greet());

        // Standalone @Component bean (no interfaces, no @Bean) via List<T>
        assertEquals(1, consumer.getCtorSingleComponentList().size());
        assertEquals("pong", consumer.getCtorSingleComponentList().get(0).ping());

        // Field injection
        assertEquals(3, consumer.fieldArray.length);
        assertEquals(3, consumer.fieldList.size());
        assertEquals(3, consumer.fieldMap.size());

        // Setter injection
        assertEquals(3, consumer.getSetterSet().size());

        // @Autowired(required = false) with zero matching beans returns empty containers
        assertNotNull(consumer.getOptionalEmptyList());
        assertTrue(consumer.getOptionalEmptyList().isEmpty());
        assertNotNull(consumer.getOptionalEmptySet());
        assertTrue(consumer.getOptionalEmptySet().isEmpty());
        assertNotNull(consumer.getOptionalEmptyMap());
        assertTrue(consumer.getOptionalEmptyMap().isEmpty());
        assertNotNull(consumer.getOptionalEmptyArray());
        assertEquals(0, consumer.getOptionalEmptyArray().length);

        // @Qualifier on List<String> continues to resolve single qualified bean
        assertEquals(List.of("one", "two"), consumer.qualifiedExplicitList);

        // @Value on List<String> continues to evaluate expression rather than collecting beans
        assertEquals(List.of("X", "Y", "Z"), consumer.stringListFromValue);

        // Programmatic BeanRegistry.getBeanMapOfType lookup
        Map<String, GreetingService> mapFromRegistry = beanRegistry.getBeanMapOfType(GreetingService.class);
        assertNotNull(mapFromRegistry);
        assertEquals(3, mapFromRegistry.size());
        assertEquals("안녕하세요", mapFromRegistry.get("korean").greet());

        // Map key collision between explicit bean ID == FQCN and unnamed @Component bean
        Map<String, Worker> workerMap = beanRegistry.getBeanMapOfType(Worker.class);
        assertNotNull(workerMap);
        assertEquals(2, workerMap.size());
        String fqcnKey = SimpleWorker.class.getName();
        assertEquals("explicit-fqcn-worker", workerMap.get(fqcnKey).work());
        assertEquals("unnamed-worker", workerMap.get(fqcnKey + "#0").work());
    }

    @Test
    void testMissingRequiredMultiBeanThrowsException() {
        ActivityContextBuilder builder = new HybridActivityContextBuilder();
        builder.setBasePackages("com.aspectran.core.component.bean.collection");
        builder.setActiveProfiles("missing-required-collection");
        try {
            assertThrows(ActivityContextBuilderException.class, () -> builder.build());
        } finally {
            builder.destroy();
        }
    }

}
