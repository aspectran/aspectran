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
package com.aspectran.mybatis.exception;

import com.aspectran.utils.Assert;
import org.apache.ibatis.binding.BindingException;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.exceptions.TooManyResultsException;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransactionRollbackException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Default {@link MyBatisExceptionTranslator} implementation that inspects
 * MyBatis exceptions and underlying JDBC {@link SQLException} causes (including
 * SQLState codes) to produce a consistent {@link MyBatisDataAccessException}.
 */
public class DefaultMyBatisExceptionTranslator implements MyBatisExceptionTranslator {

    /**
     * Shared default instance of {@code DefaultMyBatisExceptionTranslator}.
     */
    public static final DefaultMyBatisExceptionTranslator INSTANCE = new DefaultMyBatisExceptionTranslator();

    @Override
    @Nullable
    public MyBatisDataAccessException translateExceptionIfPossible(@NonNull RuntimeException ex) {
        Assert.notNull(ex, "ex must not be null");
        if (ex instanceof MyBatisDataAccessException mdae) {
            return mdae;
        }

        // 1. Inspect the cause chain from specific causes inward
        MyBatisDataAccessException translated = translateCauseChain(ex, ex);
        if (translated != null) {
            return translated;
        }

        // 2. Fallback for generic MyBatis PersistenceException or BindingException
        if (ex instanceof PersistenceException || ex instanceof BindingException ||
                hasCauseOfType(ex, PersistenceException.class)) {
            return new MyBatisSystemException(ex.getMessage(), ex);
        }

        return null;
    }

    /**
     * Executes the given supplier and translates any recognized MyBatis or JDBC
     * runtime exception into a {@link MyBatisDataAccessException}.
     * @param <T> the return type
     * @param action the data access operation to execute
     * @return the result returned by {@code action}
     */
    public <T> T execute(@NonNull Supplier<T> action) {
        Assert.notNull(action, "action must not be null");
        try {
            return action.get();
        } catch (RuntimeException ex) {
            MyBatisDataAccessException translated = translateExceptionIfPossible(ex);
            if (translated != null) {
                throw translated;
            }
            throw ex;
        }
    }

    @Nullable
    private MyBatisDataAccessException translateCauseChain(@NonNull Throwable root, @NonNull Throwable current) {
        Set<Throwable> visited = new HashSet<>();
        Throwable cursor = current;
        while (cursor != null && visited.add(cursor)) {
            MyBatisDataAccessException match = translateSingle(root, cursor);
            if (match != null) {
                return match;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    @Nullable
    private MyBatisDataAccessException translateSingle(@NonNull Throwable root, @NonNull Throwable candidate) {
        if (candidate instanceof TooManyResultsException) {
            return new MyBatisTooManyResultsException(root.getMessage(), root);
        }
        if (candidate instanceof SQLIntegrityConstraintViolationException) {
            return new MyBatisDataIntegrityViolationException(root.getMessage(), root);
        }
        if (candidate instanceof SQLTimeoutException) {
            return new MyBatisQueryTimeoutException(root.getMessage(), root);
        }
        if (candidate instanceof SQLTransactionRollbackException) {
            return new MyBatisPessimisticLockingException(root.getMessage(), root);
        }
        if (candidate instanceof SQLException sqlEx) {
            return translateSqlException(root, sqlEx);
        }
        return null;
    }

    @Nullable
    private MyBatisDataAccessException translateSqlException(@NonNull Throwable root, @NonNull SQLException sqlEx) {
        String sqlState = sqlEx.getSQLState();
        if (sqlState == null && sqlEx.getNextException() != null) {
            sqlState = sqlEx.getNextException().getSQLState();
        }
        if (sqlState != null) {
            if (sqlState.startsWith("23") || sqlState.startsWith("22")) {
                return new MyBatisDataIntegrityViolationException(root.getMessage(), root);
            }
            if ("40001".equals(sqlState) || "40P01".equals(sqlState)) {
                return new MyBatisPessimisticLockingException(root.getMessage(), root);
            }
            if ("HYT00".equals(sqlState) || "57014".equals(sqlState)) {
                return new MyBatisQueryTimeoutException(root.getMessage(), root);
            }
        }
        return null;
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
