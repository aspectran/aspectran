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

import java.io.Serial;

/**
 * Root of the hierarchy of provider-agnostic JPA data access runtime exceptions.
 */
public abstract class JpaDataAccessException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = -5983838190969571362L;

    /**
     * Constructs a new {@code JpaDataAccessException} with the specified detail message.
     * @param message the detail message
     */
    protected JpaDataAccessException(String message) {
        super(message);
    }

    /**
     * Constructs a new {@code JpaDataAccessException} with the specified detail message and cause.
     * @param message the detail message
     * @param cause the root cause
     */
    protected JpaDataAccessException(String message, Throwable cause) {
        super(message, cause);
    }

}
