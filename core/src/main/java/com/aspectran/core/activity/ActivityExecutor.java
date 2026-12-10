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

/**
 * Functional interface for executing an {@link InstantAction} within an
 * Aspectran activity boundary.
 *
 * <p>This allows helper components or asynchronous dispatchers to run work
 * inside an activity/transactional context (for example, by passing
 * {@link InstantActivitySupport#executeInActivity(InstantAction) this::executeInActivity})
 * without directly extending {@link InstantActivitySupport}.</p>
 *
 * <p>Created: 2026-12-10</p>
 */
@FunctionalInterface
public interface ActivityExecutor {

    /**
     * Executes the given {@link InstantAction} within an activity context.
     * @param <V> the result type of the action
     * @param instantAction the action to execute; must not be {@code null}
     * @return the action result
     * @throws InstantActivityException if an error occurs while preparing or performing the activity
     */
    <V> V execute(InstantAction<V> instantAction);

}
