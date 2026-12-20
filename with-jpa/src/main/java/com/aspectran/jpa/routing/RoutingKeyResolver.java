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
package com.aspectran.jpa.routing;

import com.aspectran.core.activity.Activity;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Strategy interface for resolving a routing key (such as a tenant identifier,
 * shard key, or logical data source name) from the current {@link Activity}.
 */
@FunctionalInterface
public interface RoutingKeyResolver {

    /**
     * Resolves the target routing key for the given {@link Activity}.
     * @param activity the current activity
     * @return the routing key, or {@code null} to fall back to the default target
     */
    @Nullable
    Object resolveRoutingKey(@NonNull Activity activity);

}
