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

import com.aspectran.utils.FileCopyUtils;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.SystemUtils;
import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static com.aspectran.core.context.config.AspectranConfig.WORK_PATH_PROPERTY;

/**
 * A concrete implementation of {@link ResourceManager} that discovers and manages resources
 * from a local file system location (a directory or a JAR file).
 * It scans the specified path, caches all found resources, and handles nested JAR files
 * by creating new {@link SiblingClassLoader} instances for them.
 *
 * @since 2014. 12. 18
 */
public class LocalResourceManager extends ResourceManager {

    private static final Logger logger = LoggerFactory.getLogger(LocalResourceManager.class);

    private static final String WORK_RESOURCE_DIRNAME_PREFIX = "_resource_";

    private final String resourceLocation;

    private final int resourceNameStart;

    private final SiblingClassLoader owner;

    private File workResourceDir;

    private File workResourceFile;

    /**
     * Constructs a resource manager without a specific location.
     * @param owner the SiblingClassLoader that owns this resource manager
     * @throws InvalidResourceException if an error occurs during initialization
     */
    LocalResourceManager(@NonNull SiblingClassLoader owner) throws InvalidResourceException {
        this(owner, null);
    }

    /**
     * Constructs a resource manager for a given location.
     * @param owner the SiblingClassLoader that owns this resource manager
     * @param resourceLocation the path to a directory or a JAR file
     * @throws InvalidResourceException if the location is invalid or an error occurs during scanning
     */
    LocalResourceManager(@NonNull SiblingClassLoader owner, @Nullable String resourceLocation)
            throws InvalidResourceException {
        super();

        this.owner = owner;

        if (StringUtils.hasLength(resourceLocation)) {
            File file = new File(resourceLocation);
            if (file.exists() && file.canRead()) {
                if (!file.isDirectory() && !StringUtils.endsWithIgnoreCase(resourceLocation, ResourceUtils.JAR_FILE_EXTENSION)) {
                    throw new InvalidResourceException("Invalid resource directory or jar file: " + file.getAbsolutePath());
                }
                this.resourceLocation = file.getAbsolutePath();
                this.resourceNameStart = this.resourceLocation.length() + 1;
                findResource(file);
            } else {
                if (logger.isDebugEnabled()) {
                    logger.debug("Non-existent or inaccessible resource location: {}", resourceLocation);
                }
                this.resourceLocation = null;
                this.resourceNameStart = 0;
            }
        } else {
            this.resourceLocation = null;
            this.resourceNameStart = 0;
        }

        if (owner.isRoot()) {
            boolean sweepable = true;
            ClassLoader parent = owner.getParent();
            while (parent != null) {
                if (parent instanceof SiblingClassLoader) {
                    sweepable = false;
                    break;
                }
                parent = parent.getParent();
            }
            if (sweepable) {
                sweepWorkResourceFiles();
            }
        }
    }

    /**
     * Releases all cached resources and deletes any temporary working JAR resources.
     */
    @Override
    public void release() {
        super.release();
        deleteWorkResources();
    }

    /**
     * Invalidates the owning class loader's unified resource index when resources change.
     */
    @Override
    protected void onResourceChanged() {
        owner.invalidateResourceIndex();
    }

    /**
     * Resets the resource manager by clearing the cache and re-scanning the resource location.
     * This is essential for hot-reloading capabilities.
     * @throws InvalidResourceException if an error occurs during re-scanning
     */
    @Override
    public void reset() throws InvalidResourceException {
        super.reset();

        if (resourceLocation != null) {
            findResource(new File(resourceLocation));
        }
    }

    /**
     * Initiates the resource discovery process from a given file or directory.
     * @param file the starting directory or JAR file
     * @throws InvalidResourceException if an error occurs during scanning
     */
    private void findResource(@NonNull File file) throws InvalidResourceException {
        try {
            if (file.isDirectory()) {
                List<File> jarFileList = new ArrayList<>();
                findResourceInDir(file, jarFileList);
                if (!jarFileList.isEmpty()) {
                    for (File jarFile : jarFileList) {
                        owner.joinSibling(jarFile.getAbsolutePath());
                    }
                }
            } else {
                findResourceFromJAR(file);
            }
        } catch (InvalidResourceException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidResourceException("Failed to find resource from [" + file + "]", e);
        }
    }

