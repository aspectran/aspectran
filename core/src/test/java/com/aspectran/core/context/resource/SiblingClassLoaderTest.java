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
package com.aspectran.core.context.resource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SiblingClassLoaderTest {

    @Test
    void testRootClassLoader() throws InvalidResourceException {
        SiblingClassLoader root = new SiblingClassLoader("test-root");
        assertTrue(root.isRoot());
        assertTrue(root.isFirstborn());
        assertEquals("test-root", root.getName());
        assertEquals(1000, root.getId());
        assertNotNull(root.getResourceManager());
        assertFalse(root.hasSiblings());

        List<SiblingClassLoader> list = new ArrayList<>();
        root.getAllSiblings().forEachRemaining(list::add);
        assertEquals(1, list.size());
        assertEquals(root, list.getFirst());
    }

    @Test
    void testSiblingHierarchy() throws InvalidResourceException {
        String[] locations = new String[] {"/dummy/path1", "/dummy/path2"};
        SiblingClassLoader root = new SiblingClassLoader("hierarchy-root", null, locations);

        assertTrue(root.isRoot());
        List<SiblingClassLoader> allSiblings = new ArrayList<>();
        Iterator<SiblingClassLoader> iter = root.getAllSiblings();
        while (iter.hasNext()) {
            allSiblings.add(iter.next());
        }

        // root + 2 children
        assertEquals(3, allSiblings.size());
        assertEquals(root, allSiblings.getFirst());

        // Test reload
        root.reload();
        assertNotNull(root.getResourceManager());
    }

    @Test
    void testExclusions() throws InvalidResourceException {
        SiblingClassLoader root = new SiblingClassLoader("test-exclusions");
        root.excludePackage("java.lang", "com.example");
        root.excludeClass("com.test.SpecificClass");

        assertNotNull(root.toString());
    }

    @Test
    void testDirectoryAndJarResourceLookupAndReload(@TempDir Path tempDir) throws Exception {
        Path dir1 = Files.createDirectory(tempDir.resolve("dir1"));
        Path dir2 = Files.createDirectory(tempDir.resolve("dir2"));
        Files.writeString(dir1.resolve("shared.txt"), "from-dir1");
        Files.writeString(dir2.resolve("shared.txt"), "from-dir2");
        Files.writeString(dir2.resolve("only-dir2.txt"), "only-dir2");

        Path jarPath = dir2.resolve("sample.jar");
        byte[] sampleClassBytes;
        try (InputStream is = SampleHelper.class.getResourceAsStream("SiblingClassLoaderTest$SampleHelper.class")) {
            assertNotNull(is);
            sampleClassBytes = is.readAllBytes();
        }
        String sampleClassResource = ResourceManager.classNameToResourceName(SampleHelper.class.getName());
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
            jos.putNextEntry(new JarEntry("META-INF/"));
            jos.closeEntry();
            jos.putNextEntry(new JarEntry("shared.txt"));
            jos.write("from-jar".getBytes());
            jos.closeEntry();
            jos.putNextEntry(new JarEntry(sampleClassResource));
            jos.write(sampleClassBytes);
            jos.closeEntry();
        }

        String[] locations = new String[] {dir1.toString(), dir2.toString()};
        SiblingClassLoader loader = new SiblingClassLoader("test-lookup", getClass().getClassLoader(), locations);

        // First match wins in BFS order (dir1 -> dir2 -> jar)
        URL firstShared = loader.findResource("shared.txt");
        assertNotNull(firstShared);
        assertTrue(firstShared.toString().contains("dir1"));
        assertEquals(firstShared, loader.getResource("/shared.txt"));

        // findResources returns all matching sibling URLs in BFS order
        List<URL> allShared = new ArrayList<>();
        Enumeration<URL> sharedEnum = loader.findResources("shared.txt");
        while (sharedEnum.hasMoreElements()) {
            allShared.add(sharedEnum.nextElement());
        }
        assertEquals(3, allShared.size());

        // Missing resource returns null / empty enumeration
        assertNull(loader.findResource("does-not-exist.txt"));
        assertFalse(loader.findResources("does-not-exist.txt").hasMoreElements());

        // java.* classes are delegated directly to parent without failing
        assertEquals(String.class, loader.loadClass("java.lang.String"));
        assertThrows(ClassNotFoundException.class, () -> loader.findClass("com.example.MissingClass"));

        // Sibling-first class loading defines SampleHelper in SiblingClassLoader instead of parent
        Class<?> loadedClass = loader.loadClass(SampleHelper.class.getName());
        assertEquals(loader, loadedClass.getClassLoader());
        assertNotEquals(SampleHelper.class, loadedClass);

        // getResources combines parent and sibling resources
        Enumeration<URL> combined = loader.getResources("shared.txt");
        assertTrue(combined.hasMoreElements());

        // Reload picks up newly added resources and cleans up previous JAR temp files
        Files.writeString(dir1.resolve("reloaded.txt"), "reloaded");
        loader.reload();
        assertNotNull(loader.findResource("reloaded.txt"));

        // Excluded class delegates to parent instead of loading from sibling
        loader.excludePackage(SampleHelper.class.getPackageName());
        SiblingClassLoader excludedLoader = new SiblingClassLoader("test-excluded", getClass().getClassLoader(), locations);
        excludedLoader.excludeClass(SampleHelper.class.getName());
        assertEquals(SampleHelper.class, excludedLoader.loadClass(SampleHelper.class.getName()));
    }

    public static class SampleHelper {
    }

}
