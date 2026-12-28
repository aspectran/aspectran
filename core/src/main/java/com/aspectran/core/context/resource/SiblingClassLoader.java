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

import com.aspectran.utils.ClassUtils;
import com.aspectran.utils.ObjectUtils;
import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static com.aspectran.utils.ClassUtils.PACKAGE_SEPARATOR_CHAR;

/**
 * A specialized {@link ClassLoader} for Aspectran that modifies the standard Java delegation model.
 * Instead of a "parent-first" approach, this class loader uses a "sibling-first" strategy.
 * When a class or resource is requested, it first searches within its own resources and those
 * of its "sibling" class loaders. Only if the resource is not found among the siblings does it
 * delegate the request to the parent class loader.
 *
 * <p>This mechanism is essential for Aspectran's modular architecture, allowing different modules
 * (each with its own class loader) to share classes and resources as if they were in the same
 * logical classpath. It is also the foundation for the hot-reloading feature, enabling dynamic
 * updates to the application without a full restart.</p>
 *
 * <p>For fast lookups across large sibling hierarchies, the root loader lazily builds and caches
 * a flattened {@link ResourceIndex} combining all sibling loaders and their resource entries.
 * Any structural change or {@link #reload()} invalidates the cached index.</p>
 *
 * @see ResourceManager
 * @see LocalResourceManager
 */
public final class SiblingClassLoader extends ClassLoader {

    static {
        ClassLoader.registerAsParallelCapable();
    }

    /** A unique identifier for this class loader instance. */
    private final int id;

    /** The root class loader of the entire sibling group. */
    private final SiblingClassLoader root;

    /** A flag indicating whether this is the first child of its parent. */
    private final boolean firstborn;

    /** The file system path (directory or JAR) that this class loader manages. */
    private final String resourceLocation;

    /** The resource manager responsible for scanning and caching resources from the location. */
    private final ResourceManager resourceManager;

    /** The list of other class loaders that are siblings to this one. */
    private final List<SiblingClassLoader> siblings = new CopyOnWriteArrayList<>();

    /** A set of fully qualified class names to be excluded from this class loader. */
    private volatile Set<String> excludeClassNames;

    /** A set of package names to be excluded from this class loader. */
    private volatile Set<String> excludePackageNames;

    /** A counter for how many times this class loader has been reloaded. */
    private final AtomicInteger reloadedCount = new AtomicInteger();

    /** Flattened sibling list and unified resource lookup index cached on the root loader. */
    private volatile ResourceIndex resourceIndex;

    /**
     * Creates a new root SiblingClassLoader with the default parent class loader.
     * @throws InvalidResourceException if an error occurs during initialization
     */
    public SiblingClassLoader() throws InvalidResourceException {
        this(null, (ClassLoader)null);
    }

    /**
     * Creates a new root SiblingClassLoader with a specified name and the default parent.
     * @param name the name of the class loader
     * @throws InvalidResourceException if an error occurs during initialization
     */
    public SiblingClassLoader(String name) throws InvalidResourceException {
        this(name, (ClassLoader)null);
    }

    /**
     * Creates a new root SiblingClassLoader with a specified name and parent.
     * This constructor establishes the root of a new sibling hierarchy.
     * @param name the name of the class loader, or {@code null} for an anonymous loader
     * @param parent the parent class loader for delegation
     * @throws InvalidResourceException if an error occurs during initialization
     */
    public SiblingClassLoader(@Nullable String name, @Nullable ClassLoader parent) throws InvalidResourceException {
        super(name, parent != null ? parent : ClassUtils.getDefaultClassLoader());

        this.id = 1000;
        this.root = this;
        this.firstborn = true;
        this.resourceLocation = null;
        this.resourceManager = new LocalResourceManager(this);
    }

    /**
     * Creates a new root SiblingClassLoader with specified resource locations.
     * @param resourceLocations paths to directories or JAR files
     * @throws InvalidResourceException if a resource location is invalid
     */
    public SiblingClassLoader(String[] resourceLocations) throws InvalidResourceException {
        this(null, null, resourceLocations);
    }

    /**
     * Creates a new root SiblingClassLoader with a name and specified resource locations.
     * @param name the name of the class loader
     * @param resourceLocations paths to directories or JAR files
     * @throws InvalidResourceException if a resource location is invalid
     */
    public SiblingClassLoader(String name, String[] resourceLocations) throws InvalidResourceException {
        this(name, null, resourceLocations);
    }

