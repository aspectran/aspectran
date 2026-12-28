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
package com.aspectran.core.context.builder.reload;

import com.aspectran.core.service.ServiceLifeCycle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.aspectran.utils.ResourceUtils.JAR_URL_SEPARATOR;
import static com.aspectran.utils.ResourceUtils.URL_PROTOCOL_JAR;

/**
 * A {@link Runnable} that detects changes in configuration and resource files
 * to trigger a context reload.
 * <p>It periodically checks the {@code lastModified} timestamp of registered resource files.
 * If a change is detected, it triggers a service restart via the {@link ServiceLifeCycle} interface.</p>
 *
 * @since 6.3.0
 */
public class ContextReloadingTask implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(ContextReloadingTask.class);

    private final ServiceLifeCycle serviceLifeCycle;

    private final Map<String, MonitoredResource> resourceMap = new HashMap<>();

    private final List<MonitoredResource> resourceList = new ArrayList<>();

    private boolean changeDetectedInPreviousRun;

    private volatile boolean restarting;

    /**
     * Instantiates a new ContextReloadingTask.
     * @param serviceLifeCycle the service life cycle to be controlled for restarts
     */
    public ContextReloadingTask(ServiceLifeCycle serviceLifeCycle) {
        this.serviceLifeCycle = serviceLifeCycle;
    }

    /**
     * Sets the classpath resources to be monitored for changes.
     * @param resources an enumeration of resource URLs, typically from a classloader
     */
    public void setResources(Enumeration<URL> resources) {
        if (resources == null) {
            return;
        }
        Set<String> seenJarPrefixes = new HashSet<>();
        while (resources.hasMoreElements()) {
            URL url = resources.nextElement();
            try {
                File file;
                if (URL_PROTOCOL_JAR.equals(url.getProtocol())) {
                    // Deduplicate entries within the same JAR before opening a JarURLConnection
                    String path = url.getPath();
                    int sepIndex = path.indexOf(JAR_URL_SEPARATOR);
                    if (sepIndex != -1) {
                        String jarPrefix = path.substring(0, sepIndex);
                        if (!seenJarPrefixes.add(jarPrefix)) {
                            continue;
                        }
                    }
                    JarURLConnection conn = (JarURLConnection)url.openConnection();
                    URL jarFileUrl = conn.getJarFileURL();
                    file = new File(jarFileUrl.toURI());
                } else {
                    file = new File(url.toURI());
                }
                addResource(file);
            } catch (Exception e) {
                logger.error("Failed to inspect resource for context reloading: {}", url, e);
            }
        }
    }

    /**
     * Adds a file-system based resource to be monitored for changes.
     * @param file the resource file to monitor
     */
    public void addResource(File file) {
        if (file == null) {
            return;
        }
        File absFile = file.getAbsoluteFile();
        long lastModified = absFile.lastModified();
        if (lastModified != 0L || absFile.exists()) {
            String filePath = absFile.getPath();
            MonitoredResource existing = resourceMap.get(filePath);
            if (existing != null) {
                existing.lastModified = lastModified;
            } else {
                MonitoredResource resource = new MonitoredResource(absFile, lastModified);
                resourceMap.put(filePath, resource);
                resourceList.add(resource);
            }
        }
    }

    /**
     * Returns whether there are any resources to monitor for current changes.
     * @return {@code true} if one or more monitored resources exist, otherwise {@code false}.
     */
    public boolean hasResources() {
        return !resourceList.isEmpty();
    }

    /**
     * Executes the check for modified resources. If a change is detected,
     * it triggers a service restart.
     */
    @Override
    public void run() {
        if (restarting || resourceList.isEmpty()) {
            return;
        }

        boolean changed = hasChanged();

        if (changed) {
            changeDetectedInPreviousRun = true;
        } else {
            if (changeDetectedInPreviousRun) {
                restarting = true;
                changeDetectedInPreviousRun = false;
                restartService();
            }
        }
    }

    private boolean hasChanged() {
        boolean changed = false;
        for (MonitoredResource resource : resourceList) {
            long lastModifiedTime = resource.file.lastModified();
            if (resource.lastModified != lastModifiedTime) {
                resource.lastModified = lastModifiedTime;
                changed = true;
                if (logger.isDebugEnabled()) {
                    if (lastModifiedTime > 0L) {
                        logger.debug("Detected modified resource: {}", resource.file.getPath());
                    } else {
                        logger.debug("Detected deleted resource: {}", resource.file.getPath());
                    }
                }
            }
        }
        return changed;
    }

    /**
     * Restarts the service through the {@link ServiceLifeCycle} interface.
     * This method is called internally when a file modification is detected.
     */
    private void restartService() {
        try {
            String message = "Resource file changes have been detected; restarting after a quiet period.";
            serviceLifeCycle.restart(message);
        } catch (Exception e) {
            logger.error("Failed to restart service after resource changes", e);
        } finally {
            restarting = false;
        }
    }

    /**
     * Holds a cached absolute {@link File} reference and its last known modification timestamp
     * to avoid per-scan {@code File} allocation and {@code Long} boxing.
     */
    private static final class MonitoredResource {

        private final File file;

        private long lastModified;

        MonitoredResource(File file, long lastModified) {
            this.file = file;
            this.lastModified = lastModified;
        }

    }

}
