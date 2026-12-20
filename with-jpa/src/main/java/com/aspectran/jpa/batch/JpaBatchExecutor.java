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
package com.aspectran.jpa.batch;

import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.Iterator;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/**
 * Utility and executor for chunked JPA batch operations that keep the
 * first-level persistence context bounded to avoid {@link OutOfMemoryError}
 * and dirty-checking degradation during bulk writes.
 *
 * <p>Supports standard JPA chunked {@code flush()} / {@code clear()} across all
 * providers as well as optional Hibernate {@code StatelessSession} batch
 * insertion when Hibernate is present at runtime.</p>
 */
public class JpaBatchExecutor {

    private static final String HIBERNATE_SESSION_FACTORY = "org.hibernate.SessionFactory";

    private static final String HIBERNATE_STATELESS_SESSION = "org.hibernate.StatelessSession";

    public static final int DEFAULT_BATCH_SIZE = 500;

    private int batchSize = DEFAULT_BATCH_SIZE;

    private boolean clearOnFlush = true;

    /**
     * Constructs a {@code JpaBatchExecutor} with the default batch size ({@value #DEFAULT_BATCH_SIZE}).
     */
    public JpaBatchExecutor() {
    }

    /**
     * Constructs a {@code JpaBatchExecutor} with the specified batch size.
     * @param batchSize number of items to process before flushing and clearing
     */
    public JpaBatchExecutor(int batchSize) {
        setBatchSize(batchSize);
    }

    /**
     * Returns the chunk batch size.
     * @return the batch size
     */
    public int getBatchSize() {
        return batchSize;
    }

    /**
     * Sets the chunk batch size (must be at least 1).
     * @param batchSize the batch size
     */
    public void setBatchSize(int batchSize) {
        Assert.isTrue(batchSize >= 1, "batchSize must be at least 1");
        this.batchSize = batchSize;
    }

    /**
     * Returns whether {@link EntityManager#clear()} is invoked after each batch flush.
     * @return {@code true} if cleared on flush (default), {@code false} otherwise
     */
    public boolean isClearOnFlush() {
        return clearOnFlush;
    }

    /**
     * Sets whether {@link EntityManager#clear()} is invoked after each batch flush.
     * @param clearOnFlush {@code true} to clear the persistence context, {@code false} otherwise
     */
    public void setClearOnFlush(boolean clearOnFlush) {
        this.clearOnFlush = clearOnFlush;
    }

    /**
     * Persists all entities in chunks, flushing and optionally clearing the
     * {@link EntityManager} every {@link #getBatchSize()} items.
     * @param <T> the entity type
     * @param entityManager the active entity manager
     * @param entities the entities to persist
     * @return the number of persisted entities
     */
    public <T> long persistAll(@NonNull EntityManager entityManager, @NonNull Iterable<T> entities) {
        return executeInChunks(entityManager, entities, EntityManager::persist);
    }

    /**
     * Persists all entities from a {@link Stream} in chunks.
     * @param <T> the entity type
     * @param entityManager the active entity manager
     * @param entities the entity stream
     * @return the number of persisted entities
     */
    public <T> long persistAll(@NonNull EntityManager entityManager, @NonNull Stream<T> entities) {
        Assert.notNull(entities, "entities must not be null");
        return executeInChunks(entityManager, entities.iterator(), EntityManager::persist);
    }

    /**
     * Merges all entities in chunks, flushing and optionally clearing the
     * {@link EntityManager} every {@link #getBatchSize()} items.
     * @param <T> the entity type
     * @param entityManager the active entity manager
     * @param entities the entities to merge
     * @return the number of merged entities
     */
    public <T> long mergeAll(@NonNull EntityManager entityManager, @NonNull Iterable<T> entities) {
        return executeInChunks(entityManager, entities, EntityManager::merge);
    }

    /**
     * Executes an arbitrary per-item operation in chunks, flushing and optionally
     * clearing the {@link EntityManager} after each chunk and at completion.
     * @param <T> the item type
     * @param entityManager the active entity manager
     * @param items the items to process
     * @param itemAction the operation to perform for each item
     * @return the total number of processed items
     */
    public <T> long executeInChunks(@NonNull EntityManager entityManager,
                                    @NonNull Iterable<T> items,
                                    @NonNull BiConsumer<EntityManager, T> itemAction) {
        Assert.notNull(items, "items must not be null");
        return executeInChunks(entityManager, items.iterator(), itemAction);
    }

    /**
     * Executes an arbitrary per-item operation over an {@link Iterator} in chunks.
     * @param <T> the item type
     * @param entityManager the active entity manager
     * @param iterator the item iterator
     * @param itemAction the operation to perform for each item
     * @return the total number of processed items
     */
    public <T> long executeInChunks(@NonNull EntityManager entityManager,
                                    @NonNull Iterator<T> iterator,
                                    @NonNull BiConsumer<EntityManager, T> itemAction) {
        Assert.notNull(entityManager, "entityManager must not be null");
        Assert.notNull(iterator, "iterator must not be null");
        Assert.notNull(itemAction, "itemAction must not be null");

        long count = 0L;
        int inBatch = 0;
        while (iterator.hasNext()) {
            T item = iterator.next();
            if (item != null) {
                itemAction.accept(entityManager, item);
                count++;
                inBatch++;
                if (inBatch >= batchSize) {
                    flushAndClear(entityManager);
                    inBatch = 0;
                }
            }
        }
        if (inBatch > 0) {
            flushAndClear(entityManager);
        }
        return count;
    }

