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
package com.aspectran.web.service;

import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.context.config.AcceptableConfig;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.core.context.config.WebSseConfig;
import com.aspectran.core.service.CoreService;
import com.aspectran.core.service.DefaultCoreService;
import com.aspectran.core.service.RequestAcceptor;
import com.aspectran.utils.Assert;
import com.aspectran.web.sse.SseEmitterRegistry;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Abstract base class for {@link WebService} implementations across Servlet,
 * Undertow, and Netty runtimes.
 * <p>Extends {@link DefaultCoreService} to centralize common {@link WebConfig}
 * handling, context-scoped {@link SseEmitterRegistry} lifecycle management, and
 * active {@link ResponseStream} tracking for graceful shutdown.</p>
 *
 * <p>Created: 2026-12-12</p>
 */
public abstract class AbstractWebService extends DefaultCoreService implements WebService {

    private static final Logger logger = LoggerFactory.getLogger(AbstractWebService.class);

    private final SseEmitterRegistry sseEmitterRegistry;

    private final Set<ResponseStream> activeStreams = ConcurrentHashMap.newKeySet();

    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    private String uriDecoding;

    private boolean trailingSlashRedirect;

    private boolean legacyHeadHandling = true;

    private boolean proxyAddressForwarding;

    private boolean asyncHeartbeatExplicitlyConfigured;

    /**
     * Instantiates a new {@code AbstractWebService}.
     */
    protected AbstractWebService() {
        this(null, false);
    }

    /**
     * Instantiates a new {@code AbstractWebService}.
     * @param parentService the parent core service, or {@code null}
     * @param derived whether this service is derived from the parent service
     */
    protected AbstractWebService(CoreService parentService, boolean derived) {
        super(parentService, derived);
        this.sseEmitterRegistry = new SseEmitterRegistry(this);
    }

    /**
     * Returns the character encoding used for decoding request URIs.
     * @return the URI decoding charset name
     */
    public String getUriDecoding() {
        return uriDecoding;
    }

    /**
     * Sets the character encoding to use for URI decoding.
     * @param uriDecoding the charset name (e.g. "UTF-8")
     */
    protected void setUriDecoding(String uriDecoding) {
        this.uriDecoding = uriDecoding;
    }

    /**
     * Returns whether requests with a trailing slash should be redirected.
     * @return {@code true} if trailing slash redirect is enabled; {@code false} otherwise
     */
    public boolean isTrailingSlashRedirect() {
        return trailingSlashRedirect;
    }

    /**
     * Sets whether requests with a trailing slash should be redirected.
     * @param trailingSlashRedirect {@code true} to enable trailing slash redirect; {@code false} otherwise
     */
    protected void setTrailingSlashRedirect(boolean trailingSlashRedirect) {
        this.trailingSlashRedirect = trailingSlashRedirect;
    }

    /**
     * Returns whether legacy HTTP HEAD request handling is enabled.
     * @return {@code true} if legacy HEAD handling is enabled; {@code false} otherwise
     */
    public boolean isLegacyHeadHandling() {
        return legacyHeadHandling;
    }

    /**
     * Sets whether legacy HTTP HEAD request handling is enabled.
     * @param legacyHeadHandling {@code true} to enable legacy HEAD handling; {@code false} otherwise
     */
    public void setLegacyHeadHandling(boolean legacyHeadHandling) {
        this.legacyHeadHandling = legacyHeadHandling;
    }

    @Override
    public boolean isProxyAddressForwarding() {
        return proxyAddressForwarding;
    }

    @Override
    public void setProxyAddressForwarding(boolean proxyAddressForwarding) {
        this.proxyAddressForwarding = proxyAddressForwarding;
    }

    /**
     * Sets the default asynchronous heartbeat dispatch mode for the primary
     * {@link SseEmitterRegistry} when {@code web.sse.asyncHeartbeat} is not
     * explicitly configured.
     * @param defaultAsyncHeartbeat {@code true} to enable asynchronous heartbeat dispatch by default
     */
    protected void setDefaultAsyncHeartbeat(boolean defaultAsyncHeartbeat) {
        if (!asyncHeartbeatExplicitlyConfigured) {
            this.sseEmitterRegistry.setAsyncHeartbeat(defaultAsyncHeartbeat);
        }
    }

