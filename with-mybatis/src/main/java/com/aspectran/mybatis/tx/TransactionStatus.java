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
package com.aspectran.mybatis.tx;

/**
 * Represents the status of a MyBatis transaction managed by
 * {@link SqlSessionTransactionTemplate}.
 */
public interface TransactionStatus {

    /**
     * Returns whether the current execution opened a new transaction boundary.
     * @return {@code true} if a new transaction was started, {@code false} if participating
     *         in an existing transaction or running non-transactionally
     */
    boolean isNewTransaction();

    /**
     * Returns whether the current execution context is read-only.
     * @return {@code true} if read-only, {@code false} otherwise
     */
    boolean isReadOnly();

    /**
     * Returns whether the transaction has been marked as rollback-only.
     * @return {@code true} if rollback-only, {@code false} otherwise
     */
    boolean isRollbackOnly();

    /**
     * Marks the transaction as rollback-only. When the transaction boundary completes,
     * it will be rolled back instead of committed.
     */
    void setRollbackOnly();

    /**
     * Flushes any pending statements on open {@link org.apache.ibatis.session.SqlSession}
     * instances associated with the current activity/transaction boundary.
     */
    void flush();

}
