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
 * Exception thrown when a single-result MyBatis query ({@code selectOne})
 * returns more than one row.
 */
public class MyBatisTooManyResultsException extends MyBatisDataAccessException {

    @Serial
    private static final long serialVersionUID = -6976570682845547201L;

    public MyBatisTooManyResultsException(String msg, Throwable cause) {
        super(msg, cause);
    }

}
