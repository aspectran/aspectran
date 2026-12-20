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
package com.aspectran.jpa.exception;

import com.aspectran.utils.Assert;
import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.NoResultException;
import jakarta.persistence.NonUniqueResultException;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockException;
import jakarta.persistence.QueryTimeoutException;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Default {@link PersistenceExceptionTranslator} implementation that inspects
 * Jakarta Persistence, Hibernate, EclipseLink, and underlying JDBC {@link SQLException}
 * causes to produce a consistent {@link JpaDataAccessException}.
 *
 * <p>Provider-specific exception classes (such as Hibernate's
 * {@code ConstraintViolationException} or EclipseLink's {@code DatabaseException})
 * are matched safely by class hierarchy names so no hard compile-time dependency on
 * a specific JPA provider is required.</p>
 */
public class DefaultPersistenceExceptionTranslator implements PersistenceExceptionTranslator {

    /**
     * Shared default instance of {@code DefaultPersistenceExceptionTranslator}.
     */
    public static final DefaultPersistenceExceptionTranslator INSTANCE = new DefaultPersistenceExceptionTranslator();

    @Override
    @Nullable
    public JpaDataAccessException translateExceptionIfPossible(@NonNull RuntimeException ex) {
        Assert.notNull(ex, "ex must not be null");
        if (ex instanceof JpaDataAccessException jdae) {
            return jdae;
        }

        // 1. Inspect the cause chain from specific provider/SQL causes inward or outward
        JpaDataAccessException translated = translateCauseChain(ex, ex);
        if (translated != null) {
            return translated;
        }

        // 2. Fallback for generic Jakarta PersistenceException
        if (ex instanceof PersistenceException || hasCauseOfType(ex, PersistenceException.class)) {
            return new JpaSystemException(ex.getMessage(), ex);
        }

        return null;
    }

    /**
     * Executes the given supplier and translates any recognized persistence runtime
     * exception into a {@link JpaDataAccessException}.
     * @param <T> the return type
     * @param action the data access operation to execute
     * @return the result returned by {@code action}
     */
    public <T> T execute(@NonNull Supplier<T> action) {
        Assert.notNull(action, "action must not be null");
        try {
            return action.get();
        } catch (RuntimeException ex) {
            JpaDataAccessException translated = translateExceptionIfPossible(ex);
            if (translated != null) {
                throw translated;
            }
            throw ex;
        }
    }

    @Nullable
    private JpaDataAccessException translateCauseChain(@NonNull Throwable root, @NonNull Throwable current) {
        Set<Throwable> visited = new HashSet<>();
        Throwable cursor = current;
        while (cursor != null && visited.add(cursor)) {
            JpaDataAccessException match = translateSingle(root, cursor);
            if (match != null) {
                return match;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    @Nullable
    private JpaDataAccessException translateSingle(@NonNull Throwable root, @NonNull Throwable candidate) {
        // Standard Jakarta Persistence exceptions
        if (candidate instanceof OptimisticLockException) {
            return new JpaOptimisticLockingException(root.getMessage(), root);
        }
        if (candidate instanceof LockTimeoutException || candidate instanceof PessimisticLockException) {
            return new JpaPessimisticLockingException(root.getMessage(), root);
        }
        if (candidate instanceof EntityExistsException) {
            return new JpaDataIntegrityViolationException(root.getMessage(), root);
        }
        if (candidate instanceof EntityNotFoundException || candidate instanceof NoResultException) {
            return new JpaEntityNotFoundException(root.getMessage(), root);
        }
        if (candidate instanceof NonUniqueResultException) {
            return new JpaNonUniqueResultException(root.getMessage(), root);
        }
        if (candidate instanceof QueryTimeoutException) {
            return new JpaQueryTimeoutException(root.getMessage(), root);
        }

        // Hibernate & EclipseLink provider exceptions (matched by class hierarchy)
        if (isInstanceOfAny(candidate,
                "org.hibernate.StaleStateException",
                "org.hibernate.dialect.lock.OptimisticEntityLockException",
                "org.eclipse.persistence.exceptions.OptimisticLockException")) {
            return new JpaOptimisticLockingException(root.getMessage(), root);
        }
        if (isInstanceOfAny(candidate,
                "org.hibernate.PessimisticLockException",
                "org.hibernate.exception.LockAcquisitionException",
                "org.hibernate.exception.LockTimeoutException",
                "org.hibernate.dialect.lock.PessimisticEntityLockException",
                "org.eclipse.persistence.exceptions.ConcurrencyException")) {
            return new JpaPessimisticLockingException(root.getMessage(), root);
        }
        if (isInstanceOfAny(candidate,
                "org.hibernate.exception.ConstraintViolationException",
                "org.hibernate.exception.DataException",
                "org.eclipse.persistence.exceptions.IntegrityException",
                "jakarta.validation.ConstraintViolationException")) {
            return new JpaDataIntegrityViolationException(root.getMessage(), root);
        }
        if (isInstanceOfAny(candidate,
                "org.hibernate.QueryTimeoutException")) {
            return new JpaQueryTimeoutException(root.getMessage(), root);
        }

        // Underlying JDBC SQLException SQLState inspection
        if (candidate instanceof SQLException sqlEx) {
            return translateSqlException(root, sqlEx);
        }

        return null;
    }

    @Nullable
    private JpaDataAccessException translateSqlException(@NonNull Throwable root, @NonNull SQLException sqlEx) {
        String sqlState = sqlEx.getSQLState();
        if (sqlState == null && sqlEx.getNextException() != null) {
            sqlState = sqlEx.getNextException().getSQLState();
        }
        if (sqlState != null) {
            if (sqlState.startsWith("23") || sqlState.startsWith("22")) {
                return new JpaDataIntegrityViolationException(root.getMessage(), root);
            }
            if ("40001".equals(sqlState) || "40P01".equals(sqlState)) {
                return new JpaPessimisticLockingException(root.getMessage(), root);
            }
            if ("HYT00".equals(sqlState) || "57014".equals(sqlState)) {
                return new JpaQueryTimeoutException(root.getMessage(), root);
            }
        }
        return null;
    }

    private static boolean isInstanceOfAny(@NonNull Throwable candidate, String @NonNull ... classNames) {
        Class<?> type = candidate.getClass();
        while (type != null && type != Object.class) {
            String name = type.getName();
            for (String target : classNames) {
                if (target.equals(name)) {
                    return true;
                }
            }
            type = type.getSuperclass();
        }
        return false;
    }

    private static boolean hasCauseOfType(@NonNull Throwable ex, @NonNull Class<? extends Throwable> type) {
        Set<Throwable> visited = new HashSet<>();
        Throwable cursor = ex.getCause();
        while (cursor != null && visited.add(cursor)) {
            if (type.isInstance(cursor)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

}
