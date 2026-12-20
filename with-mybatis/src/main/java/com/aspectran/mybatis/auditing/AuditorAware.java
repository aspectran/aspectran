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
package com.aspectran.mybatis.auditing;

import java.util.Optional;

/**
 * Strategy interface for resolving the current auditor (for example, the logged-in
 * user ID or a system job identifier) for {@link CreatedBy} and {@link LastModifiedBy}.
 *
 * @param <T> the auditor identifier type
 */
@FunctionalInterface
public interface AuditorAware<T> {

    /**
     * Returns the current auditor identifier, if available.
     * @return an {@link Optional} containing the current auditor, or empty
     */
    Optional<T> getCurrentAuditor();

}
