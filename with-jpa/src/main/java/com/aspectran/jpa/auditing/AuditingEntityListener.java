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
package com.aspectran.jpa.auditing;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * JPA entity listener that populates auditing fields ({@link CreatedDate},
 * {@link LastModifiedDate}, {@link CreatedBy}, {@link LastModifiedBy}) on
 * {@link PrePersist} and {@link PreUpdate} lifecycle events.
 *
 * <p>When an {@link com.aspectran.jpa.EntityManagerFactoryBean} initializes,
 * any configured {@link AuditingHandler} or {@link AuditorAware} bean in the
 * Aspectran context is automatically bound to this listener for the corresponding
 * {@link ClassLoader}. Even without explicit configuration, timestamp fields
 * are automatically populated using the system clock.</p>
 */
public class AuditingEntityListener {

    private static final AuditingHandler DEFAULT_HANDLER = new AuditingHandler();

    private static final Map<ClassLoader, AuditingHandler> handlersByClassLoader =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Nullable
    private AuditingHandler auditingHandler;

    /**
     * Associates an {@link AuditingHandler} with the given {@link ClassLoader}.
     * @param classLoader the application class loader
     * @param handler the auditing handler to register
     */
    public static void registerHandler(@Nullable ClassLoader classLoader, @Nullable AuditingHandler handler) {
        if (classLoader != null) {
            if (handler != null) {
                handlersByClassLoader.put(classLoader, handler);
            } else {
                handlersByClassLoader.remove(classLoader);
            }
        }
    }

    /**
     * Unregisters any {@link AuditingHandler} associated with the given {@link ClassLoader}.
     * @param classLoader the application class loader
     */
    public static void unregisterHandler(@Nullable ClassLoader classLoader) {
        if (classLoader != null) {
            handlersByClassLoader.remove(classLoader);
        }
    }

    /**
     * Unregisters the given {@link AuditingHandler} for the specified {@link ClassLoader}
     * only if it is currently mapped to that exact handler instance.
     * @param classLoader the application class loader
     * @param expectedHandler the expected handler instance
     */
    public static void unregisterHandler(@Nullable ClassLoader classLoader, @Nullable AuditingHandler expectedHandler) {
        if (classLoader != null && expectedHandler != null) {
            synchronized (handlersByClassLoader) {
                if (handlersByClassLoader.get(classLoader) == expectedHandler) {
                    handlersByClassLoader.remove(classLoader);
                }
            }
        }
    }

    /**
     * Sets a dedicated {@link AuditingHandler} for this listener instance.
     * @param auditingHandler the auditing handler
     */
    public void setAuditingHandler(@Nullable AuditingHandler auditingHandler) {
        this.auditingHandler = auditingHandler;
    }

    /**
     * Populates creation auditing metadata before the entity is persisted.
     * @param entity the entity being persisted
     */
    @PrePersist
    public void touchForCreate(@Nullable Object entity) {
        if (entity != null) {
            resolveHandler(entity).markCreated(entity);
        }
    }

    /**
     * Populates modification auditing metadata before the entity is updated.
     * @param entity the entity being updated
     */
    @PreUpdate
    public void touchForUpdate(@Nullable Object entity) {
        if (entity != null) {
            resolveHandler(entity).markModified(entity);
        }
    }

    @NonNull
    private AuditingHandler resolveHandler(@NonNull Object entity) {
        if (auditingHandler != null) {
            return auditingHandler;
        }
        ClassLoader entityClassLoader = entity.getClass().getClassLoader();
        AuditingHandler handler = findHandler(entityClassLoader);
        if (handler != null) {
            return handler;
        }
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null && tccl != entityClassLoader) {
            handler = findHandler(tccl);
            if (handler != null) {
                return handler;
            }
        }
        return DEFAULT_HANDLER;
    }

    @Nullable
    private static AuditingHandler findHandler(@Nullable ClassLoader targetClassLoader) {
        if (targetClassLoader == null) {
            return null;
        }
        synchronized (handlersByClassLoader) {
            AuditingHandler exact = handlersByClassLoader.get(targetClassLoader);
            if (exact != null) {
                return exact;
            }
            // Support child ClassLoaders (e.g., Aspectran SiblingClassLoader wrapping AppClassLoader)
            for (Map.Entry<ClassLoader, AuditingHandler> entry : handlersByClassLoader.entrySet()) {
                if (isDescendant(entry.getKey(), targetClassLoader)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    private static boolean isDescendant(@Nullable ClassLoader candidate, @NonNull ClassLoader ancestor) {
        ClassLoader current = candidate;
        while (current != null) {
            if (current == ancestor) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

}
