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
package com.aspectran.core.context.logging;

import org.jspecify.annotations.Nullable;

import java.util.ServiceLoader;

/**
 * Discovers an active {@link LoggingContextManager} SPI implementation via {@link ServiceLoader}.
 *
 * <p>Created: 2026-12-29</p>
 */
public final class LoggingContextManagerSupport {

    private LoggingContextManagerSupport() {
    }

    /**
     * Finds the first {@link LoggingContextManager} supporting the active SLF4J backend.
     * @param classLoader the class loader to search, or {@code null}
     * @return the supporting {@link LoggingContextManager}, or {@code null} if none is available
     */
    @Nullable
    @SuppressWarnings("Java9UndeclaredServiceUsage")
    public static LoggingContextManager find(@Nullable ClassLoader classLoader) {
        ClassLoader cl = (classLoader != null ? classLoader : LoggingContextManagerSupport.class.getClassLoader());
        for (LoggingContextManager manager : ServiceLoader.load(LoggingContextManager.class, cl)) {
            if (safeSupports(manager, cl)) {
                return manager;
            }
        }
        ClassLoader fallbackCl = LoggingContextManagerSupport.class.getClassLoader();
        if (fallbackCl != cl) {
            for (LoggingContextManager manager : ServiceLoader.load(LoggingContextManager.class, fallbackCl)) {
                if (safeSupports(manager, cl)) {
                    return manager;
                }
            }
        }
        return null;
    }

    private static boolean safeSupports(LoggingContextManager manager, ClassLoader classLoader) {
        try {
            return manager.supports(classLoader);
        } catch (Throwable ignored) {
            return false;
        }
    }

}
