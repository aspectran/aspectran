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
 * Generic fallback exception for JPA persistence errors that do not map to
 * a more specific {@link JpaDataAccessException} subclass.
 */
public class JpaSystemException extends JpaDataAccessException {

    @Serial
    private static final long serialVersionUID = -3313908064716622997L;

    public JpaSystemException(String message) {
        super(message);
    }

    public JpaSystemException(String message, Throwable cause) {
        super(message, cause);
    }

}
