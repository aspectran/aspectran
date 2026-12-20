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
package com.aspectran.mybatis;

import com.aspectran.utils.Assert;
import com.aspectran.utils.ObjectUtils;
import com.aspectran.utils.ToStringBuilder;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Advice bean that manages the lifecycle of a MyBatis {@link SqlSession}.
 *
 * <p>This advice handles the lazy creation, commitment, rollback, and closing
 * of a {@code SqlSession}, typically within the context of an Aspectran AOP
 * aspect. It provides declarative transaction management for MyBatis operations.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Lazy session initialization via {@link #getSqlSession()}</li>
 *   <li>Support for read-only mode and associated connection settings</li>
 *   <li>Configurable executor type, isolation level, and transaction timeout</li>
 *   <li>Automatic commit and rollback (including rollback-only) based on execution outcomes</li>
 * </ul>
 *
 * @author Juho Jeong
 * @since 2015. 04. 03.
 */
public class SqlSessionAdvice {

    private static final Logger logger = LoggerFactory.getLogger(SqlSessionAdvice.class);

    private final Supplier<SqlSessionFactory> sqlSessionFactorySupplier;

    private SqlSessionFactory sqlSessionFactory;

    private ExecutorType executorType;

    private TransactionIsolationLevel isolationLevel;

    private boolean autoCommit;

    private boolean readOnly;

    private boolean readOnlyRollbackOnClose;

    private boolean rollbackOnly;

    private int timeoutSeconds = -1;

    private long deadlineNanos;

    private SqlSession sqlSession;

    private boolean arbitrarilyClosed;

    /**
     * Instantiates a new SqlSessionAdvice.
     * @param sqlSessionFactory the SqlSessionFactory to create sessions from
     */
    public SqlSessionAdvice(SqlSessionFactory sqlSessionFactory) {
        Assert.notNull(sqlSessionFactory, "sqlSessionFactory must not be null");
        this.sqlSessionFactory = sqlSessionFactory;
        this.sqlSessionFactorySupplier = null;
    }

    /**
     * Instantiates a new SqlSessionAdvice with a lazy {@link SqlSessionFactory} supplier.
     * The supplier is invoked only when a {@link SqlSession} or factory is first needed.
     * @param sqlSessionFactorySupplier the supplier resolving the target {@link SqlSessionFactory}
     */
    public SqlSessionAdvice(Supplier<SqlSessionFactory> sqlSessionFactorySupplier) {
        Assert.notNull(sqlSessionFactorySupplier, "sqlSessionFactorySupplier must not be null");
        this.sqlSessionFactorySupplier = sqlSessionFactorySupplier;
    }

    /**
     * Returns whether auto-commit is enabled for the session.
     * @return true if auto-commit is enabled, false otherwise
     */
    public boolean isAutoCommit() {
        return autoCommit;
    }

    /**
     * Specifies whether to auto-commit.
     * @param autoCommit true to automatically commit each time updates/deletes/inserts
     *                   is called, false to commit manually
     */
    public void setAutoCommit(boolean autoCommit) {
        ensureNotOpen();
        this.autoCommit = autoCommit;
    }

    /**
     * Returns the executor type for the session.
     * @return the executor type
     */
    public ExecutorType getExecutorType() {
        return executorType;
    }

    /**
     * Sets the mode for using PreparedStatements effectively.
     * @param executorType executor types include SIMPLE, REUSE, and BATCH
     */
    public void setExecutorType(ExecutorType executorType) {
        ensureNotOpen();
        this.executorType = executorType;
    }

    /**
     * Sets the mode for using PreparedStatements effectively.
     * @param executorType executor types include SIMPLE, REUSE, and BATCH, and can be
     *                     specified as a string value
     */
    public void setExecutorType(String executorType) {
        setExecutorType(ExecutorType.valueOf(executorType));
    }

    /**
     * Returns the transaction isolation level for the session.
     * @return the transaction isolation level
     */
    public TransactionIsolationLevel getIsolationLevel() {
        return isolationLevel;
    }

    /**
     * Sets the transaction isolation level for the session.
     * @param isolationLevel the transaction isolation level
     */
    public void setIsolationLevel(TransactionIsolationLevel isolationLevel) {
        ensureNotOpen();
        this.isolationLevel = isolationLevel;
    }

    /**
     * Sets the transaction isolation level for the session.
     * @param isolationLevel the transaction isolation level name (e.g., "READ_COMMITTED")
     */
    public void setIsolationLevel(String isolationLevel) {
        setIsolationLevel(TransactionIsolationLevel.valueOf(isolationLevel));
    }

    /**
     * Returns whether the session is in read-only mode.
     * @return true if read-only mode is enabled, false otherwise
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Sets whether the session is in read-only mode.
     * @param readOnly true to enable read-only mode, false otherwise
     */
    public void setReadOnly(boolean readOnly) {
        ensureNotOpen();
        this.readOnly = readOnly;
    }

    /**
     * Sets whether to force a rollback when closing a read-only session.
     * @param readOnlyRollbackOnClose true to force rollback on close, false otherwise
     */
    public void setReadOnlyRollbackOnClose(boolean readOnlyRollbackOnClose) {
        ensureNotOpen();
        this.readOnlyRollbackOnClose = readOnlyRollbackOnClose;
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
     * Returns the {@link SqlSessionFactory} used by this advice, resolving it
     * lazily if a supplier was provided.
     * @return the SqlSessionFactory
     */
    public SqlSessionFactory getSqlSessionFactory() {
        if (sqlSessionFactory == null && sqlSessionFactorySupplier != null) {
            sqlSessionFactory = sqlSessionFactorySupplier.get();
            Assert.state(sqlSessionFactory != null, "SqlSessionFactory supplier returned null");
        }
        return sqlSessionFactory;
    }

    /**
     * Returns the managed {@link SqlSession} instance.
     * This session is created by the {@code open()} method and its lifecycle
     * (commit, rollback, close) is controlled by this advice.
     * @return the active SqlSession
     */
    public SqlSession getSqlSession() {
        if (sqlSession == null) {
            if (arbitrarilyClosed) {
                throw new IllegalStateException("SqlSession has been arbitrarily closed and cannot be reopened lazily");
            }
            doOpen();
        }
        return sqlSession;
    }

    /**
     * Returns whether the managed {@link SqlSession} is currently open.
     * @return true if the session is open, false otherwise
     */
    public boolean isOpen() {
        return (sqlSession != null);
    }

    /**
     * Opens a new SqlSession and store its instance inside. Therefore, whenever
     * there is a request for a SqlSessionAdvice bean, a new bean instance of
     * the object must be created.
     */
    public void open() {
        doOpen();
    }

    /**
     * Internal method to open a new SqlSession if not already open.
     */
    private void doOpen() {
        if (sqlSession == null) {
            SqlSessionFactory factory = getSqlSessionFactory();
            boolean autoCommitToUse = (!readOnly && autoCommit);
            if (isolationLevel != null) {
                sqlSession = factory.openSession(executorType, isolationLevel);
            } else {
                sqlSession = factory.openSession(executorType, autoCommitToUse);
            }

            if (readOnly) {
                try {
                    sqlSession.getConnection().setAutoCommit(false);
                    sqlSession.getConnection().setReadOnly(true);
                } catch (SQLException e) {
                    logger.warn("Failed to set database connection to read-only", e);
                }
            }

            if (timeoutSeconds > 0 && deadlineNanos == 0L) {
                deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            }

            if (logger.isTraceEnabled()) {
                ToStringBuilder tsb = new ToStringBuilder((arbitrarilyClosed ? "Reopen " : "Open ") +
                        ObjectUtils.simpleIdentityToString(sqlSession));
                tsb.append("executorType",
                        (executorType != null ? executorType : sqlSession.getConfiguration().getDefaultExecutorType()));
                if (isolationLevel != null) {
                    tsb.append("isolationLevel", isolationLevel);
                } else {
                    tsb.appendForce("autoCommit", autoCommitToUse);
                }
                tsb.appendForce("readOnly", readOnly);
                if (readOnly) {
                    tsb.appendForce("rollbackOnClose", readOnlyRollbackOnClose);
                }
                logger.trace(tsb.toString());
            }

            arbitrarilyClosed = false;
        }
    }

    /**
     * Flushes batch statements and commits database connection, or rolls back if marked
     * as rollback-only.
     * Note that database connection will not be committed if no updates/deletes/inserts were called.
     * To force the commit, call {@link #commit(boolean)}.
     */
    public void commit() {
        if (readOnly || isSessionUnavailable()) {
            return;
        }
        if (rollbackOnly) {
            rollback();
            return;
        }
        try {
            checkTimeoutBeforeCommit(false);
            if (logger.isTraceEnabled()) {
                logger.trace("Commit transaction for {}", ObjectUtils.simpleIdentityToString(sqlSession));
            }
            sqlSession.commit();
        } finally {
            rollbackOnly = false;
            deadlineNanos = 0L;
        }
    }

    /**
     * Flushes batch statements and commits database connection, or rolls back if marked
     * as rollback-only.
     * @param force forces connection commit
     */
    public void commit(boolean force) {
        if (readOnly || isSessionUnavailable()) {
            return;
        }
        if (rollbackOnly) {
            rollback(force);
            return;
        }
        try {
            checkTimeoutBeforeCommit(force);
            if (logger.isTraceEnabled()) {
                ToStringBuilder tsb = new ToStringBuilder("Commit transaction for " +
                        ObjectUtils.simpleIdentityToString(sqlSession));
                tsb.append("force", force);
                logger.trace(tsb.toString());
            }
            sqlSession.commit(force);
        } finally {
            rollbackOnly = false;
            deadlineNanos = 0L;
        }
    }

    private void checkTimeoutBeforeCommit(boolean force) {
        if (deadlineNanos > 0L && System.nanoTime() > deadlineNanos) {
            if (logger.isTraceEnabled()) {
                logger.trace("Transaction timed out for {}", ObjectUtils.simpleIdentityToString(sqlSession));
            }
            if (force) {
                sqlSession.rollback(true);
            } else {
                sqlSession.rollback();
            }
            throw new IllegalStateException("Transaction timed out after " + timeoutSeconds + " seconds");
        }
    }

    /**
     * Discards pending batch statements and rolls database connection back.
     * Note that database connection will not be rolled back if no updates/deletes/inserts were called.
     * To force the rollback, call {@link #rollback(boolean)}.
     */
    public void rollback() {
        if (isSessionUnavailable()) {
            return;
        }
        try {
            if (logger.isTraceEnabled()) {
                logger.trace("Rollback transaction for {}", ObjectUtils.simpleIdentityToString(sqlSession));
            }
            sqlSession.rollback();
        } finally {
            rollbackOnly = false;
            deadlineNanos = 0L;
        }
    }

    /**
     * Discards pending batch statements and rolls database connection back.
     * Note that database connection will not be rolled back if no updates/deletes/inserts were called.
     * @param force forces connection rollback
     */
    public void rollback(boolean force) {
        if (isSessionUnavailable()) {
            return;
        }
        try {
            if (logger.isTraceEnabled()) {
                ToStringBuilder tsb = new ToStringBuilder("Rollback transaction for " +
                        ObjectUtils.simpleIdentityToString(sqlSession));
                tsb.append("force", force);
                logger.trace(tsb.toString());
            }
            sqlSession.rollback(force);
        } finally {
            rollbackOnly = false;
            deadlineNanos = 0L;
        }
    }

    /**
     * Closes the session.
     */
    public void close() {
        close(false);
    }

    /**
     * Closes the session.
     * @param arbitrarily true if user code arbitrarily closes the session, false otherwise
     */
    public void close(boolean arbitrarily) {
        if (isSessionUnavailable()) {
            return;
        }

        SqlSession session = sqlSession;
        try {
            if (readOnly) {
                if (readOnlyRollbackOnClose) {
                    rollback(true);
                }
                try {
                    // Reset read-only state before returning connection to the pool
                    session.getConnection().setReadOnly(false);
                } catch (SQLException e) {
                    // Ignore
                }
            }
        } finally {
            arbitrarilyClosed = arbitrarily;
            sqlSession = null;
            rollbackOnly = false;
            deadlineNanos = 0L;
            session.close();
            if (logger.isTraceEnabled()) {
                logger.trace("Close {}", ObjectUtils.simpleIdentityToString(session));
            }
        }
    }

    /**
     * Returns whether the session was logically closed in user code, not by the framework.
     * @return true if user code closed the session, false otherwise
     */
    public boolean isArbitrarilyClosed() {
        return arbitrarilyClosed;
    }

    /**
     * Checks if the SqlSession is unavailable for operations.
     * @return true if the session is not open or has been arbitrarily closed, false otherwise
     */
    private boolean isSessionUnavailable() {
        return (sqlSession == null || arbitrarilyClosed);
    }

    /**
     * Ensures that the SqlSession is not already open.
     * @throws IllegalStateException if the session is already open
     */
    private void ensureNotOpen() {
        Assert.state(sqlSession == null, "Sql Session is already open");
    }

}