    /**
     * Recursively scans a directory for resources.
     * Files are added to the resource cache. Directories are scanned recursively.
     * Nested JAR files are collected to be loaded by new sibling class loaders.
     * @param dir the directory to scan
     * @param jarFileList a list to collect found JAR files
     * @throws InvalidResourceException if an error occurs during resource registration
     */
    private void findResourceInDir(@NonNull File dir, List<File> jarFileList) throws InvalidResourceException {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                String filePath = file.getAbsolutePath();
                String resourceName = filePath.substring(resourceNameStart);
                putResource(resourceName, file);
                if (file.isDirectory()) {
                    findResourceInDir(file, jarFileList);
                } else if (file.isFile()) {
                    if (StringUtils.endsWithIgnoreCase(filePath, ResourceUtils.JAR_FILE_EXTENSION)) {
                        jarFileList.add(file);
                    }
                }
            }
        }
    }

    /**
     * Scans a JAR file for resources.
     * To avoid file locking and to manage the lifecycle, the JAR is copied to a temporary
     * working directory. All entries from the JAR are then added to the resource cache.
     * @param target the JAR file to scan
     * @throws InvalidResourceException if the JAR file is invalid
     * @throws IOException if an I/O error occurs
     */
    private void findResourceFromJAR(File target) throws InvalidResourceException, IOException {
        String workPath = SystemUtils.getProperty(WORK_PATH_PROPERTY);
        File workResourceDir = null;
        if (workPath != null) {
            Path workDir = Path.of(workPath);
            if (Files.isDirectory(workDir) && Files.isWritable(workDir)) {
                workResourceDir = Files.createTempDirectory(workDir, WORK_RESOURCE_DIRNAME_PREFIX).toFile();
            }
        }
        if (workResourceDir == null) {
            workResourceDir = Files.createTempDirectory(WORK_RESOURCE_DIRNAME_PREFIX).toFile();
        }
        FileCopyUtils.copyFileToDirectory(target, workResourceDir);
        File workResourceFile = new File(workResourceDir, target.getName());
        this.workResourceDir = workResourceDir;
        this.workResourceFile = workResourceFile;
        // Precompute the JAR URL prefix once to avoid repeated file.toURI() stat calls per entry
        String jarUrlPrefix = ResourceUtils.JAR_URL_PREFIX + workResourceFile.toURI() + ResourceUtils.JAR_URL_SEPARATOR;
        try (JarFile jarFile = new JarFile(workResourceFile)) {
            for (Enumeration<JarEntry> entries = jarFile.entries(); entries.hasMoreElements(); ) {
                JarEntry entry = entries.nextElement();
                putResource(jarUrlPrefix, entry);
            }
        }
        // Note: deleteOnExit executes in reverse order (LIFO).
        // Register the directory first so that the contained file is deleted before the directory.
        workResourceDir.deleteOnExit();
        workResourceFile.deleteOnExit();
    }

    /**
     * Best-effort cleanup of the temporary JAR copy and its parent work directory.
     * Failures are logged at debug level because open URL/JAR caches on some platforms
     * may defer deletion until JVM exit via {@code deleteOnExit()}.
     */
    private void deleteWorkResources() {
        if (workResourceFile != null) {
            try {
                Files.deleteIfExists(workResourceFile.toPath());
            } catch (IOException e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to delete temp resource file: {}", workResourceFile, e);
                }
            }
            workResourceFile = null;
        }
        if (workResourceDir != null) {
            try {
                Files.deleteIfExists(workResourceDir.toPath());
            } catch (IOException e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to delete temp resource directory: {}", workResourceDir, e);
                }
            }
            workResourceDir = null;
        }
    }

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.appendForce("resourceLocation", resourceLocation);
        tsb.append("numberOfResources", getNumberOfResources());
        tsb.append("owner", owner);
        return tsb.toString();
    }

    /**
     * Cleans up old temporary resource directories from the application's work path.
     * This prevents disk space leaks from previous runs that may not have shut down cleanly.
     */
    private void sweepWorkResourceFiles() {
        String workPath = SystemUtils.getProperty(WORK_PATH_PROPERTY);
        if (workPath != null) {
            Path workDir = Path.of(workPath);
            if (Files.isDirectory(workDir) && Files.exists(workDir)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Sweeping {}{}* for old resource files", workDir.toAbsolutePath(), File.separatorChar);
                }
                try (Stream<Path> stream = Files.walk(workDir, 1, FileVisitOption.FOLLOW_LINKS)) {
                    stream
                        .filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith(WORK_RESOURCE_DIRNAME_PREFIX))
                        .forEach(p -> {
                            try (Stream<Path> stream2 = Files.walk(p)) {
                                stream2
                                    .sorted(Comparator.reverseOrder())
                                    .forEach(path -> {
                                        try {
                                            if (logger.isTraceEnabled()) {
                                                logger.trace("Delete temp resource: {}", path);
                                            }
                                            Files.deleteIfExists(path);
                                        } catch (IOException e) {
                                            logger.warn("Failed to delete temp resource: {}", path, e);
                                        }
                                    });
                            } catch (IOException e) {
                                logger.warn("Failed to walk temp resource directory: {}", p, e);
                            }
                        });
                } catch (IOException e) {
                    logger.warn("Inaccessible temp path: {}", workPath, e);
                }
            }
        }
    }

}
