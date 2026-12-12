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
package com.aspectran.core.activity;

import java.io.Serial;

/**
 * Exception thrown when an activity exceeds its configured execution timeout.
 * <p>As a specialization of {@link ActivityTerminatedException}, this exception indicates
 * that the activity was forcefully terminated due to a request execution timeout,
 * allowing {@code thrown} and {@code finally} advice (such as transaction rollback and
 * resource cleanup) to run consistently while preventing {@code after} advice execution
 * and redundant response committing.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public class ActivityTimeoutException extends ActivityTerminatedException {

    @Serial
    private static final long serialVersionUID = 5841920471639284102L;

    /**
     * Constructs a new {@code ActivityTimeoutException} with no detail message.
     */
    public ActivityTimeoutException() {
        super();
    }

    /**
     * Constructs a new {@code ActivityTimeoutException} with the specified detail message.
     * @param msg the detail message
     */
    public ActivityTimeoutException(String msg) {
        super(msg);
    }

    /**
     * Constructs a new {@code ActivityTimeoutException} with the specified cause.
     * @param cause the root cause
     */
    public ActivityTimeoutException(Throwable cause) {
        super(cause);
    }

    /**
     * Constructs a new {@code ActivityTimeoutException} with the specified detail message and cause.
     * @param msg the detail message
     * @param cause the root cause
     */
    public ActivityTimeoutException(String msg, Throwable cause) {
        super(msg, cause);
    }

}
