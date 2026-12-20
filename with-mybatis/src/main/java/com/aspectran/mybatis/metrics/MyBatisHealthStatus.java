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
package com.aspectran.mybatis.metrics;

import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.Map;

/**
 * Snapshot representing the health check outcome for a single MyBatis
 * {@link org.apache.ibatis.session.SqlSessionFactory}.
 */
public class MyBatisHealthStatus {

    private final boolean healthy;

    private final String environmentId;

    private final long latencyMillis;

    private final String errorMessage;

    private final Map<String, Object> details;

    /**
     * Constructs a new {@code MyBatisHealthStatus}.
     * @param healthy whether the health check succeeded
     * @param environmentId the MyBatis environment ID, or {@code null}
     * @param latencyMillis the round-trip latency in milliseconds
     * @param errorMessage the failure message if unhealthy, or {@code null}
     * @param details optional configuration or runtime details map
     */
    public MyBatisHealthStatus(boolean healthy,
                               @Nullable String environmentId,
                               long latencyMillis,
                               @Nullable String errorMessage,
                               @Nullable Map<String, Object> details) {
        this.healthy = healthy;
        this.environmentId = environmentId;
        this.latencyMillis = latencyMillis;
        this.errorMessage = errorMessage;
        this.details = (details != null ? Collections.unmodifiableMap(details) : Collections.emptyMap());
    }

    /**
     * Returns whether the checked {@code SqlSessionFactory} is healthy.
     * @return {@code true} if healthy, {@code false} otherwise
     */
    public boolean isHealthy() {
        return healthy;
    }

    /**
     * Returns the MyBatis environment ID, or {@code null}.
     * @return the environment ID
     */
    @Nullable
    public String getEnvironmentId() {
        return environmentId;
    }

    /**
     * Returns the validation check latency in milliseconds.
     * @return the latency in milliseconds
     */
    public long getLatencyMillis() {
        return latencyMillis;
    }

    /**
     * Returns the failure message when {@link #isHealthy()} is {@code false}.
     * @return the error message, or {@code null}
     */
    @Nullable
    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * Returns an unmodifiable map of MyBatis configuration and environment details.
     * @return the details map
     */
    @NonNull
    public Map<String, Object> getDetails() {
        return details;
    }

    @Override
    public String toString() {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.appendForce("healthy", healthy);
        tsb.append("environment", environmentId);
        tsb.append("latencyMillis", latencyMillis);
        tsb.append("error", errorMessage);
        if (!details.isEmpty()) {
            tsb.append("details", details);
        }
        return tsb.toString();
    }

}
