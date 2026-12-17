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
package com.aspectran.web.support.rest.request;

import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test cases for {@link RestHttpClientBuilder}.
 *
 * <p>Created: 2026-12-17</p>
 */
class RestHttpClientBuilderTest {

    @Test
    void testDefaultConfigurations() {
        RestHttpClientBuilder builder = RestRequest.httpClientBuilder();

        ConnectionConfig connConfig = builder.buildConnectionConfig();
        assertEquals(RestHttpClientBuilder.DEFAULT_CONNECT_TIMEOUT, connConfig.getConnectTimeout());
        assertNull(connConfig.getSocketTimeout());
        assertEquals(RestHttpClientBuilder.DEFAULT_IDLE_TIMEOUT, connConfig.getIdleTimeout());
        assertNull(connConfig.getValidateAfterInactivity());
        assertEquals(RestHttpClientBuilder.DEFAULT_TIME_TO_LIVE, connConfig.getTimeToLive());

        RequestConfig reqConfig = builder.buildRequestConfig();
        assertEquals(RestHttpClientBuilder.DEFAULT_CONNECTION_REQUEST_TIMEOUT, reqConfig.getConnectionRequestTimeout());
        assertEquals(RestHttpClientBuilder.DEFAULT_RESPONSE_TIMEOUT, reqConfig.getResponseTimeout());
        assertEquals(RestHttpClientBuilder.DEFAULT_CONNECTION_KEEP_ALIVE, reqConfig.getConnectionKeepAlive());

        try (PoolingHttpClientConnectionManager cm = builder.buildConnectionManager()) {
            assertEquals(RestHttpClientBuilder.DEFAULT_MAX_TOTAL, cm.getMaxTotal());
            assertEquals(RestHttpClientBuilder.DEFAULT_MAX_PER_ROUTE, cm.getDefaultMaxPerRoute());
        }
    }

    @Test
    void testCustomTimeoutsAndPoolLimits() throws Exception {
        HttpHost proxy = new HttpHost("proxy.example.com", 8080);

        RestHttpClientBuilder builder = RestHttpClientBuilder.create()
                .connectTimeout(3, TimeUnit.SECONDS)
                .socketTimeout(Timeout.ofSeconds(15))
                .connectionRequestTimeout(5, TimeUnit.SECONDS)
                .responseTimeout(120, TimeUnit.SECONDS)
                .idleTimeout(null)
                .validateAfterInactivity(5, TimeUnit.SECONDS)
                .timeToLive(5, TimeUnit.MINUTES)
                .connectionKeepAlive(45, TimeUnit.SECONDS)
                .maxTotal(100)
                .defaultMaxPerRoute(25)
                .proxy(proxy);

        ConnectionConfig connConfig = builder.buildConnectionConfig();
        assertEquals(Timeout.ofSeconds(3), connConfig.getConnectTimeout());
        assertEquals(Timeout.ofSeconds(15), connConfig.getSocketTimeout());
        assertNull(connConfig.getIdleTimeout());
        assertEquals(TimeValue.ofSeconds(5), connConfig.getValidateAfterInactivity());
        assertEquals(TimeValue.ofMinutes(5), connConfig.getTimeToLive());

        RequestConfig reqConfig = builder.buildRequestConfig();
        assertEquals(Timeout.ofSeconds(5), reqConfig.getConnectionRequestTimeout());
        assertEquals(Timeout.ofSeconds(120), reqConfig.getResponseTimeout());
        assertEquals(TimeValue.ofSeconds(45), reqConfig.getConnectionKeepAlive());

        try (PoolingHttpClientConnectionManager cm = builder.buildConnectionManager()) {
            assertEquals(100, cm.getMaxTotal());
            assertEquals(25, cm.getDefaultMaxPerRoute());
        }

        try (CloseableHttpClient client = builder.build()) {
            assertNotNull(client);
        }
    }

    @Test
    void testCustomizersAndBuild() throws Exception {
        HttpRoute route = new HttpRoute(new HttpHost("https", "api.example.com", 443));
        AtomicReference<PoolingHttpClientConnectionManager> capturedCm = new AtomicReference<>();
        AtomicBoolean httpClientCustomized = new AtomicBoolean();

        RestHttpClientBuilder builder = RestHttpClientBuilder.create()
                .evictExpiredConnections(true)
                .cookieManagementEnabled(false)
                .authCachingEnabled(false)
                .redirectHandlingEnabled(false)
                .automaticRetriesEnabled(false)
                .contentCompressionEnabled(false)
                .userAgent("Aspectran-Test/1.0")
                .customizeConnectionConfig(c -> c.setConnectTimeout(Timeout.ofSeconds(7)))
                .customizeConnectionConfig(c -> c.setSocketTimeout(Timeout.ofSeconds(9)))
                .customizeRequestConfig(r -> r.setResponseTimeout(Timeout.ofSeconds(60)))
                .customizeConnectionManager(cm -> {
                    cm.setMaxPerRoute(route, 40);
                    capturedCm.set(cm);
                })
                .customizeHttpClient(hb -> httpClientCustomized.set(true));

        ConnectionConfig connConfig = builder.buildConnectionConfig();
        assertEquals(Timeout.ofSeconds(7), connConfig.getConnectTimeout());
        assertEquals(Timeout.ofSeconds(9), connConfig.getSocketTimeout());

        RequestConfig reqConfig = builder.buildRequestConfig();
        assertEquals(Timeout.ofSeconds(60), reqConfig.getResponseTimeout());

        try (CloseableHttpClient client = builder.build()) {
            assertNotNull(client);
            assertTrue(httpClientCustomized.get());
            PoolingHttpClientConnectionManager cm = capturedCm.get();
            assertNotNull(cm);
            assertEquals(40, cm.getMaxPerRoute(route));
        }
    }

    @Test
    void testValidation() {
        RestHttpClientBuilder builder = RestHttpClientBuilder.create();
        assertThrows(IllegalArgumentException.class, () -> builder.maxTotal(0));
        assertThrows(IllegalArgumentException.class, () -> builder.defaultMaxPerRoute(-1));
        assertThrows(IllegalArgumentException.class, () -> builder.customizeConnectionConfig(null));
        assertThrows(IllegalArgumentException.class, () -> builder.customizeRequestConfig(null));
        assertThrows(IllegalArgumentException.class, () -> builder.customizeConnectionManager(null));
        assertThrows(IllegalArgumentException.class, () -> builder.customizeHttpClient(null));
    }

}
