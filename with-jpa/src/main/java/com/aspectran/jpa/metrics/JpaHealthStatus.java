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
package com.aspectran.jpa.metrics;

import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable health check snapshot for a JPA {@link jakarta.persistence.EntityManagerFactory}.
 */
public final class JpaHealthStatus {

    private final boolean up;

    @Nullable
    private final String persistenceUnitName;

    private final long latencyMillis;

    @Nullable
    private final String errorMessage;

    private final Map<String, Object> details;

    public JpaHealthStatus(boolean up,
                           @Nullable String persistenceUnitName,
                           long latencyMillis,
                           @Nullable String errorMessage,
                           @Nullable Map<String, Object> details) {
        this.up = up;
        this.persistenceUnitName = persistenceUnitName;
        this.latencyMillis = latencyMillis;
        this.errorMessage = errorMessage;
        this.details = (details != null ?
                Collections.unmodifiableMap(new LinkedHashMap<>(details)) : Collections.emptyMap());
    }

    /**
     * Returns whether the persistence unit and underlying database connection are healthy.
     * @return {@code true} if healthy, {@code false} otherwise
     */
    public boolean isUp() {
        return up;
    }

    /**
     * Returns the persistence unit name, if available.
     * @return the persistence unit name
     */
    @Nullable
    public String getPersistenceUnitName() {
        return persistenceUnitName;
    }

    /**
     * Returns the health check execution duration in milliseconds.
     * @return the latency in milliseconds
     */
    public long getLatencyMillis() {
        return latencyMillis;
    }

    /**
     * Returns the failure message when {@link #isUp()} is {@code false}.
     * @return the error message, or {@code null} when healthy
     */
    @Nullable
    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * Returns optional provider statistics and diagnostic details.
     * @return unmodifiable details map
     */
    public Map<String, Object> getDetails() {
        return details;
    }

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.appendForce("up", up);
        tsb.append("unit", persistenceUnitName);
        tsb.append("latencyMillis", latencyMillis);
        tsb.append("error", errorMessage);
        if (!details.isEmpty()) {
            tsb.append("details", details);
        }
        return tsb.toString();
    }

}
