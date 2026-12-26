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

import com.aspectran.core.activity.InstantActivitySupport;
import com.aspectran.core.component.bean.annotation.Advisable;
import com.aspectran.jpa.tx.TransactionContext;
import com.aspectran.jpa.tx.TransactionContext.TransactionScope;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.ConnectionConsumer;
import jakarta.persistence.ConnectionFunction;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.FindOption;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockOption;
import jakarta.persistence.Query;
import jakarta.persistence.RefreshOption;
import jakarta.persistence.StoredProcedureQuery;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.CriteriaSelect;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.metamodel.Metamodel;

import java.util.List;
import java.util.Map;

/**
 * Base class for {@link EntityManager} agents that delegate calls to a context-bound
 * EntityManager while applying Aspectran AOP semantics.
 */
public abstract class AbstractEntityManagerAgent extends InstantActivitySupport
        implements EntityManager, EntityManagerProvider {

    @Advisable
    @Override
    public void persist(Object entity) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().persist(entity);
    }

    @Advisable
    @Override
    public <T> T merge(T entity) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().merge(entity);
    }

    @Advisable
    @Override
    public void remove(Object entity) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().remove(entity);
    }

    @Advisable
    @Override
    public <T> T find(Class<T> entityClass, Object primaryKey) {
        return getEntityManager().find(entityClass, primaryKey);
    }

    @Advisable
    @Override
    public <T> T find(Class<T> entityClass, Object primaryKey, Map<String, Object> properties) {
        return getEntityManager().find(entityClass, primaryKey, properties);
    }

    @Advisable
    @Override
    public <T> T find(Class<T> entityClass, Object primaryKey, LockModeType lockMode) {
        return getEntityManager().find(entityClass, primaryKey, lockMode);
    }

    @Advisable
    @Override
    public <T> T find(Class<T> entityClass, Object primaryKey, LockModeType lockMode, Map<String, Object> properties) {
        return getEntityManager().find(entityClass, primaryKey, lockMode, properties);
    }

    @Advisable
    @Override
    public <T> T find(Class<T> entityClass, Object primaryKey, FindOption... options) {
        return getEntityManager().find(entityClass, primaryKey, options);
    }

    @Advisable
    @Override
    public <T> T find(EntityGraph<T> entityGraph, Object primaryKey, FindOption... options) {
        return getEntityManager().find(entityGraph, primaryKey, options);
    }

    @Advisable
    @Override
    public <T> T getReference(Class<T> entityClass, Object primaryKey) {
        return getEntityManager().getReference(entityClass, primaryKey);
    }

    @Advisable
    @Override
    public <T> T getReference(T entity) {
        return getEntityManager().getReference(entity);
    }

    @Advisable
    @Override
    public void flush() {
        getEntityManager().flush();
    }

    @Advisable
    @Override
    public void setFlushMode(FlushModeType flushMode) {
        getEntityManager().setFlushMode(flushMode);
    }

    @Advisable
    @Override
    public FlushModeType getFlushMode() {
        return getEntityManager().getFlushMode();
    }

    @Advisable
    @Override
    public void lock(Object entity, LockModeType lockMode) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().lock(entity, lockMode);
    }

    @Advisable
    @Override
    public void lock(Object entity, LockModeType lockMode, Map<String, Object> properties) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().lock(entity, lockMode, properties);
    }

    @Advisable
    @Override
    public void lock(Object entity, LockModeType lockMode, LockOption... options) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().lock(entity, lockMode, options);
    }

    @Advisable
    @Override
    public void refresh(Object entity) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().refresh(entity);
    }

    @Advisable
    @Override
    public void refresh(Object entity, Map<String, Object> properties) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().refresh(entity, properties);
    }

    @Advisable
    @Override
    public void refresh(Object entity, LockModeType lockMode) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().refresh(entity, lockMode);
    }

    @Advisable
    @Override
    public void refresh(Object entity, LockModeType lockMode, Map<String, Object> properties) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().refresh(entity, lockMode, properties);
    }

    @Advisable
    @Override
    public void refresh(Object entity, RefreshOption... options) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().refresh(entity, options);
    }

    @Advisable
    @Override
    public void clear() {
        getEntityManager().clear();
    }

    @Advisable
    @Override
    public void detach(Object entity) {
        getEntityManager().detach(entity);
    }

    @Advisable
    @Override
    public boolean contains(Object entity) {
        return getEntityManager().contains(entity);
    }

    @Advisable
    @Override
    public LockModeType getLockMode(Object entity) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().getLockMode(entity);
    }

    @Advisable
    @Override
    public void setCacheRetrieveMode(CacheRetrieveMode cacheRetrieveMode) {
        getEntityManager().setCacheRetrieveMode(cacheRetrieveMode);
    }

    @Advisable
    @Override
    public void setCacheStoreMode(CacheStoreMode cacheStoreMode) {
        getEntityManager().setCacheStoreMode(cacheStoreMode);
    }

    @Advisable
    @Override
    public CacheRetrieveMode getCacheRetrieveMode() {
        return getEntityManager().getCacheRetrieveMode();
    }

    @Advisable
    @Override
    public CacheStoreMode getCacheStoreMode() {
        return getEntityManager().getCacheStoreMode();
    }

    @Advisable
    @Override
    public void setProperty(String propertyName, Object value) {
        getEntityManager().setProperty(propertyName, value);
    }

    @Advisable
    @Override
    public Map<String, Object> getProperties() {
        return getEntityManager().getProperties();
    }

    @Advisable
    @Override
    public Query createQuery(String qlString) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(qlString);
    }

    @Advisable
    @Override
    public <T> TypedQuery<T> createQuery(CriteriaQuery<T> criteriaQuery) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(criteriaQuery);
    }

    @Advisable
    @Override
    public <T> TypedQuery<T> createQuery(CriteriaSelect<T> selectQuery) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(selectQuery);
    }

    @Advisable
    @Override
    public Query createQuery(CriteriaUpdate<?> updateQuery) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(updateQuery);
    }

    @Advisable
    @Override
    public Query createQuery(CriteriaDelete<?> deleteQuery) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(deleteQuery);
    }

    @Advisable
    @Override
    public <T> TypedQuery<T> createQuery(String qlString, Class<T> resultClass) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(qlString, resultClass);
    }

    @Advisable
    @Override
    public Query createNamedQuery(String name) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNamedQuery(name);
    }

    @Advisable
    @Override
    public <T> TypedQuery<T> createNamedQuery(String name, Class<T> resultClass) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNamedQuery(name, resultClass);
    }

    @Advisable
    @Override
    public <T> TypedQuery<T> createQuery(TypedQueryReference<T> reference) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createQuery(reference);
    }

    @Advisable
    @Override
    public Query createNativeQuery(String sqlString) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNativeQuery(sqlString);
    }

    @Advisable
    @Override
    public <T> Query createNativeQuery(String sqlString, Class<T> resultClass) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNativeQuery(sqlString, resultClass);
    }

    @Advisable
    @Override
    public Query createNativeQuery(String sqlString, String resultSetMapping) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNativeQuery(sqlString, resultSetMapping);
    }

    @Advisable
    @Override
    public StoredProcedureQuery createNamedStoredProcedureQuery(String name) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createNamedStoredProcedureQuery(name);
    }

    @Advisable
    @Override
    public StoredProcedureQuery createStoredProcedureQuery(String procedureName) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createStoredProcedureQuery(procedureName);
    }

    @Advisable
    @Override
    public StoredProcedureQuery createStoredProcedureQuery(String procedureName, Class<?>... resultClasses) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createStoredProcedureQuery(procedureName, resultClasses);
    }

    @Advisable
    @Override
    public StoredProcedureQuery createStoredProcedureQuery(String procedureName, String... resultSetMappings) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().createStoredProcedureQuery(procedureName, resultSetMappings);
    }

    @Advisable
    @Override
    public void joinTransaction() {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().joinTransaction();
    }

    @Advisable
    @Override
    public boolean isJoinedToTransaction() {
        return getEntityManager().isJoinedToTransaction();
    }

    @Advisable
    @Override
    public <T> T unwrap(Class<T> cls) {
        return getEntityManager().unwrap(cls);
    }

    @Advisable
    @Override
    public Object getDelegate() {
        return getEntityManager().getDelegate();
    }

    @Advisable
    @Override
    public void close() {
        getEntityManagerAdvice().close(true);
    }

    @Advisable
    @Override
    public boolean isOpen() {
        EntityManagerAdvice advice = getEntityManagerAdvice();
        return (advice.isOpen() && advice.getEntityManager().isOpen());
    }

    @Advisable
    @Override
    public EntityTransaction getTransaction() {
        return getEntityManager().getTransaction();
    }

    @Advisable
    @Override
    public CriteriaBuilder getCriteriaBuilder() {
        return getEntityManagerFactory().getCriteriaBuilder();
    }

    @Advisable
    @Override
    public Metamodel getMetamodel() {
        return getEntityManagerFactory().getMetamodel();
    }

    @Advisable
    @Override
    public <T> EntityGraph<T> createEntityGraph(Class<T> rootType) {
        return getEntityManager().createEntityGraph(rootType);
    }

    @Advisable
    @Override
    public EntityGraph<?> createEntityGraph(String graphName) {
        return getEntityManager().createEntityGraph(graphName);
    }

    @Advisable
    @Override
    public EntityGraph<?> getEntityGraph(String graphName) {
        return getEntityManager().getEntityGraph(graphName);
    }

    @Advisable
    @Override
    public <T> List<EntityGraph<? super T>> getEntityGraphs(Class<T> entityClass) {
        return getEntityManager().getEntityGraphs(entityClass);
    }

    @Advisable
    @Override
    public <C> void runWithConnection(ConnectionConsumer<C> action) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        advice.getEntityManager().runWithConnection(action);
    }

    @Advisable
    @Override
    public <C, T> T callWithConnection(ConnectionFunction<C, T> function) {
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        return advice.getEntityManager().callWithConnection(function);
    }

    /**
     * Returns the {@link EntityManagerAdvice} to use for transactional or write operations.
     * Subclasses such as routing agents override this to prefer the primary advice over an
     * already-open replica advice unless a read-only hint is active.
     * @return the EntityManagerAdvice for transactional operations
     */
    protected EntityManagerAdvice getTransactionalEntityManagerAdvice() {
        return getEntityManagerAdvice();
    }

    @Override
    public void setRollbackOnly() {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            scope.markRollbackOnly();
        } else {
            getTransactionalEntityManagerAdvice().setRollbackOnly();
        }
    }

    @Override
    public boolean isRollbackOnly() {
        TransactionScope scope = TransactionContext.currentScope();
        if (scope != null) {
            return scope.isRollbackOnly();
        }
        return getTransactionalEntityManagerAdvice().isRollbackOnly();
    }

    /**
     * Asserts that the current transactional context is not read-only.
     * <p>If a read-only transaction scope, a {@code @Hint(type = "transactional", value = "readOnly: true")}
     * in the current activity, or the resolved {@link EntityManagerAdvice} is configured
     * as read-only, throws an {@link IllegalStateException} to prevent data modification
     * operations from executing.</p>
     * @throws IllegalStateException if the context is read-only
     */
    protected void assertNotReadOnly() {
        if (TransactionContext.isCurrentReadOnly(hasCurrentActivity() ? getCurrentActivity() : null)) {
            throw new IllegalStateException("Data modification operations (persist, merge, remove, etc.) " +
                    "are not allowed within a read-only transactional hint.");
        }
        if (getTransactionalEntityManagerAdvice().isReadOnly()) {
            throw new IllegalStateException("Data modification operations (persist, merge, remove, etc.) " +
                    "are not allowed within a read-only transactional context.");
        }
    }

}
