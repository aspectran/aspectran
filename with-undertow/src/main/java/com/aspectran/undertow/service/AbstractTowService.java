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
package com.aspectran.undertow.service;

import com.aspectran.core.context.config.WebConfig;
import com.aspectran.core.service.CoreService;
import com.aspectran.web.service.AbstractWebService;
import io.undertow.server.handlers.resource.ResourceManager;

import java.util.Collections;
import java.util.Set;

/**
 * Abstract base class for {@link TowService} implementations.
 * <p>This class extends {@link AbstractWebService} and provides common infrastructure
 * for running Aspectran on an embedded Undertow server. It handles web-specific configurations
 * from {@link WebConfig} and provides properties for URI decoding, trailing slash redirects,
 * and session adaptability.</p>
 */
public abstract class AbstractTowService extends AbstractWebService implements TowService {

    private ResourceManager resourceManager;

    private boolean sessionAdaptable = true;

    /**
     * Instantiates a new AbstractTowService.
     * @param parentService the parent core service
     * @param derived whether this service is derived from a parent
     */
    AbstractTowService(CoreService parentService, boolean derived) {
        super(parentService, derived);
    }

    @Override
    public ResourceManager getResourceManager() {
        return resourceManager;
    }

    /**
     * Sets the resource manager for serving static files.
     * @param resourceManager the static resource manager
     */
    protected void setResourceManager(ResourceManager resourceManager) {
        this.resourceManager = resourceManager;
    }

    @Override
    public boolean isSessionAdaptable() {
        return sessionAdaptable;
    }

    /**
     * Sets whether Undertow's session management should be adapted and made available to translets.
     * @param sessionAdaptable true to enable session adaptation; false otherwise
     */
    public void setSessionAdaptable(boolean sessionAdaptable) {
        this.sessionAdaptable = sessionAdaptable;
    }

    @Override
    public <T> T getAttribute(String name) {
        return (getApplicationAdapter() != null ? getApplicationAdapter().getAttribute(name) : null);
    }

    @Override
    public void setAttribute(String name, Object value) {
        if (getApplicationAdapter() != null) {
            getApplicationAdapter().setAttribute(name, value);
        }
    }

    @Override
    public Set<String> getAttributeNames() {
        return (getApplicationAdapter() != null ? getApplicationAdapter().getAttributeNames() : Collections.emptySet());
    }

    @Override
    public void removeAttribute(String name) {
        if (getApplicationAdapter() != null) {
            getApplicationAdapter().removeAttribute(name);
        }
    }

}
