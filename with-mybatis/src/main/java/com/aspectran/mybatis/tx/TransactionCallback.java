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
 * Callback interface for transactional code executed via
 * {@link SqlSessionTransactionTemplate#execute(TransactionCallback)}.
 *
 * @param <T> the result type
 */
@FunctionalInterface
public interface TransactionCallback<T> {

    /**
     * Gets called by {@link SqlSessionTransactionTemplate#execute} within a
     * transactional context.
     * @param status associated transaction status
     * @return a result object, or {@code null}
     * @throws Exception in case of errors
     */
    T doInTransaction(TransactionStatus status) throws Exception;

}
