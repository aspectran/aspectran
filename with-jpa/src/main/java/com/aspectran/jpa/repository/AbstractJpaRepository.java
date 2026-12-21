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
package com.aspectran.jpa.repository;

import com.aspectran.utils.Assert;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Generic base repository providing standard JPA CRUD, sorting, and pagination
 * operations for an entity type {@code T}.
 *
 * @param <T> the entity type
 * @param <ID> the entity identifier type
 */
public abstract class AbstractJpaRepository<T, ID> {

    private final EntityManager entityManager;

    private final Class<T> entityClass;

    @Nullable
    private final Field idField;

    @Nullable
    private final Method idGetter;

    /**
     * Constructs a repository inferring the entity class from the generic superclass.
     * @param entityManager the {@link EntityManager} (typically an Aspectran agent)
     */
    protected AbstractJpaRepository(@NonNull EntityManager entityManager) {
        Assert.notNull(entityManager, "entityManager must not be null");
        this.entityManager = entityManager;
        this.entityClass = resolveEntityClass(getClass());
        this.idField = findIdField(this.entityClass);
        this.idGetter = (this.idField == null ? findIdGetter(this.entityClass) : null);
    }

    /**
     * Constructs a repository for the specified entity class.
     * @param entityManager the {@link EntityManager} (typically an Aspectran agent)
     * @param entityClass the entity class
     */
    protected AbstractJpaRepository(@NonNull EntityManager entityManager, @NonNull Class<T> entityClass) {
        Assert.notNull(entityManager, "entityManager must not be null");
        Assert.notNull(entityClass, "entityClass must not be null");
        this.entityManager = entityManager;
        this.entityClass = entityClass;
        this.idField = findIdField(entityClass);
        this.idGetter = (this.idField == null ? findIdGetter(entityClass) : null);
    }

    /**
     * Returns the {@link EntityManager} used by this repository.
     * @return the entity manager
     */
    protected EntityManager getEntityManager() {
        return entityManager;
    }

    /**
     * Returns the managed entity class.
     * @return the entity class
     */
    public Class<T> getEntityClass() {
        return entityClass;
    }

    /**
     * Saves a given entity. Uses {@link EntityManager#persist(Object)} when the entity
     * is considered new (null identifier) and {@link EntityManager#merge(Object)} otherwise.
     * @param entity the entity to save
     * @return the persisted or merged entity instance
     */
    public T save(@NonNull T entity) {
        Assert.notNull(entity, "entity must not be null");
        if (isNew(entity)) {
            entityManager.persist(entity);
            return entity;
        } else {
            return entityManager.merge(entity);
        }
    }

    /**
     * Saves all given entities and returns the resulting managed instances.
     * @param entities the entities to save
     * @return the saved entities
     */
    public List<T> saveAll(@NonNull Iterable<T> entities) {
        Assert.notNull(entities, "entities must not be null");
        List<T> result = new ArrayList<>();
        for (T entity : entities) {
            result.add(save(entity));
        }
        return result;
    }

    /**
     * Explicitly persists a new entity via {@link EntityManager#persist(Object)}.
     * @param entity the entity to persist
     */
    public void persist(@NonNull T entity) {
        Assert.notNull(entity, "entity must not be null");
        entityManager.persist(entity);
    }

    /**
     * Explicitly merges the state of the given entity via {@link EntityManager#merge(Object)}.
     * @param entity the entity to merge
     * @return the managed merged instance
     */
    public T merge(@NonNull T entity) {
        Assert.notNull(entity, "entity must not be null");
        return entityManager.merge(entity);
    }

    /**
     * Retrieves an entity by its primary key.
     * @param id the primary key
     * @return an {@link Optional} containing the entity, or empty if not found
     */
    public Optional<T> findById(@NonNull ID id) {
        Assert.notNull(id, "id must not be null");
        return Optional.ofNullable(entityManager.find(entityClass, id));
    }

    /**
     * Returns a lazily initialized reference to the entity with the given identifier.
     * @param id the primary key
     * @return a proxy/reference to the entity
     */
    public T getReferenceById(@NonNull ID id) {
        Assert.notNull(id, "id must not be null");
        return entityManager.getReference(entityClass, id);
    }

    /**
     * Returns whether an entity with the given identifier exists.
     * @param id the primary key
     * @return {@code true} if an entity exists, {@code false} otherwise
     */
    public boolean existsById(@NonNull ID id) {
        return findById(id).isPresent();
    }

    /**
     * Returns all instances of the entity type.
     * @return all entities
     */
    public List<T> findAll() {
        return findAll(Sort.unsorted());
    }

    /**
     * Returns all entities sorted according to the given {@link Sort}.
     * @param sort the sort specification
     * @return the sorted entities
     */
    public List<T> findAll(@NonNull Sort sort) {
        Assert.notNull(sort, "sort must not be null");
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<T> cq = cb.createQuery(entityClass);
        Root<T> root = cq.from(entityClass);
        cq.select(root);
        if (sort.isSorted()) {
            cq.orderBy(toCriteriaOrders(cb, root, sort));
        }
        return entityManager.createQuery(cq).getResultList();
    }

