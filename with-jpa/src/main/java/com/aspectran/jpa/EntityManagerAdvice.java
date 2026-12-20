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

import com.aspectran.utils.Assert;
import com.aspectran.utils.ObjectUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.FlushModeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Advice bean that manages the lifecycle of a JPA {@link EntityManager}.
 *
 * <p>This advice handles the lazy creation, commitment, rollback, and closing
 * of an {@code EntityManager}, typically within the context of an Aspectran AOP
 * aspect. It provides declarative transaction management for JPA operations.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Lazy session initialization via {@link #getEntityManager()}</li>
 *   <li>Support for read-only mode (using {@link FlushModeType#COMMIT} and skipping commits)</li>
 *   <li>Automatic transaction management via {@link #transactional()}</li>
 *   <li>Automatic commit and rollback based on method execution outcomes</li>
 * </ul>
 *
 * @since 2015. 04. 03.
 */
public class EntityManagerAdvice {

    private static final Logger logger = LoggerFactory.getLogger(EntityManagerAdvice.class);

    private static final String JAKARTA_QUERY_TIMEOUT = "jakarta.persistence.query.timeout";

    private final Supplier<EntityManagerFactory> entityManagerFactorySupplier;

    private EntityManagerFactory entityManagerFactory;

    private EntityManager entityManager;

    private boolean readOnly;

    private boolean rollbackOnly;

    private int timeoutSeconds = -1;

    private long deadlineNanos;

    /**
     * Flag indicating whether the EntityManager was closed by external logic.
     * When set, transactional operations become no-ops.
     */
    private boolean arbitrarilyClosed;

    private boolean transactional;

    /**
     * Creates a new {@code EntityManagerAdvice} with the specified factory.
     * @param entityManagerFactory the factory to be used for creating {@link EntityManager} instances
     */
    public EntityManagerAdvice(EntityManagerFactory entityManagerFactory) {
        Assert.notNull(entityManagerFactory, "entityManagerFactory must not be null");
        this.entityManagerFactory = entityManagerFactory;
        this.entityManagerFactorySupplier = null;
    }

    /**
     * Creates a new {@code EntityManagerAdvice} with a lazy {@link EntityManagerFactory} supplier.
     * The supplier is invoked only when an {@link EntityManager} or factory is first needed.
     * @param entityManagerFactorySupplier the supplier resolving the target {@link EntityManagerFactory}
     */
    public EntityManagerAdvice(Supplier<EntityManagerFactory> entityManagerFactorySupplier) {
        Assert.notNull(entityManagerFactorySupplier, "entityManagerFactorySupplier must not be null");
        this.entityManagerFactorySupplier = entityManagerFactorySupplier;
    }

    /**
     * Returns whether this advice is in read-only mode.
     * @return {@code true} if read-only mode is enabled, {@code false} otherwise
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Sets whether this advice should operate in read-only mode.
     * @param readOnly {@code true} to enable read-only mode, {@code false} otherwise
     */
    public void setReadOnly(boolean readOnly) {
        ensureNotOpen();
        this.readOnly = readOnly;
    }

    /**
     * Returns whether the current transaction has been marked for rollback-only.
     * @return {@code true} if marked for rollback-only, {@code false} otherwise
     */
    public boolean isRollbackOnly() {
        return rollbackOnly;
    }

    /**
     * Marks the current transaction as rollback-only so that a subsequent {@link #commit()}
     * performs a rollback instead of committing.
     */
    public void setRollbackOnly() {
        this.rollbackOnly = true;
    }

    /**
     * Returns the transaction timeout in seconds, or {@code -1} if no timeout is configured.
     * @return the timeout in seconds
     */
    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    /**
     * Sets the transaction timeout in seconds.
     * @param timeoutSeconds the timeout in seconds, or {@code -1} for no timeout
     */
    public void setTimeoutSeconds(int timeoutSeconds) {
        ensureNotOpen();
        this.timeoutSeconds = timeoutSeconds;
    }

    /**
     * Returns the {@link EntityManagerFactory} used by this advice, resolving it
     * lazily if a supplier was provided.
     * @return the EntityManagerFactory
     */
    public EntityManagerFactory getEntityManagerFactory() {
        if (entityManagerFactory == null && entityManagerFactorySupplier != null) {
            entityManagerFactory = entityManagerFactorySupplier.get();
            Assert.state(entityManagerFactory != null, "EntityManagerFactory supplier returned null");
        }
        return entityManagerFactory;
    }

    /**
     * Returns the {@link EntityManager} currently managed by this advice.
     * @return the active {@link EntityManager}
     */
    public EntityManager getEntityManager() {
        if (entityManager == null) {
            if (arbitrarilyClosed) {
                throw new IllegalStateException("EntityManager has been arbitrarily closed and cannot be reopened lazily");
            }
            doOpen();
        }
        return entityManager;
    }

    /**
     * Returns whether the managed {@link EntityManager} is currently open.
     * @return true if the entity manager is open, false otherwise
     */
    public boolean isOpen() {
        return (entityManager != null);
    }

    /**
     * Returns whether a local transaction started by this advice is currently active.
     * @return {@code true} if transactional, {@code false} otherwise
     */
    public boolean isTransactional() {
        return (transactional && entityManager != null && entityManager.isOpen() &&
                entityManager.getTransaction().isActive());
    }

    /**
     * Lazily creates and holds an {@link EntityManager} if one is not already active.
     * This method prepares the advice for subsequent data access operations.
     */
    public void open() {
        doOpen();
    }

    private void doOpen() {
        if (entityManager == null) {
            entityManager = getEntityManagerFactory().createEntityManager();
            if (readOnly) {
                entityManager.setFlushMode(FlushModeType.COMMIT);
            }
            if (timeoutSeconds > 0) {
                entityManager.setProperty(JAKARTA_QUERY_TIMEOUT, (int) TimeUnit.SECONDS.toMillis(timeoutSeconds));
                if (deadlineNanos == 0L) {
                    deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
                }
            }

            if (logger.isTraceEnabled()) {
                logger.trace("{}{}{}", arbitrarilyClosed ? "Reopen " : "Open ",
                        ObjectUtils.simpleIdentityToString(entityManager),
                        readOnly ? " (readOnly)" : "");
            }

            arbitrarilyClosed = false;
        }
    }

    /**
     * Closes the managed {@link EntityManager} and releases associated resources.
     * If an active transaction is present, it will be rolled back. This method is safe to call multiple times.
     */
    public void close() {
        close(false);
    }

    /**
     * Closes the managed {@link EntityManager} and releases associated resources.
     * @param arbitrarily true if user code arbitrarily closes the entity manager, false otherwise
     */
    public void close(boolean arbitrarily) {
        if (entityManager != null) {
            EntityManager em = entityManager;
            arbitrarilyClosed = arbitrarily;
            try {
                rollbackTransaction();
            } finally {
                entityManager = null;
                if (em.isOpen()) {
                    em.close();
                    if (logger.isTraceEnabled()) {
                        logger.trace("Close {}", ObjectUtils.simpleIdentityToString(em));
                    }
                }
            }
        }
    }

    /**
     * Returns whether the {@link EntityManager} was marked as closed by an external process.
     * If {@code true}, this advice will no longer perform transactional operations to avoid conflicts.
     * @return {@code true} if the entity manager is considered externally closed; {@code false} otherwise
     */
    public boolean isArbitrarilyClosed() {
        return arbitrarilyClosed;
    }

    /**
     * Begins a new local transaction if one is not already active.
     * This operation is a no-op if the {@code EntityManager} has been marked as arbitrarily closed.
     */
    public void transactional() {
        if (arbitrarilyClosed) {
            return;
        }
        beginTransaction();
    }

    /**
     * Commits the active local transaction, or rolls back if marked as rollback-only.
     * This operation is a no-op if the advice is in read-only mode, or the
     * {@code EntityManager} is not open or has been marked as arbitrarily closed.
     */
    public void commit() {
        if (readOnly || isEntityManagerUnavailable()) {
            return;
        }
        if (rollbackOnly) {
            rollbackTransaction();
            return;
        }
        commitTransaction();
    }

    /**
     * Rolls back the active local transaction.
     * This operation is a no-op if the {@code EntityManager} is not open or has been marked as arbitrarily closed.
     */
    public void rollback() {
        if (isEntityManagerUnavailable()) {
            return;
        }
        rollbackTransaction();
    }

    /**
     * Starts a new transaction if one is not already active on the {@link EntityManager}.
     */
    private void beginTransaction() {
        EntityTransaction transaction = getEntityManager().getTransaction();
        if (!transaction.isActive()) {
            if (timeoutSeconds > 0 && deadlineNanos == 0L) {
                deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            }
            if (logger.isTraceEnabled()) {
                logger.trace("Begin transaction for {}", ObjectUtils.simpleIdentityToString(entityManager));
            }
            transaction.begin();
            transactional = true;
        }
    }

    /**
     * Commits the current transaction if it is active.
     */
    private void commitTransaction() {
        if (transactional) {
            try {
                if (entityManager != null && entityManager.isOpen()) {
                    EntityTransaction transaction = entityManager.getTransaction();
                    if (transaction.isActive()) {
                        if (deadlineNanos > 0L && System.nanoTime() > deadlineNanos) {
                            if (logger.isTraceEnabled()) {
                                logger.trace("Transaction timed out for {}", ObjectUtils.simpleIdentityToString(entityManager));
                            }
                            transaction.rollback();
                            throw new IllegalStateException("Transaction timed out after " + timeoutSeconds + " seconds");
                        }
                        if (logger.isTraceEnabled()) {
                            logger.trace("Commit transaction for {}", ObjectUtils.simpleIdentityToString(entityManager));
                        }
                        transaction.commit();
                    }
                }
            } finally {
                transactional = false;
                rollbackOnly = false;
                deadlineNanos = 0L;
            }
        }
    }

    /**
     * Rolls back the current transaction if it is active.
     */
    private void rollbackTransaction() {
        try {
            if (entityManager != null && entityManager.isOpen()) {
                EntityTransaction transaction = entityManager.getTransaction();
                if (transaction.isActive()) {
                    if (logger.isTraceEnabled()) {
                        logger.trace("Rollback transaction for {}", ObjectUtils.simpleIdentityToString(entityManager));
                    }
                    transaction.rollback();
                }
            }
        } finally {
            transactional = false;
            rollbackOnly = false;
            deadlineNanos = 0L;
        }
    }

    /**
     * Checks if the EntityManager is unavailable for operations.
     * @return true if the entity manager is not open or has been arbitrarily closed, false otherwise
     */
    private boolean isEntityManagerUnavailable() {
        return (entityManager == null || arbitrarilyClosed);
    }

    /**
     * Ensures that the EntityManager is not already open.
     * @throws IllegalStateException if the entity manager is already open
     */
    private void ensureNotOpen() {
        Assert.state(entityManager == null, "EntityManager is already open");
    }

}
