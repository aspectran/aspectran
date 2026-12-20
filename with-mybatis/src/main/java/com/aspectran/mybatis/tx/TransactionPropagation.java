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
 * Enumeration of transaction propagation behaviors supported by
 * {@link SqlSessionTransactionTemplate}.
 */
public enum TransactionPropagation {

    /**
     * Support a current transaction; create a new transaction boundary if none exists.
     */
    REQUIRED,

    /**
     * Create a new, independent transaction boundary, suspending the current
     * transaction if one exists.
     */
    REQUIRES_NEW,

    /**
     * Support a current transaction; execute non-transactionally if none exists.
     */
    SUPPORTS,

    /**
     * Execute non-transactionally, suspending the current transaction if one exists.
     */
    NOT_SUPPORTED,

    /**
     * Support a current transaction; throw an exception if no current transaction exists.
     */
    MANDATORY,

    /**
     * Execute non-transactionally; throw an exception if a current transaction exists.
     */
    NEVER

}