    /**
     * Creates a new root SiblingClassLoader with a parent and specified resource locations.
     * @param parent the parent class loader
     * @param resourceLocations paths to directories or JAR files
     * @throws InvalidResourceException if a resource location is invalid
     */
    public SiblingClassLoader(ClassLoader parent, String[] resourceLocations) throws InvalidResourceException {
        this(null, parent, resourceLocations);
    }

    /**
     * Creates a new root SiblingClassLoader with a name, parent, and specified resource locations.
     * @param name the name of the class loader
     * @param parent the parent class loader
     * @param resourceLocations paths to directories or JAR files
     * @throws InvalidResourceException if a resource location is invalid
     */
    public SiblingClassLoader(
            @Nullable String name, @Nullable ClassLoader parent, String @Nullable [] resourceLocations)
            throws InvalidResourceException {
        this(name, parent != null ? parent : ClassUtils.getDefaultClassLoader());
        if (resourceLocations != null) {
            createSibling(resourceLocations);
        }
    }

    /**
     * Private constructor for creating a non-root (child) sibling class loader.
     * @param name the name of the class loader
     * @param parent the parent SiblingClassLoader
     * @param resourceLocation the resource path for this new sibling
     * @throws InvalidResourceException if the resource location is invalid
     */
    private SiblingClassLoader(
            @Nullable String name, @NonNull SiblingClassLoader parent, @Nullable String resourceLocation)
            throws InvalidResourceException {
        super(name, parent);

        int numOfSiblings = parent.addSibling(this);

        this.id = (Math.abs(parent.getId() / 1000) + 1) * 1000 + numOfSiblings;
        this.root = parent.getRoot();
        this.firstborn = (numOfSiblings == 1);
        this.resourceLocation = resourceLocation;
        this.resourceManager = new LocalResourceManager(this, resourceLocation);
    }

    /**
     * Creates a new sibling for the parent class loader to manage a new resource location.
     * @param resourceLocation the resource path for the new sibling
     * @throws InvalidResourceException if the resource location is invalid
     */
    void joinSibling(String resourceLocation) throws InvalidResourceException {
        SiblingClassLoader parent = (SiblingClassLoader)getParent();
        parent.createSibling(resourceLocation);
    }

    /**
     * Creates multiple siblings from an array of resource locations.
     * @param resourceLocations the resource paths to create siblings for
     * @throws InvalidResourceException if a resource location is invalid
     */
    private void createSibling(String @NonNull [] resourceLocations) throws InvalidResourceException {
        SiblingClassLoader scl = this;
        for (String resourceLocation : resourceLocations) {
            if (resourceLocation != null && !resourceLocation.isEmpty()) {
                scl = scl.createSibling(resourceLocation);
            }
        }
    }

    /**
     * Creates a single new sibling for a given resource location.
     * Only the 'firstborn' of a parent can create other siblings.
     * @param resourceLocation the resource path for the new sibling
     * @return the newly created SiblingClassLoader
     * @throws InvalidResourceException if the resource location is invalid
     */
    @NonNull
    private SiblingClassLoader createSibling(String resourceLocation) throws InvalidResourceException {
        if (!firstborn) {
            throw new IllegalStateException("Only the firstborn can create other siblings");
        }
        return new SiblingClassLoader(getName(), this, resourceLocation);
    }

    /**
     * Registers package names to be excluded from this class loader.
     * Any class within these packages will be loaded by the parent class loader.
     * @param packageNames package names to exclude (e.g., "java.lang", "com.mycorp.shared")
     */
    public synchronized void excludePackage(String... packageNames) {
        if (packageNames != null && packageNames.length > 0) {
            Set<String> newSet = (excludePackageNames != null ? new HashSet<>(excludePackageNames) : new HashSet<>());
            for (String packageName : packageNames) {
                if (packageName != null) {
                    newSet.add(packageName + PACKAGE_SEPARATOR_CHAR);
                }
            }
            this.excludePackageNames = (newSet.isEmpty() ? null : Set.copyOf(newSet));
        } else {
            this.excludePackageNames = null;
        }
    }

    /**
     * Registers fully qualified class names to be excluded from this class loader.
     * The specified classes will be loaded by the parent class loader.
     * @param classNames fully qualified class names to exclude (e.g., "com.mycorp.LegacyClass")
     */
    public synchronized void excludeClass(String... classNames) {
        if (classNames != null && classNames.length > 0) {
            Set<String> newSet = (excludeClassNames != null ? new HashSet<>(excludeClassNames) : new HashSet<>());
            for (String className : classNames) {
                if (className != null && !isExcludedPackage(className)) {
                    newSet.add(className);
                }
            }
            this.excludeClassNames = (newSet.isEmpty() ? null : Set.copyOf(newSet));
        } else {
            this.excludeClassNames = null;
        }
    }