    @Override
    @NonNull
    public SseEmitterRegistry getSseEmitterRegistry() {
        return sseEmitterRegistry;
    }

    @Override
    public void registerResponseStream(@NonNull ResponseStream stream) {
        Assert.notNull(stream, "stream must not be null");
        if (shuttingDown.get()) {
            stream.complete();
            return;
        }
        activeStreams.add(stream);
        stream.onClose(() -> activeStreams.remove(stream));
        if (!stream.isOpen() || shuttingDown.get()) {
            activeStreams.remove(stream);
            if (shuttingDown.get()) {
                stream.complete();
            }
        }
    }

    @Override
    public void unregisterResponseStream(@NonNull ResponseStream stream) {
        Assert.notNull(stream, "stream must not be null");
        activeStreams.remove(stream);
    }

    @Override
    protected void doStart() throws Exception {
        shuttingDown.set(false);
        super.doStart();
        sseEmitterRegistry.start();
    }

    private void stopRegistrySafely(@NonNull SseEmitterRegistry registry) {
        if (registry.isStoppable()) {
            try {
                registry.stop();
            } catch (Exception e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Error stopping SseEmitterRegistry {}: {}", registry, e.getMessage());
                }
            }
        }
    }

    @Override
    public void prepareShutdown() {
        if (shuttingDown.compareAndSet(false, true)) {
            if (logger.isDebugEnabled() &&
                    (sseEmitterRegistry.size() > 0 || !activeStreams.isEmpty())) {
                logger.debug("Draining SSE registry ({} emitters) and {} active streaming responses for {}",
                        sseEmitterRegistry.size(), activeStreams.size(), getServiceName());
            }
            stopRegistrySafely(sseEmitterRegistry);
            if (!activeStreams.isEmpty()) {
                for (ResponseStream stream : List.copyOf(activeStreams)) {
                    try {
                        stream.complete();
                    } catch (Exception e) {
                        if (logger.isDebugEnabled()) {
                            logger.debug("Error completing active response stream during shutdown: {}", e.getMessage());
                        }
                    }
                }
                activeStreams.clear();
            }
        }
    }

    @Override
    protected void doStopping() throws Exception {
        prepareShutdown();
        super.doStopping();
    }

    @Override
    protected void doStop() {
        try {
            super.doStop();
        } finally {
            activeStreams.clear();
        }
    }

    @Override
    public void configure(@NonNull AspectranConfig aspectranConfig) {
        if (!isDerived()) {
            super.configure(aspectranConfig);
        }

        List<WebConfig> webConfigList = new ArrayList<>();
        if (aspectranConfig.hasWebConfig()) {
            webConfigList.add(aspectranConfig.getWebConfig());
        }
        for (CoreService parentService = getParentService();
             parentService != null; parentService = parentService.getParentService()) {
            AspectranConfig parentConfig = parentService.getAspectranConfig();
            if (parentConfig != null && parentConfig.hasWebConfig()) {
                webConfigList.addFirst(parentConfig.getWebConfig());
            }
        }
        for (WebConfig webConfig : webConfigList) {
            configure(webConfig);
        }
    }

    /**
     * Applies web-specific settings from the given {@link WebConfig}.
     * @param webConfig the web configuration to apply
     */
    public void configure(@NonNull WebConfig webConfig) {
        if (webConfig.getUriDecoding() != null) {
            setUriDecoding(webConfig.getUriDecoding());
        }

        if (webConfig.hasTrailingSlashRedirect()) {
            setTrailingSlashRedirect(webConfig.isTrailingSlashRedirect());
        }

        if (webConfig.hasLegacyHeadHandling()) {
            setLegacyHeadHandling(webConfig.isLegacyHeadHandling());
        }

        if (webConfig.hasProxyAddressForwarding()) {
            setProxyAddressForwarding(webConfig.isProxyAddressForwarding());
        }

        AcceptableConfig acceptableConfig = webConfig.getAcceptableConfig();
        if (acceptableConfig != null) {
            setRequestAcceptor(new RequestAcceptor(acceptableConfig));
        }

        WebSseConfig sseConfig = webConfig.getSseConfig();
        if (sseConfig != null) {
            if (sseConfig.hasAsyncHeartbeat()) {
                asyncHeartbeatExplicitlyConfigured = true;
            }
            sseEmitterRegistry.configure(sseConfig);
        }
    }

}
