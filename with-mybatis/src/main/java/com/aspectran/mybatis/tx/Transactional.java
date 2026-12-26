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

import com.aspectran.core.component.bean.annotation.Advisable;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.TransactionIsolationLevel;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares MyBatis transaction demarcation attributes on an individual method
 * or on a bean class (applying to all public/protected methods on the class).
 *
 * <p>Methods annotated with {@code @Transactional} execute inside a lightweight
 * {@link TransactionContext.TransactionScope} managed by
 * {@link SqlSessionTransactionTemplate}, isolating transaction boundaries from
 * outer controller {@code try/catch} blocks and view rendering.</p>
 */
@Advisable
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@Documented
public @interface Transactional {

    /**
     * Returns the transaction propagation behavior.
     * @return the propagation mode (defaults to {@link TransactionPropagation#REQUIRED})
     */
    TransactionPropagation propagation() default TransactionPropagation.REQUIRED;

    /**
     * Returns whether the transaction should be marked read-only.
     * @return {@code true} for read-only transactions
     */
    boolean readOnly() default false;

    /**
     * Returns the transaction timeout in seconds, or {@code -1} for no timeout.
     * @return the timeout in seconds
     */
    int timeoutSeconds() default -1;

    /**
     * Returns an optional MyBatis {@link ExecutorType} override for this transaction.
     * @return zero or one {@link ExecutorType} value
     */
    ExecutorType[] executorType() default {};

    /**
     * Returns an optional {@link TransactionIsolationLevel} override for this transaction.
     * @return zero or one {@link TransactionIsolationLevel} value
     */
    TransactionIsolationLevel[] isolationLevel() default {};

    /**
     * Returns exception classes that explicitly trigger rollback.
     * @return rollback exception classes
     */
    Class<? extends Throwable>[] rollbackFor() default {};

    /**
     * Returns exception classes that must not trigger rollback.
     * @return non-rollback exception classes
     */
    Class<? extends Throwable>[] noRollbackFor() default {};

}