    /**
     * Checks if a class is excluded by either package or class name rules.
     * @param className the fully qualified class name
     * @return true if the class is excluded, false otherwise
     */
    private boolean isExcluded(String className) {
        return (isExcludedPackage(className) || isExcludedClass(className));
    }

    /**
     * Checks if a class belongs to an excluded package.
     * @param className the fully qualified class name
     * @return true if the class is in an excluded package, false otherwise
     */
    private boolean isExcludedPackage(String className) {
        Set<String> packageNames = excludePackageNames;
        if (packageNames != null) {
            for (String packageName : packageNames) {
                if (className.startsWith(packageName)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Checks if a class is explicitly excluded by name.
     * @param className the fully qualified class name
     * @return true if the class is excluded by name, false otherwise
     */
    private boolean isExcludedClass(String className) {
        Set<String> classNames = excludeClassNames;
        return (classNames != null && classNames.contains(className));
    }

    /**
     * Returns the unique ID of this class loader.
     * @return the class loader ID
     */
    public int getId() {
        return id;
    }

    /**
     * Returns the root of the sibling hierarchy.
     * @return the root SiblingClassLoader
     */
    public SiblingClassLoader getRoot() {
        return root;
    }

    /**
     * Checks if this instance is the root of the sibling hierarchy.
     * @return true if this is the root, false otherwise
     */
    public boolean isRoot() {
        return (this == root);
    }

    /**
     * Returns a list of immediate siblings of this class loader.
     * @return the list of siblings
     */
    public List<SiblingClassLoader> getSiblings() {
        return siblings;
    }

    /**
     * Adds a new sibling to this class loader's list of siblings.
     * @param sibling the SiblingClassLoader to add
     * @return the new number of siblings
     */
    private int addSibling(SiblingClassLoader sibling) {
        siblings.add(sibling);
        invalidateResourceIndex();
        return siblings.size();
    }

    /**
     * Checks if this class loader has any siblings.
     * @return true if there are one or more siblings, false otherwise
     */
    public boolean hasSiblings() {
        return !siblings.isEmpty();
    }

    /**
     * Checks if this is the firstborn child of its parent.
     * @return true if this is the firstborn, false otherwise
     */
    public boolean isFirstborn() {
        return firstborn;
    }

    /**
     * Returns the resource manager associated with this class loader.
     * @return the ResourceManager instance
     */
    public ResourceManager getResourceManager() {
        return resourceManager;
    }

    /**
     * Returns the resource location (path) managed by this class loader.
     * @return the resource location string
     */
    public String getResourceLocation() {
        return resourceLocation;
    }

    /**
     * Triggers a hot-reload of the entire sibling hierarchy, starting from the root.
     * This clears all cached resources and forces them to be re-discovered from their locations.
     * @throws InvalidResourceException if an error occurs during the reload
     */
    public void reload() throws InvalidResourceException {
        synchronized (root) {
            root.invalidateResourceIndex();
            reload(root);
        }
    }

    /**
     * Recursively reloads a class loader and its descendants.
     * @param self the class loader to reload
     * @throws InvalidResourceException if an error occurs during the reload
     */
    private void reload(@NonNull SiblingClassLoader self) throws InvalidResourceException {
        self.increaseReloadedCount();

        if (self.getResourceManager() != null) {
            self.getResourceManager().reset();
        }

        SiblingClassLoader firstborn = null;
        List<SiblingClassLoader> siblings = new ArrayList<>();
        for (SiblingClassLoader sibling : self.getSiblings()) {
            if (sibling.isFirstborn()) {
                firstborn = sibling;
            } else {
                siblings.add(sibling);
            }
        }
        if (!siblings.isEmpty()) {
            self.leave(siblings);
        }
        if (firstborn != null) {
            reload(firstborn);
        }
    }

    /**
     * Increments the reload counter.
     */
    private void increaseReloadedCount() {
        reloadedCount.incrementAndGet();
    }

    /**
     * Removes a list of siblings and releases their resources.
     * @param siblings the list of SiblingClassLoaders to remove
     */
    private void leave(@NonNull List<SiblingClassLoader> siblings) {
        for (SiblingClassLoader sibling : siblings) {
            ResourceManager rm = sibling.getResourceManager();
            if (rm != null) {
                rm.release();
            }
            this.siblings.remove(sibling);
        }
        invalidateResourceIndex();
    }

    /**
     * Overrides the default class loading logic to implement the sibling-first strategy.
     * The loading order is: (1) check if already loaded, (2) find in self and siblings,
     * (3) delegate to parent class loader.
     * @param name the fully qualified name of the class to load
     * @param resolve if {@code true}, the class will be linked
     * @return the resulting {@code Class} object
     * @throws ClassNotFoundException if the class could not be found
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            // First, check if the class has already been loaded
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                // Skip local/sibling search for java.* packages which cannot be defined by user class loaders
                if (!name.startsWith("java.")) {
                    try {
                        // Second, search from local/sibling repositories without throwing on miss
                        c = findLocalClass(name);
                    } catch (ClassNotFoundException e) {
                        // ignored
                    }
                }
                if (c == null) {
                    // If not found locally, delegate to the parent classloader
                    ClassLoader parent = root.getParent();
                    if (parent != null) {
                        if (name.startsWith("[")) {
                            c = Class.forName(name, false, parent);
                        } else {
                            // Avoid @CallerSensitive / JNI Class.forName overhead for normal class names
                            c = parent.loadClass(name);
                        }
                    } else {
                        // If no parent, use the system class loader
                        c = findSystemClass(name);
                    }
                }
            }
            if (resolve) {
                resolveClass(c);
            }
            return c;
        }
    }

    /**
     * Finds the specified class within this class loader or any of its siblings.
     * @param name the fully qualified name of the class
     * @return the resulting {@code Class} object
     * @throws ClassNotFoundException if the class could not be found
     */
    @Override
    @NonNull
    public Class<?> findClass(String name) throws ClassNotFoundException {
        Objects.requireNonNull(name);
        Class<?> c = findLocalClass(name);
        if (c == null) {
            throw new ClassNotFoundException(name);
        }
        return c;
    }

    /**
     * Attempts to load and define a class from local or sibling resources without
     * constructing a {@link ClassNotFoundException} when the class is absent.
     * @param name the fully qualified name of the class
     * @return the defined {@code Class}, or {@code null} if not found or excluded
     * @throws ClassNotFoundException if the class bytes exist but cannot be read
     */
    @Nullable
    private Class<?> findLocalClass(@NonNull String name) throws ClassNotFoundException {
        try {
            byte[] classData = loadClassData(name);
            if (classData != null) {
                return defineClass(name, classData, 0, classData.length);
            }
            return null;
        } catch (InvalidResourceException e) {
            throw new ClassNotFoundException(name, e);
        }
    }

    /**
     * Loads the raw byte data for a class from the first sibling that contains it.
     * @param className the fully qualified name of the class
     * @return a byte array containing the class data, or {@code null} if not found or excluded
     * @throws InvalidResourceException if the class file is found but cannot be read
     */
    private byte @Nullable [] loadClassData(String className) throws InvalidResourceException {
        ResourceIndex index = getResourceIndex();
        if (index.isEmpty() || isExcluded(className)) {
            return null;
        }

        String resourceName = ResourceManager.classNameToResourceName(className);
        URL url = index.findFirst(resourceName);
        if (url == null) {
            return null;
        }

        try {
            URLConnection conn = url.openConnection();
            long contentLength = conn.getContentLengthLong();
            try (InputStream input = conn.getInputStream()) {
                // Pre-size the byte array via readNBytes when content length is known
                if (contentLength > 0 && contentLength <= Integer.MAX_VALUE) {
                    return input.readNBytes((int)contentLength);
                }
                return input.readAllBytes();
            }
        } catch (IOException e) {
            throw new InvalidResourceException("Unable to read class file: " + url, e);
        }
    }

    /**
     * Finds a resource using the sibling-first strategy.
     * @param name the name of the resource
     * @return a {@link URL} for the resource, or {@code null} if not found
     */
    @Override
    public URL getResource(String name) {
        // Search from local/sibling repositories first
        URL url = findResource(name);
        if (url == null) {
            // If not found, delegate to parent
            ClassLoader parent = root.getParent();
            if (parent != null) {
                url = parent.getResource(name);
            } else {
                url = getSystemClassLoader().getResource(name);
            }
        }
        return url;
    }

    /**
     * Finds all occurrences of a resource using the sibling-first strategy and including parent resources.
     * @param name the name of the resource
     * @return an enumeration of {@link URL}s for the resource
     * @throws IOException if an I/O error occurs
     */
    @Override
    @NonNull
    public Enumeration<URL> getResources(String name) throws IOException {
        Objects.requireNonNull(name);
        Enumeration<URL> parentResources = null;
        ClassLoader parent = root.getParent();
        if (parent != null) {
            parentResources = parent.getResources(name);
        }
        Enumeration<URL> localResources = findResources(name);
        if (parentResources == null) {
            return localResources;
        }
        if (!localResources.hasMoreElements()) {
            return parentResources;
        }
        return new CombinedEnumeration(parentResources, localResources);
    }

    /**
     * Finds the first occurrence of a resource within the sibling group.
     * @param name the name of the resource
     * @return a {@link URL} for the resource, or {@code null} if not found
     */
    @Override
    @Nullable
    public URL findResource(String name) {
        Objects.requireNonNull(name);
        ResourceIndex index = getResourceIndex();
        if (index.isEmpty()) {
            return null;
        }
        String normalizedName = ResourceEntries.normalizeName(name);
        return (normalizedName != null ? index.findFirst(normalizedName) : null);
    }

    /**
     * Finds all occurrences of a resource within the sibling group.
     * @param name the name of the resource
     * @return an enumeration of {@link URL}s for the resource
     */
    @Override
    @NonNull
    public Enumeration<URL> findResources(String name) {
        Objects.requireNonNull(name);
        ResourceIndex index = getResourceIndex();
        if (index.isEmpty()) {
            return Collections.emptyEnumeration();
        }
        String normalizedName = ResourceEntries.normalizeName(name);
        return (normalizedName != null ? index.findAll(normalizedName) : Collections.emptyEnumeration());
    }

    /**
     * Returns an enumeration of all resources found within the entire sibling group.
     * @return an enumeration of all resource {@link URL}s
     */
    @NonNull
    public Enumeration<URL> getAllResources() {
        return ResourceManager.findResources(getAllSiblings());
    }

    /**
     * Returns an iterator that traverses this class loader and all of its direct and indirect siblings.
     * @return an iterator for the entire sibling group
     */
    @NonNull
    public Iterator<SiblingClassLoader> getAllSiblings() {
        return new ArrayIterator<>(getResourceIndex().siblings);
    }

    /**
     * Invalidates the unified resource index cached on the root class loader.
     */
    void invalidateResourceIndex() {
        if (root.resourceIndex != null) {
            root.resourceIndex = null;
        }
    }

    /**
     * Returns the unified resource index from the root class loader, building it lazily if needed.
     * @return the cached or newly built {@link ResourceIndex}
     */
    @NonNull
    private ResourceIndex getResourceIndex() {
        ResourceIndex index = root.resourceIndex;
        if (index == null) {
            index = root.buildResourceIndex();
        }
        return index;
    }

    /**
     * Traverses the sibling hierarchy in breadth-first order to construct an immutable
     * {@link ResourceIndex} containing the flattened sibling array and merged resource map.
     * @return the built {@link ResourceIndex}
     */
    @NonNull
    private synchronized ResourceIndex buildResourceIndex() {
        ResourceIndex index = this.resourceIndex;
        if (index != null) {
            return index;
        }
        List<SiblingClassLoader> list = new ArrayList<>();
        Deque<SiblingClassLoader> queue = new ArrayDeque<>();
        queue.add(this);
        int totalResources = 0;
        while (!queue.isEmpty()) {
            SiblingClassLoader current = queue.poll();
            list.add(current);
            ResourceManager rm = current.getResourceManager();
            if (rm != null) {
                totalResources += rm.getNumberOfResources();
            }
            List<SiblingClassLoader> children = current.getSiblings();
            if (!children.isEmpty()) {
                queue.addAll(children);
            }
        }
        SiblingClassLoader[] allSiblings = list.toArray(new SiblingClassLoader[0]);
        Map<String, Object> entries;
        if (totalResources == 0) {
            entries = Collections.emptyMap();
        } else {
            entries = HashMap.newHashMap(totalResources);
            for (SiblingClassLoader sibling : allSiblings) {
                ResourceManager rm = sibling.getResourceManager();
                if (rm != null && rm.getNumberOfResources() > 0) {
                    for (Map.Entry<String, URL> entry : rm.getResourceEntries().entrySet()) {
                        String key = entry.getKey();
                        URL url = entry.getValue();
                        if (url == null) {
                            continue;
                        }
                        Object existing = entries.get(key);
                        if (existing == null) {
                            entries.put(key, url);
                        } else if (existing instanceof URL existingUrl) {
                            List<URL> urls = new ArrayList<>(4);
                            urls.add(existingUrl);
                            urls.add(url);
                            entries.put(key, urls);
                        } else if (existing instanceof List<?> existingList) {
                            @SuppressWarnings("unchecked")
                            List<URL> urls = (List<URL>)existingList;
                            urls.add(url);
                        }
                    }
                }
            }
        }
        index = new ResourceIndex(allSiblings, entries);
        this.resourceIndex = index;
        return index;
    }

    @Override
    public String toString() {
        String thisName = ObjectUtils.simpleIdentityToString(this);
        ToStringBuilder tsb = new ToStringBuilder(thisName);
        tsb.append("id", id);
        tsb.append("name", getName());
        if (getParent() instanceof SiblingClassLoader parent) {
            tsb.append("parent", parent.getId());
        } else if (getParent() != null) {
            tsb.append("parent", ObjectUtils.simpleIdentityToString(getParent()));
        }
        tsb.append("root", this == root);
        tsb.append("firstborn", firstborn);
        tsb.append("resourceLocation", resourceLocation);
        tsb.append("numberOfResources", resourceManager.getNumberOfResources());
        tsb.appendSize("numberOfSiblings", siblings);
        tsb.append("reloadedCount", reloadedCount.get());
        return tsb.toString();
    }

    /**
     * Immutable snapshot of the flattened sibling hierarchy and merged resource entries.
     * Unique entries store a {@link URL} directly to avoid list allocation, while entries
     * present in multiple siblings store a {@link List} of URLs in breadth-first order.
     */
    private static final class ResourceIndex {

        private final SiblingClassLoader[] siblings;

        private final Map<String, Object> entries;

        ResourceIndex(SiblingClassLoader[] siblings, Map<String, Object> entries) {
            this.siblings = siblings;
            this.entries = entries;
        }

        boolean isEmpty() {
            return entries.isEmpty();
        }

        @Nullable
        URL findFirst(@NonNull String normalizedName) {
            Object value = entries.get(normalizedName);
            if (value instanceof URL url) {
                return url;
            }
            if (value instanceof List<?> list) {
                return (URL)list.getFirst();
            }
            return null;
        }

        @NonNull
        Enumeration<URL> findAll(@NonNull String normalizedName) {
            Object value = entries.get(normalizedName);
            if (value == null) {
                return Collections.emptyEnumeration();
            }
            if (value instanceof URL url) {
                return new SingleUrlEnumeration(url);
            }
            @SuppressWarnings("unchecked")
            List<URL> list = (List<URL>)value;
            return Collections.enumeration(list);
        }

    }

    /**
     * Lightweight {@link Enumeration} backed by a single {@link URL}.
     */
    private static final class SingleUrlEnumeration implements Enumeration<URL> {

        private final URL url;

        private boolean hasMore = true;

        SingleUrlEnumeration(@NonNull URL url) {
            this.url = url;
        }

        @Override
        public boolean hasMoreElements() {
            return hasMore;
        }

        @Override
        public URL nextElement() {
            if (!hasMore) {
                throw new NoSuchElementException();
            }
            hasMore = false;
            return url;
        }

    }

    /**
     * {@link Enumeration} that yields all elements from the first enumeration followed by the second.
     */
    private static final class CombinedEnumeration implements Enumeration<URL> {

        private final Enumeration<URL> first;

        private final Enumeration<URL> second;

        private boolean firstDone;

        CombinedEnumeration(@NonNull Enumeration<URL> first, @NonNull Enumeration<URL> second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public boolean hasMoreElements() {
            if (!firstDone) {
                if (first.hasMoreElements()) {
                    return true;
                }
                firstDone = true;
            }
            return second.hasMoreElements();
        }

        @Override
        public URL nextElement() {
            if (!firstDone) {
                if (first.hasMoreElements()) {
                    return first.nextElement();
                }
                firstDone = true;
            }
            return second.nextElement();
        }

    }

    /**
     * Simple {@link Iterator} over a fixed array without intermediate collection wrappers.
     */
    private static final class ArrayIterator<T> implements Iterator<T> {

        private final T[] array;

        private int index;

        ArrayIterator(T @NonNull [] array) {
            this.array = array;
        }

        @Override
        public boolean hasNext() {
            return (index < array.length);
        }

        @Override
        public T next() {
            if (index >= array.length) {
                throw new NoSuchElementException();
            }
            return array[index++];
        }

    }

}
