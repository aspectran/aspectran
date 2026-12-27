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

import com.aspectran.test.web.servlet.mock.MockHttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link HttpSessionAdapter}.
 */
class HttpSessionAdapterTest {

    @Test
    void testGetAdapteeDoesNotCreateSessionImplicitly() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        HttpSessionAdapter adapter = new HttpSessionAdapter(request);

        assertNull(adapter.getAdaptee());
        assertNull(adapter.getAdaptee(false));
        assertNull(request.getSession(false));
        assertFalse(adapter.isValid());

        HttpSession created = adapter.getAdaptee(true);
        assertNotNull(created);
        assertTrue(adapter.isValid());
        assertSame(created, adapter.getAdaptee());
        assertSame(created, adapter.getAdaptee(false));
    }

}
