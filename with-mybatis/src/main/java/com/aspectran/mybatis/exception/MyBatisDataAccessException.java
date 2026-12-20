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
 * Root runtime exception in the Aspectran MyBatis exception hierarchy,
 * abstracting MyBatis and underlying JDBC exceptions into a consistent API.
 */
public abstract class MyBatisDataAccessException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 5576030134969311282L;

    protected MyBatisDataAccessException(String msg) {
        super(msg);
    }

    protected MyBatisDataAccessException(String msg, Throwable cause) {
        super(msg, cause);
    }

}
