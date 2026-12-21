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
package com.aspectran.web.servlet.adapter;

import com.aspectran.core.component.bean.BeanInstance;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.type.ScopeType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link HttpSessionScope}, including serialization and lock/cache re-initialization.
 *
 * <p>Created: 2026-12-22</p>
 */
class HttpSessionScopeTest {

    @Test
    void testDeserializedHttpSessionScopeRemainsOperational() throws Exception {
        HttpSessionScope original = new HttpSessionScope();
        assertEquals(ScopeType.SESSION, original.getScopeType());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(original);
        }

        HttpSessionScope deserialized;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            deserialized = (HttpSessionScope) ois.readObject();
        }

        assertNotNull(deserialized.getScopeLock());
        BeanRule rule = new BeanRule();
        rule.setId("httpSessionBean");
        Object bean = new Object();
        BeanInstance instance = BeanInstance.forProduct(bean);

        deserialized.putBeanInstance(rule, instance);
        deserialized.publishBeanInstance(rule, instance);

        assertTrue(deserialized.containsBeanRule(rule));
        assertSame(instance, deserialized.getBeanInstanceFast(rule));
        assertSame(instance, deserialized.getBeanInstance(rule));
    }

}
