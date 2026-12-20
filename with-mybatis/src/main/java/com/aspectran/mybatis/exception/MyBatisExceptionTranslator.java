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

import org.jspecify.annotations.Nullable;

/**
 * Strategy interface for translating MyBatis and JDBC exceptions into
 * Aspectran's {@link MyBatisDataAccessException} hierarchy.
 */
@FunctionalInterface
public interface MyBatisExceptionTranslator {

    /**
     * Translate the given runtime exception thrown by a MyBatis operation or commit
     * into a corresponding {@link MyBatisDataAccessException}, if possible.
     * @param ex the runtime exception to translate
     * @return the corresponding {@link MyBatisDataAccessException}, or {@code null}
     *         if the exception is not recognized by this translator
     */
    @Nullable
    MyBatisDataAccessException translateExceptionIfPossible(RuntimeException ex);

}
