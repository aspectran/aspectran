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

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Strategy interface for translating provider-specific JPA and JDBC runtime exceptions
 * into Aspectran's provider-agnostic {@link JpaDataAccessException} hierarchy.
 */
@FunctionalInterface
public interface PersistenceExceptionTranslator {

    /**
     * Translates the given runtime exception into a corresponding {@link JpaDataAccessException}
     * if possible, or returns {@code null} if the exception is not recognized as a persistence error.
     * @param ex the runtime exception to translate
     * @return the translated {@link JpaDataAccessException}, or {@code null}
     */
    @Nullable
    JpaDataAccessException translateExceptionIfPossible(@NonNull RuntimeException ex);

}
