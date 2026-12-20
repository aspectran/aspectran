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

import java.io.Serial;

/**
 * Exception thrown when an insert or update violates database integrity constraints
 * (e.g., unique key, foreign key, check constraint, NOT NULL, or data truncation).
 */
public class MyBatisDataIntegrityViolationException extends MyBatisDataAccessException {

    @Serial
    private static final long serialVersionUID = 1201486363371785274L;

    public MyBatisDataIntegrityViolationException(String msg, Throwable cause) {
        super(msg, cause);
    }

}
