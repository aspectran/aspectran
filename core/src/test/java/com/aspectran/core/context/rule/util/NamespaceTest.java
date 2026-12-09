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
package com.aspectran.core.context.rule.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * <p>Created: 2023/06/18</p>
 */
class NamespaceTest {

    @Test
    void parseNamespace() {
        Namespace ns = Namespace.of(".abc.def.ghi.");
        assertNotNull(ns);
        assertArrayEquals(new String[] {"abc", "def", "ghi"}, ns.getNames());
        assertFalse(ns.isLeadingSlash());
        assertFalse(ns.isTrailingSlash());

        Namespace root = Namespace.of("/");
        assertNotNull(root);
        assertArrayEquals(new String[0], root.getNames());
        assertTrue(root.isLeadingSlash());
        assertTrue(root.isTrailingSlash());

        assertNull(Namespace.of(null));
        assertNull(Namespace.of("   "));
    }

    @Test
    void applyNamespace() {
        Namespace ns = Namespace.of("abc.def.ghi");
        assertNotNull(ns);
        assertEquals("abc.def.ghi.jkl.mno", ns.apply("jkl.mno"));

        Namespace root = Namespace.of("/");
        assertNotNull(root);
        assertNull(root.apply(null));
        assertEquals("lastName", root.apply("lastName"));
    }

    @Test
    void applyNamespaceForTranslet() {
        Namespace ns = Namespace.of("abc.def.ghi");
        assertNotNull(ns);
        assertEquals("abc/def/ghi/jkl/mno", ns.applyForTranslet("/jkl/mno"));
    }

    @Test
    void applyNamespaceForTranslet2() {
        Namespace ns = Namespace.of("/abc/def.ghi");
        assertNotNull(ns);
        assertEquals("/abc/def/ghi/jkl/mno/", ns.applyForTranslet("/jkl/mno/"));
    }

    @Test
    void applyNamespaceForTranslet3() {
        Namespace ns = Namespace.of("/abc/def.ghi/");
        assertNotNull(ns);
        assertEquals("/abc/def/ghi/", ns.applyForTranslet(""));
        assertEquals("/abc/def/ghi/", ns.applyForTranslet(null));
    }

    @Test
    void applyNamespaceForTransletRootAndTrailingSlash() {
        Namespace root = Namespace.of("/");
        assertNotNull(root);
        assertEquals("/", root.applyForTranslet(null));
        assertEquals("/", root.applyForTranslet(""));
        assertEquals("/", root.applyForTranslet("/"));
        assertEquals("/home/init", root.applyForTranslet("/home/init"));
        assertEquals("/home/init", root.applyForTranslet("home/init"));

        Namespace prefix = Namespace.of("/abc/def/");
        assertNotNull(prefix);
        assertEquals("/abc/def/home/init", prefix.applyForTranslet("/home/init"));
        assertEquals("/abc/def/home/init", prefix.applyForTranslet("home/init"));
        assertEquals("/abc/def/home/init/", prefix.applyForTranslet("/home/init/"));
    }

    @Test
    void applyTransletNamePattern() {
        String prefix = "/abc/def";
        String name = "/ghi";
        String suffix = ".apon";
        String result = Namespace.applyTransletNamePattern(prefix, name, suffix, false);
        assertEquals("/abc/def/ghi.apon", result);
    }

    @Test
    void applyTransletNamePattern2() {
        String prefix = "abc/def_";
        String name = "ghi/jkl";
        String suffix = ".apon";
        String result = Namespace.applyTransletNamePattern(prefix, name, suffix, false);
        assertEquals("abc/def_ghi/jkl.apon", result);
    }

    @Test
    void applyTransletNamePattern3() {
        String prefix = "/abc/def";
        String name = "/ghi";
        String suffix = "/jkl";
        String result = Namespace.applyTransletNamePattern(prefix, name, suffix, false);
        assertEquals("/abc/def/ghi/jkl", result);
    }

    @Test
    void applyTransletNamePattern4() {
        String prefix = "//abc//def";
        String name = "//ghi";
        String suffix = "//jkl//";
        String result = Namespace.applyTransletNamePattern(prefix, name, suffix, false);
        assertEquals("//abc//def//ghi//jkl//", result);
    }

    @Test
    void applyTransletNamePatternAbsolute() {
        String prefix = "/prefix";
        String name = "/absolute/translet";
        String suffix = ".apon";
        String result = Namespace.applyTransletNamePattern(prefix, name, suffix, true);
        assertEquals("/absolute/translet", result);
    }

}
