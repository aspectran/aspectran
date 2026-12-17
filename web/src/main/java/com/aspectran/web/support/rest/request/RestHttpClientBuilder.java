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

import com.aspectran.utils.Assert;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Fluent builder for creating a {@link CloseableHttpClient} preconfigured with
 * sensible defaults for REST API calls.
 * <p>Unlike a shared global pool, this builder does not allocate any connection pool
 * or background threads until {@link #build()} (or {@link #buildConnectionManager()})
 * is invoked. Callers remain responsible for closing the returned
 * {@link CloseableHttpClient} when it is no longer needed.</p>
 *
 * <p>Default settings:</p>
 * <ul>
 *   <li>{@code connectTimeout}: 10 seconds</li>
 *   <li>{@code connectionRequestTimeout}: 5 seconds</li>
 *   <li>{@code responseTimeout}: 30 seconds</li>
 *   <li>{@code idleTimeout}: 30 seconds</li>
 *   <li>{@code connectionKeepAlive}: 30 seconds</li>
 *   <li>{@code timeToLive}: 3 minutes</li>
 *   <li>{@code maxTotal}: 50</li>
 *   <li>{@code defaultMaxPerRoute}: 10</li>
 *   <li>{@code evictExpiredConnections}: {@code true}</li>
 *   <li>{@code cookieManagementEnabled}: {@code false}</li>
 *   <li>{@code authCachingEnabled}: {@code false}</li>
 * </ul>
 *
 * @since 9.9.0
 */
public class RestHttpClientBuilder {

    public static final Timeout DEFAULT_CONNECT_TIMEOUT = Timeout.ofSeconds(10);
    public static final Timeout DEFAULT_CONNECTION_REQUEST_TIMEOUT = Timeout.ofSeconds(5);
    public static final Timeout DEFAULT_RESPONSE_TIMEOUT = Timeout.ofSeconds(30);
    public static final Timeout DEFAULT_IDLE_TIMEOUT = Timeout.ofSeconds(30);
    public static final TimeValue DEFAULT_CONNECTION_KEEP_ALIVE = TimeValue.ofSeconds(30);
    public static final TimeValue DEFAULT_TIME_TO_LIVE = TimeValue.ofMinutes(3);

    public static final int DEFAULT_MAX_TOTAL = 50;
    public static final int DEFAULT_MAX_PER_ROUTE = 10;

    private Timeout connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Timeout socketTimeout;
    private Timeout connectionRequestTimeout = DEFAULT_CONNECTION_REQUEST_TIMEOUT;
    private Timeout responseTimeout = DEFAULT_RESPONSE_TIMEOUT;
    private Timeout idleTimeout = DEFAULT_IDLE_TIMEOUT;
    private TimeValue validateAfterInactivity;
    private TimeValue timeToLive = DEFAULT_TIME_TO_LIVE;
    private TimeValue connectionKeepAlive = DEFAULT_CONNECTION_KEEP_ALIVE;

    private int maxTotal = DEFAULT_MAX_TOTAL;
    private int defaultMaxPerRoute = DEFAULT_MAX_PER_ROUTE;

    private boolean evictExpiredConnections = true;
    private boolean cookieManagementEnabled = false;
    private boolean authCachingEnabled = false;
    private boolean redirectHandlingEnabled = true;
    private boolean automaticRetriesEnabled = true;
    private boolean contentCompressionEnabled = true;

    private String userAgent;
    private HttpHost proxy;

    private Consumer<ConnectionConfig.Builder> connectionConfigCustomizer;
    private Consumer<RequestConfig.Builder> requestConfigCustomizer;
    private Consumer<PoolingHttpClientConnectionManager> connectionManagerCustomizer;
    private Consumer<HttpClientBuilder> httpClientCustomizer;

    private RestHttpClientBuilder() {
    }

    /**
     * Creates a new {@link RestHttpClientBuilder} with default API client settings.
     * @return a new {@link RestHttpClientBuilder} instance
     */
    @NonNull
    public static RestHttpClientBuilder create() {
        return new RestHttpClientBuilder();
    }

    /**
     * Sets the connect timeout until a new connection is established.
     * @param connectTimeout the connect timeout, or {@code null} to use the library default
     * @return this builder
     */
    public RestHttpClientBuilder connectTimeout(@Nullable Timeout connectTimeout) {
        this.connectTimeout = connectTimeout;
        return this;
    }

    /**
     * Sets the connect timeout until a new connection is established.
     * @param timeout the timeout duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder connectTimeout(long timeout, @NonNull TimeUnit timeUnit) {
        this.connectTimeout = Timeout.of(timeout, timeUnit);
        return this;
    }

    /**
     * Sets the low-level socket timeout ({@code SO_TIMEOUT}).
     * <p>Leave unset ({@code null}) unless you specifically want a socket-level timeout
     * separate from {@link #responseTimeout(Timeout)}.</p>
     * @param socketTimeout the socket timeout, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder socketTimeout(@Nullable Timeout socketTimeout) {
        this.socketTimeout = socketTimeout;
        return this;
    }

    /**
     * Sets the low-level socket timeout ({@code SO_TIMEOUT}).
     * @param timeout the timeout duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder socketTimeout(long timeout, @NonNull TimeUnit timeUnit) {
        this.socketTimeout = Timeout.of(timeout, timeUnit);
        return this;
    }

    /**
     * Sets the timeout used when requesting a connection from the connection manager.
     * @param connectionRequestTimeout the connection request timeout, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder connectionRequestTimeout(@Nullable Timeout connectionRequestTimeout) {
        this.connectionRequestTimeout = connectionRequestTimeout;
        return this;
    }

    /**
     * Sets the timeout used when requesting a connection from the connection manager.
     * @param timeout the timeout duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder connectionRequestTimeout(long timeout, @NonNull TimeUnit timeUnit) {
        this.connectionRequestTimeout = Timeout.of(timeout, timeUnit);
        return this;
    }

    /**
     * Sets the response timeout until arrival of a response from the opposite endpoint.
     * @param responseTimeout the response timeout, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder responseTimeout(@Nullable Timeout responseTimeout) {
        this.responseTimeout = responseTimeout;
        return this;
    }

    /**
     * Sets the response timeout until arrival of a response from the opposite endpoint.
     * @param timeout the timeout duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder responseTimeout(long timeout, @NonNull TimeUnit timeUnit) {
        this.responseTimeout = Timeout.of(timeout, timeUnit);
        return this;
    }

    /**
     * Sets the maximum period of idleness for a pooled connection before it becomes
     * ineligible for reuse.
     * @param idleTimeout the maximum idle period, or {@code null} to disable
     * @return this builder
     */
    public RestHttpClientBuilder idleTimeout(@Nullable Timeout idleTimeout) {
        this.idleTimeout = idleTimeout;
        return this;
    }

    /**
     * Sets the maximum period of idleness for a pooled connection before it becomes
     * ineligible for reuse.
     * @param timeout the idle timeout duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder idleTimeout(long timeout, @NonNull TimeUnit timeUnit) {
        this.idleTimeout = Timeout.of(timeout, timeUnit);
        return this;
    }

    /**
     * Sets the period of inactivity after which persistent connections must be
     * re-validated prior to being leased.
     * @param validateAfterInactivity the inactivity period, or {@code null} for default
     * @return this builder
     */
    public RestHttpClientBuilder validateAfterInactivity(@Nullable TimeValue validateAfterInactivity) {
        this.validateAfterInactivity = validateAfterInactivity;
        return this;
    }

    /**
     * Sets the period of inactivity after which persistent connections must be
     * re-validated prior to being leased.
     * @param duration the inactivity duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder validateAfterInactivity(long duration, @NonNull TimeUnit timeUnit) {
        this.validateAfterInactivity = TimeValue.of(duration, timeUnit);
        return this;
    }

    /**
     * Sets the total span of time connections can be kept alive or execute requests.
     * @param timeToLive the connection time-to-live, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder timeToLive(@Nullable TimeValue timeToLive) {
        this.timeToLive = timeToLive;
        return this;
    }

    /**
     * Sets the total span of time connections can be kept alive or execute requests.
     * @param duration the time-to-live duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder timeToLive(long duration, @NonNull TimeUnit timeUnit) {
        this.timeToLive = TimeValue.of(duration, timeUnit);
        return this;
    }

    /**
     * Sets the default keep-alive duration when not explicitly communicated by the
     * origin server with a {@code Keep-Alive} response header.
     * @param connectionKeepAlive the default keep-alive duration, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder connectionKeepAlive(@Nullable TimeValue connectionKeepAlive) {
        this.connectionKeepAlive = connectionKeepAlive;
        return this;
    }

    /**
     * Sets the default keep-alive duration when not explicitly communicated by the
     * origin server with a {@code Keep-Alive} response header.
     * @param duration the keep-alive duration
     * @param timeUnit the time unit
     * @return this builder
     */
    public RestHttpClientBuilder connectionKeepAlive(long duration, @NonNull TimeUnit timeUnit) {
        this.connectionKeepAlive = TimeValue.of(duration, timeUnit);
        return this;
    }

    /**
     * Sets the maximum total number of connections in the pool.
     * @param maxTotal the maximum total connections (must be positive)
     * @return this builder
     */
    public RestHttpClientBuilder maxTotal(int maxTotal) {
        Assert.isTrue(maxTotal > 0, "maxTotal must be positive");
        this.maxTotal = maxTotal;
        return this;
    }

    /**
     * Sets the default maximum number of connections per route.
     * @param defaultMaxPerRoute the default max connections per route (must be positive)
     * @return this builder
     */
    public RestHttpClientBuilder defaultMaxPerRoute(int defaultMaxPerRoute) {
        Assert.isTrue(defaultMaxPerRoute > 0, "defaultMaxPerRoute must be positive");
        this.defaultMaxPerRoute = defaultMaxPerRoute;
        return this;
    }

    /**
     * Sets whether to proactively evict expired connections from the pool using a
     * background thread. Defaults to {@code true}.
     * @param evictExpiredConnections {@code true} to enable background eviction
     * @return this builder
     */
    public RestHttpClientBuilder evictExpiredConnections(boolean evictExpiredConnections) {
        this.evictExpiredConnections = evictExpiredConnections;
        return this;
    }

    /**
     * Sets whether cookie management is enabled. Defaults to {@code false} to avoid
     * sharing cookies across independent API calls.
     * @param cookieManagementEnabled {@code true} to enable cookie management
     * @return this builder
     */
    public RestHttpClientBuilder cookieManagementEnabled(boolean cookieManagementEnabled) {
        this.cookieManagementEnabled = cookieManagementEnabled;
        return this;
    }

    /**
     * Sets whether authentication caching is enabled. Defaults to {@code false}.
     * @param authCachingEnabled {@code true} to enable authentication caching
     * @return this builder
     */
    public RestHttpClientBuilder authCachingEnabled(boolean authCachingEnabled) {
        this.authCachingEnabled = authCachingEnabled;
        return this;
    }

    /**
     * Sets whether automatic HTTP redirect handling is enabled. Defaults to {@code true}.
     * @param redirectHandlingEnabled {@code true} to follow redirects automatically
     * @return this builder
     */
    public RestHttpClientBuilder redirectHandlingEnabled(boolean redirectHandlingEnabled) {
        this.redirectHandlingEnabled = redirectHandlingEnabled;
        return this;
    }

    /**
     * Sets whether automatic request retries are enabled. Defaults to {@code true}.
     * @param automaticRetriesEnabled {@code true} to allow automatic retries
     * @return this builder
     */
    public RestHttpClientBuilder automaticRetriesEnabled(boolean automaticRetriesEnabled) {
        this.automaticRetriesEnabled = automaticRetriesEnabled;
        return this;
    }

    /**
     * Sets whether automatic response content decompression is enabled. Defaults to {@code true}.
     * @param contentCompressionEnabled {@code true} to enable content decompression
     * @return this builder
     */
    public RestHttpClientBuilder contentCompressionEnabled(boolean contentCompressionEnabled) {
        this.contentCompressionEnabled = contentCompressionEnabled;
        return this;
    }

    /**
     * Sets the {@code User-Agent} header value sent by the client.
     * @param userAgent the user-agent string, or {@code null} for the default
     * @return this builder
     */
    public RestHttpClientBuilder userAgent(@Nullable String userAgent) {
        this.userAgent = userAgent;
        return this;
    }

    /**
     * Sets the default HTTP proxy host.
     * @param proxy the proxy host, or {@code null}
     * @return this builder
     */
    public RestHttpClientBuilder proxy(@Nullable HttpHost proxy) {
        this.proxy = proxy;
        return this;
    }

    /**
     * Registers a customizer callback for the {@link ConnectionConfig.Builder}.
     * Multiple calls are composed in order.
     * @param customizer the customizer callback
     * @return this builder
     */
    public RestHttpClientBuilder customizeConnectionConfig(@NonNull Consumer<ConnectionConfig.Builder> customizer) {
        this.connectionConfigCustomizer = compose(this.connectionConfigCustomizer, customizer);
        return this;
    }

    /**
     * Registers a customizer callback for the {@link RequestConfig.Builder}.
     * Multiple calls are composed in order.
     * @param customizer the customizer callback
     * @return this builder
     */
    public RestHttpClientBuilder customizeRequestConfig(@NonNull Consumer<RequestConfig.Builder> customizer) {
        this.requestConfigCustomizer = compose(this.requestConfigCustomizer, customizer);
        return this;
    }

    /**
     * Registers a customizer callback for the {@link PoolingHttpClientConnectionManager}.
     * Useful for per-route tuning or retaining a reference for pool statistics.
     * Multiple calls are composed in order.
     * @param customizer the customizer callback
     * @return this builder
     */
    public RestHttpClientBuilder customizeConnectionManager(@NonNull Consumer<PoolingHttpClientConnectionManager> customizer) {
        this.connectionManagerCustomizer = compose(this.connectionManagerCustomizer, customizer);
        return this;
    }

    /**
     * Registers a customizer callback for the underlying {@link HttpClientBuilder}.
     * Multiple calls are composed in order.
     * @param customizer the customizer callback
     * @return this builder
     */
    public RestHttpClientBuilder customizeHttpClient(@NonNull Consumer<HttpClientBuilder> customizer) {
        this.httpClientCustomizer = compose(this.httpClientCustomizer, customizer);
        return this;
    }

    private static <T> Consumer<T> compose(@Nullable Consumer<T> current, @NonNull Consumer<T> next) {
        Assert.notNull(next, "customizer must not be null");
        return (current != null ? current.andThen(next) : next);
    }

    /**
     * Builds the {@link ConnectionConfig} based on the current builder settings.
     * @return a new {@link ConnectionConfig} instance
     */
    @NonNull
    public ConnectionConfig buildConnectionConfig() {
        ConnectionConfig.Builder builder = ConnectionConfig.custom()
                .setConnectTimeout(connectTimeout)
                .setSocketTimeout(socketTimeout)
                .setIdleTimeout(idleTimeout)
                .setValidateAfterInactivity(validateAfterInactivity)
                .setTimeToLive(timeToLive);
        if (connectionConfigCustomizer != null) {
            connectionConfigCustomizer.accept(builder);
        }
        return builder.build();
    }

    /**
     * Builds the {@link RequestConfig} based on the current builder settings.
     * @return a new {@link RequestConfig} instance
     */
    @NonNull
    public RequestConfig buildRequestConfig() {
        RequestConfig.Builder builder = RequestConfig.custom()
                .setConnectionRequestTimeout(connectionRequestTimeout)
                .setResponseTimeout(responseTimeout)
                .setConnectionKeepAlive(connectionKeepAlive);
        if (requestConfigCustomizer != null) {
            requestConfigCustomizer.accept(builder);
        }
        return builder.build();
    }

    /**
     * Builds and configures a {@link PoolingHttpClientConnectionManager} using
     * {@link #buildConnectionConfig()} and the configured pool limits.
     * @return a new {@link PoolingHttpClientConnectionManager} instance
     */
    @NonNull
    public PoolingHttpClientConnectionManager buildConnectionManager() {
        PoolingHttpClientConnectionManager connectionManager = new PoolingHttpClientConnectionManager();
        connectionManager.setMaxTotal(maxTotal);
        connectionManager.setDefaultMaxPerRoute(defaultMaxPerRoute);
        connectionManager.setDefaultConnectionConfig(buildConnectionConfig());
        if (connectionManagerCustomizer != null) {
            connectionManagerCustomizer.accept(connectionManager);
        }
        return connectionManager;
    }

    /**
     * Builds a new {@link CloseableHttpClient} configured for REST API calls.
     * @return a new {@link CloseableHttpClient} instance
     */
    @NonNull
    public CloseableHttpClient build() {
        PoolingHttpClientConnectionManager connectionManager = buildConnectionManager();
        RequestConfig requestConfig = buildRequestConfig();

        HttpClientBuilder builder = HttpClientBuilder.create()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig);

        if (evictExpiredConnections) {
            builder.evictExpiredConnections();
        }
        if (!cookieManagementEnabled) {
            builder.disableCookieManagement();
        }
        if (!authCachingEnabled) {
            builder.disableAuthCaching();
        }
        if (!redirectHandlingEnabled) {
            builder.disableRedirectHandling();
        }
        if (!automaticRetriesEnabled) {
            builder.disableAutomaticRetries();
        }
        if (!contentCompressionEnabled) {
            builder.disableContentCompression();
        }
        if (userAgent != null) {
            builder.setUserAgent(userAgent);
        }
        if (proxy != null) {
            builder.setProxy(proxy);
        }
        if (httpClientCustomizer != null) {
            httpClientCustomizer.accept(builder);
        }
        return builder.build();
    }

}
