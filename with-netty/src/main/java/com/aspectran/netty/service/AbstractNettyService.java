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
package com.aspectran.netty.service;

import com.aspectran.core.component.session.SessionManager;
import com.aspectran.core.service.CoreService;
import com.aspectran.netty.server.session.NettySessionConfig;
import com.aspectran.web.service.AbstractWebService;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Abstract base class for {@link NettyService} implementations.
 * <p>Extends {@link AbstractWebService} and provides configuration for WebConfig,
 * URI decoding, trailing slash redirects, and session management in Netty.</p>
 *
 * <p>Created: 2026-09-02</p>
 */
public abstract class AbstractNettyService extends AbstractWebService implements NettyService {

    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private SessionManager sessionManager;

    private NettySessionConfig sessionConfig = new NettySessionConfig();

    private String contextPath = "";

    /**
     * Constructs a new abstract Netty service.
     * @param parentService the parent core service
     * @param derived whether this service is derived from parent
     */
    protected AbstractNettyService(CoreService parentService, boolean derived) {
        super(parentService, derived);
    }

    @Override
    public boolean isSessionAdaptable() {
        return sessionManager != null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String name) {
        return (T)attributes.get(name);
    }

    @Override
    public void setAttribute(String name, Object value) {
        attributes.put(name, value);
    }

    @Override
    public Set<String> getAttributeNames() {
        return Collections.unmodifiableSet(attributes.keySet());
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }

    @Override
    public SessionManager getSessionManager() {
        return sessionManager;
    }

    @Override
    public void setSessionManager(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    /**
     * Returns the session configuration settings used by this service.
     * @return the session configuration
     */
    public NettySessionConfig getSessionConfig() {
        return sessionConfig;
    }

    /**
     * Sets the session configuration settings for this service.
     * @param sessionConfig the session configuration
     */
    public void setSessionConfig(NettySessionConfig sessionConfig) {
        this.sessionConfig = (sessionConfig != null ? sessionConfig : new NettySessionConfig());
    }

    @Override
    public String getContextPath() {
        return contextPath;
    }

    @Override
    public void setContextPath(String contextPath) {
        if (contextPath != null && !contextPath.isEmpty() && !contextPath.equals("/")) {
            if (!contextPath.startsWith("/")) {
                contextPath = "/" + contextPath;
            }
            if (contextPath.endsWith("/")) {
                contextPath = contextPath.substring(0, contextPath.length() - 1);
            }
            this.contextPath = contextPath;
        } else {
            this.contextPath = "";
        }
    }

}