    /**
     * Returns a {@link Page} of entities meeting the paging restriction provided in {@link Pageable}.
     * @param pageable the pagination and sorting parameters
     * @return a page of entities
     */
    public Page<T> findAll(@NonNull Pageable pageable) {
        Assert.notNull(pageable, "pageable must not be null");
        if (pageable.isUnpaged()) {
            return new Page<>(findAll(pageable.getSort()), pageable, count());
        }

        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<T> cq = cb.createQuery(entityClass);
        Root<T> root = cq.from(entityClass);
        cq.select(root);
        if (pageable.getSort().isSorted()) {
            cq.orderBy(toCriteriaOrders(cb, root, pageable.getSort()));
        }

        TypedQuery<T> query = entityManager.createQuery(cq);
        query.setFirstResult((int) pageable.getOffset());
        query.setMaxResults(pageable.getPageSize());
        List<T> content = query.getResultList();

        return Page.of(content, pageable, this::count);
    }

    /**
     * Returns a list of entities meeting the paging restriction provided in {@link PageQuery},
     * updating {@link PageQuery#getTotalElements()} and {@link PageQuery#getTotalPages()}.
     * @param pageQuery the one-based pagination query context
     * @return the fetched list of entities for the requested page
     */
    public List<T> findAll(@NonNull PageQuery pageQuery) {
        Assert.notNull(pageQuery, "pageQuery must not be null");
        Page<T> page = findAll(pageQuery.toPageable());
        pageQuery.setTotalElements(page.getTotalElements());
        return page.getContent();
    }

    /**
     * Returns the total number of entities.
     * @return the entity count
     */
    public long count() {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> cq = cb.createQuery(Long.class);
        Root<T> root = cq.from(entityClass);
        cq.select(cb.count(root));
        return entityManager.createQuery(cq).getSingleResult();
    }

    /**
     * Deletes a given entity.
     * @param entity the entity to delete
     */
    public void delete(@NonNull T entity) {
        Assert.notNull(entity, "entity must not be null");
        entityManager.remove(entityManager.contains(entity) ? entity : entityManager.merge(entity));
    }

    /**
     * Deletes the entity with the given identifier if it exists.
     * @param id the primary key
     */
    public void deleteById(@NonNull ID id) {
        findById(id).ifPresent(this::delete);
    }

    /**
     * Deletes all given entities.
     * @param entities the entities to delete
     */
    public void deleteAll(@NonNull Iterable<? extends T> entities) {
        Assert.notNull(entities, "entities must not be null");
        for (T entity : entities) {
            if (entity != null) {
                delete(entity);
            }
        }
    }

    /**
     * Synchronizes the persistence context to the underlying database.
     */
    public void flush() {
        entityManager.flush();
    }

    /**
     * Clears the persistence context, causing all managed entities to become detached.
     */
    public void clear() {
        entityManager.clear();
    }

    /**
     * Determines whether the given entity should be treated as new (unsaved).
     * @param entity the entity to inspect
     * @return {@code true} if the entity has a null identifier
     */
    protected boolean isNew(@NonNull T entity) {
        if (idField != null) {
            try {
                return (idField.get(entity) == null);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Failed to read @Id field '" + idField.getName() + "'", e);
            }
        }
        if (idGetter != null) {
            try {
                return (idGetter.invoke(entity) == null);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to invoke @Id getter '" + idGetter.getName() + "'", e);
            }
        }
        return (entityManager.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(entity) == null);
    }

    @Nullable
    private static Field findIdField(@NonNull Class<?> entityClass) {
        Class<?> current = entityClass;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                if (field.isAnnotationPresent(Id.class) || field.isAnnotationPresent(EmbeddedId.class)) {
                    field.setAccessible(true);
                    return field;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    @Nullable
    private static Method findIdGetter(@NonNull Class<?> entityClass) {
        Class<?> current = entityClass;
        while (current != null && current != Object.class) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getParameterCount() == 0 &&
                        (method.isAnnotationPresent(Id.class) || method.isAnnotationPresent(EmbeddedId.class))) {
                    method.setAccessible(true);
                    return method;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    /**
     * Converts a {@link Sort} specification into Jakarta Persistence Criteria {@link Order} items.
     * @param cb the criteria builder
     * @param root the query root
     * @param sort the sort specification
     * @return the list of criteria orders
     */
    protected List<Order> toCriteriaOrders(@NonNull CriteriaBuilder cb,
                                           @NonNull Root<T> root,
                                           @NonNull Sort sort) {
        List<Order> orders = new ArrayList<>();
        for (Sort.Order sortOrder : sort) {
            Path<?> path = resolvePath(root, sortOrder.getProperty());
            Expression<?> expr = (sortOrder.isIgnoreCase() && path.getJavaType() == String.class ?
                    cb.lower(path.as(String.class)) : path);
            orders.add(sortOrder.isAscending() ? cb.asc(expr) : cb.desc(expr));
        }
        return orders;
    }

    private static Path<?> resolvePath(@NonNull Root<?> root, @NonNull String property) {
        String[] segments = property.split("\\.");
        Path<?> path = root;
        for (String segment : segments) {
            Assert.hasText(segment, "Invalid sort property: " + property);
            path = path.get(segment);
        }
        return path;
    }

    @SuppressWarnings("unchecked")
    private static <T> Class<T> resolveEntityClass(@NonNull Class<?> repositoryClass) {
        Class<?> current = repositoryClass;
        while (current != null && current != Object.class) {
            Type superType = current.getGenericSuperclass();
            if (superType instanceof ParameterizedType pt) {
                Type[] args = pt.getActualTypeArguments();
                if (args.length > 0 && args[0] instanceof Class<?> clazz) {
                    return (Class<T>) clazz;
                }
            }
            current = current.getSuperclass();
        }
        throw new IllegalStateException("Cannot resolve entity class from generic superclass of " +
                repositoryClass.getName() + "; pass entityClass explicitly to constructor");
    }

}
