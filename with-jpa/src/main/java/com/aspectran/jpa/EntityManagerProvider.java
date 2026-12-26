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
package com.aspectran.jpa;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Interface that provides access to a context-bound JPA {@link EntityManager}
 * and its associated {@link EntityManagerAdvice}.
 *
 * <p>Created: 2026. 4. 5.</p>
 */
public interface EntityManagerProvider {

    /**
     * Returns the current EntityManager bound to the current activity context.
     * @return the active EntityManager
     */
    EntityManager getEntityManager();

    /**
     * Returns the {@link EntityManagerAdvice} that manages the lifecycle of the
     * current EntityManager.
     * @return the EntityManagerAdvice
     */
    EntityManagerAdvice getEntityManagerAdvice();

    /**
     * Returns the {@link EntityManagerFactory} used by this provider.
     * @return the EntityManagerFactory
     */
    EntityManagerFactory getEntityManagerFactory();

    /**
     * Marks the current transaction as rollback-only so that commit performs a rollback instead.
     */
    default void setRollbackOnly() {
        getEntityManagerAdvice().setRollbackOnly();
    }

    /**
     * Returns whether the current transaction has been marked for rollback-only.
     * @return {@code true} if marked for rollback-only, {@code false} otherwise
     */
    default boolean isRollbackOnly() {
        return getEntityManagerAdvice().isRollbackOnly();
    }

}
