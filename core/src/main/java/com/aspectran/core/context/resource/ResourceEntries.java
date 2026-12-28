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

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.Serial;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.jar.JarEntry;

import static com.aspectran.utils.PathUtils.REGULAR_FILE_SEPARATOR_CHAR;
import static com.aspectran.utils.PathUtils.WINDOWS_FILE_SEPARATOR_CHAR;
import static com.aspectran.utils.ResourceUtils.JAR_URL_PREFIX;
import static com.aspectran.utils.ResourceUtils.JAR_URL_SEPARATOR;

/**
 * A specialized map that holds resource names and their corresponding URLs.
 * It extends {@link LinkedHashMap} to maintain the insertion order of resources.
 * Resource names are normalized to use forward slashes and no leading/trailing slashes for consistency.
 *
 * @since 2014. 12. 24
 */
public class ResourceEntries extends LinkedHashMap<String, URL> {

    @Serial
    private static final long serialVersionUID = -6936820061673430782L;

    /**
     * Constructs a new, empty, insertion-ordered {@code ResourceEntries} instance.
     */
    ResourceEntries() {
        super();
    }

    /**
     * Adds a resource entry from a {@link File} object.
     * @param name the name of the resource
     * @param file the resource file
     * @throws InvalidResourceException if the file's URL is malformed
     */
    public void putResource(@NonNull String name, @NonNull File file) throws InvalidResourceException {
        URL url;
        try {
            url = file.toURI().toURL();
        } catch (MalformedURLException e) {
            throw new InvalidResourceException("Invalid resource: " + file, e);
        }
        put(name, url);
    }

    /**
     * Adds a resource entry from a {@link JarEntry} within a JAR file.
     * @param file the JAR file
     * @param entry the entry within the JAR file
     * @throws InvalidResourceException if the resource URL is malformed
     */
    public void putResource(@NonNull File file, @NonNull JarEntry entry) throws InvalidResourceException {
        String jarUrlPrefix = JAR_URL_PREFIX + file.toURI() + JAR_URL_SEPARATOR;
        putResource(jarUrlPrefix, entry);
    }

    /**
     * Adds a resource entry from a {@link JarEntry} using a precomputed JAR URL prefix.
     * @param jarUrlPrefix the precomputed JAR URL prefix (e.g., {@code "jar:file:/path/to/file.jar!/"})
     * @param entry the entry within the JAR file
     * @throws InvalidResourceException if the resource URL is malformed
     */
    public void putResource(@NonNull String jarUrlPrefix, @NonNull JarEntry entry) throws InvalidResourceException {
        String resourceName = entry.getName();
        URL url;
        try {
            // e.g., "jar:file:///C:/proj/parser/jar/parser.jar!/test.xml"
            url = new URI(jarUrlPrefix + resourceName).toURL();
        } catch (URISyntaxException | MalformedURLException e) {
            throw new InvalidResourceException("Invalid resource: " + jarUrlPrefix + resourceName, e);
        }
        put(resourceName, url);
    }

    /**
     * Overrides the default {@code put} method to normalize the resource name before storing it.
     * Normalization includes replacing backslashes with forward slashes and removing leading/trailing slashes.
     * @param name the resource name to be normalized
     * @param url the resource URL
     * @return the previous value associated with {@code name}, or {@code null} if there was no mapping for {@code name}
     */
    @Override
    public URL put(@NonNull String name, URL url) {
        String normalizedName = normalizeName(name);
        return super.put(normalizedName != null ? normalizedName : name, url);
    }

    @Override
    public URL get(Object key) {
        String normalizedName = normalizeResourceName(key);
        return (normalizedName != null ? super.get(normalizedName) : null);
    }

    /**
     * Retrieves a resource URL using an already-normalized resource name without re-normalizing it.
     * @param normalizedName the normalized resource name
     * @return the resource URL, or {@code null} if not found
     */
    @Nullable
    URL getNormalized(@NonNull String normalizedName) {
        return super.get(normalizedName);
    }

    @Override
    public boolean containsKey(Object key) {
        String normalizedName = normalizeResourceName(key);
        return (normalizedName != null && super.containsKey(normalizedName));
    }

    @Override
    public URL remove(Object key) {
        String normalizedName = normalizeResourceName(key);
        return (normalizedName != null ? super.remove(normalizedName) : null);
    }

    @Nullable
    private static String normalizeResourceName(@Nullable Object key) {
        if (key instanceof String name) {
            return normalizeName(name);
        }
        return null;
    }

    /**
     * Normalizes a resource name by replacing backslashes with forward slashes and
     * stripping leading and trailing slashes.
     * @param name the raw resource name
     * @return the normalized resource name, or {@code null} if {@code name} is {@code null}
     */
    @Nullable
    static String normalizeName(@Nullable String name) {
        if (name == null) {
            return null;
        }
        String normalized = name.replace(WINDOWS_FILE_SEPARATOR_CHAR, REGULAR_FILE_SEPARATOR_CHAR);
        int start = 0;
        int end = normalized.length();
        if (end > 0 && normalized.charAt(0) == REGULAR_FILE_SEPARATOR_CHAR) {
            start = 1;
        }
        if (end > start && normalized.charAt(end - 1) == REGULAR_FILE_SEPARATOR_CHAR) {
            end--;
        }
        return (start == 0 && end == normalized.length()) ? normalized : normalized.substring(start, end);
    }

}