    /**
     * Inserts entities using Hibernate's {@code StatelessSession} (bypassing first-level
     * caching and dirty checking) on the active {@link EntityManager}'s JDBC connection
     * when Hibernate is available, or falls back to {@link #persistAll(EntityManager, Iterable)}
     * on other JPA providers.
     * @param <T> the entity type
     * @param entityManager the active transactional entity manager
     * @param entities the entities to insert
     * @return the number of inserted entities
     */
    public <T> long insertStateless(@NonNull EntityManager entityManager, @NonNull Iterable<T> entities) {
        Assert.notNull(entityManager, "entityManager must not be null");
        Assert.notNull(entities, "entities must not be null");

        EntityManagerFactory emf = entityManager.getEntityManagerFactory();
        ClassLoader cl = emf.getClass().getClassLoader();
        if (!ClassUtils.isPresent(HIBERNATE_SESSION_FACTORY, cl)) {
            return persistAll(entityManager, entities);
        }

        Object sessionFactory = unwrapHibernateSessionFactory(emf, cl);
        if (sessionFactory == null) {
            return persistAll(entityManager, entities);
        }

        if (entityManager.isOpen() && entityManager.getTransaction().isActive()) {
            entityManager.flush();
        }
        long[] inserted = { 0L };
        entityManager.<Connection>runWithConnection(connection -> {
            try {
                Class<?> ssClass = ClassUtils.classForName(HIBERNATE_STATELESS_SESSION, false, cl);
                Method openMethod = sessionFactory.getClass().getMethod("openStatelessSession", Connection.class);
                Method insertMethod = ssClass.getMethod("insert", Object.class);
                Method closeMethod = ssClass.getMethod("close");
                Object statelessSession = openMethod.invoke(sessionFactory, connection);
                try {
                    for (T entity : entities) {
                        if (entity != null) {
                            insertMethod.invoke(statelessSession, entity);
                            inserted[0]++;
                        }
                    }
                } finally {
                    closeMethod.invoke(statelessSession);
                }
            } catch (Exception e) {
                throw new IllegalStateException("Failed to execute stateless batch insert", e);
            }
        });
        return inserted[0];
    }

    /**
     * Inserts entities in a standalone Hibernate {@code StatelessSession} transaction
     * (or standalone {@link EntityManager} transaction on other providers) directly
     * from the given {@link EntityManagerFactory}.
     * @param <T> the entity type
     * @param entityManagerFactory the entity manager factory
     * @param entities the entities to insert
     * @return the number of inserted entities
     */
    public <T> long insertStateless(@NonNull EntityManagerFactory entityManagerFactory, @NonNull Iterable<T> entities) {
        Assert.notNull(entityManagerFactory, "entityManagerFactory must not be null");
        Assert.notNull(entities, "entities must not be null");

        ClassLoader cl = entityManagerFactory.getClass().getClassLoader();
        Object sessionFactory = (ClassUtils.isPresent(HIBERNATE_SESSION_FACTORY, cl) ?
                unwrapHibernateSessionFactory(entityManagerFactory, cl) : null);

        if (sessionFactory != null) {
            try {
                Class<?> ssClass = ClassUtils.classForName(HIBERNATE_STATELESS_SESSION, false, cl);
                Method openMethod = sessionFactory.getClass().getMethod("openStatelessSession");
                Method getTxMethod = ssClass.getMethod("getTransaction");
                Method insertMethod = ssClass.getMethod("insert", Object.class);
                Method closeMethod = ssClass.getMethod("close");

                Object statelessSession = openMethod.invoke(sessionFactory);
                EntityTransaction tx = (EntityTransaction) getTxMethod.invoke(statelessSession);
                long count = 0L;
                try {
                    tx.begin();
                    for (T entity : entities) {
                        if (entity != null) {
                            insertMethod.invoke(statelessSession, entity);
                            count++;
                        }
                    }
                    tx.commit();
                    return count;
                } catch (Throwable ex) {
                    if (tx.isActive()) {
                        tx.rollback();
                    }
                    if (ex instanceof RuntimeException re) {
                        throw re;
                    }
                    throw new IllegalStateException("Failed during stateless batch insert", ex);
                } finally {
                    closeMethod.invoke(statelessSession);
                }
            } catch (RuntimeException re) {
                throw re;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to initialize Hibernate StatelessSession", e);
            }
        }

        try (EntityManager em = entityManagerFactory.createEntityManager()) {
            EntityTransaction tx = em.getTransaction();
            tx.begin();
            try {
                long count = persistAll(em, entities);
                tx.commit();
                return count;
            } catch (Throwable ex) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw ex;
            }
        }
    }

    private void flushAndClear(@NonNull EntityManager entityManager) {
        entityManager.flush();
        if (clearOnFlush) {
            entityManager.clear();
        }
    }

    @Nullable
    private static Object unwrapHibernateSessionFactory(@NonNull EntityManagerFactory emf, ClassLoader cl) {
        try {
            Class<?> sfClass = ClassUtils.classForName(HIBERNATE_SESSION_FACTORY, false, cl);
            return emf.unwrap(sfClass);
        } catch (Exception e) {
            return null;
        }
    }

}
