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
package com.aspectran.jetty.server.session;

import com.aspectran.utils.Assert;
import jakarta.servlet.http.HttpServletRequest;
import org.eclipse.jetty.ee11.servlet.ServletContextRequest;
import org.eclipse.jetty.ee11.servlet.SessionHandler;
import org.eclipse.jetty.http.MetaData;
import org.eclipse.jetty.server.HttpStream;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.session.DefaultSessionCache;
import org.eclipse.jetty.session.ManagedSession;
import org.eclipse.jetty.session.SessionCache;
import org.eclipse.jetty.session.SessionDataStore;
import org.eclipse.jetty.session.SessionDataStoreFactory;
import org.eclipse.jetty.util.Callback;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;

/**
 * An extended version of Jetty's {@link SessionHandler}.
 */
public class JettySessionHandler extends SessionHandler {

    private static final String SESSION_COMPLETED_ATTR = JettySessionHandler.class.getName() + ".SESSION_COMPLETED";

    /**
     * Constructs a new JettySessionHandler.
     */
    public JettySessionHandler() {
        super();

        // Disable URL-based session tracking (no more 'jsessionid' in the URL)
        setUsingUriParameters(false);
    }

    /**
     * Sets the session data store factory.
     * @param sessionDataStoreFactory the session data store factory
     * @throws Exception if an error occurs
     */
    public void setSessionDataStore(SessionDataStoreFactory sessionDataStoreFactory) throws Exception {
        Assert.notNull(sessionDataStoreFactory, "sessionDataStoreFactory must not be null");
        SessionDataStore sessionDataStore = sessionDataStoreFactory.getSessionDataStore(this);
        if (getSessionCache() != null) {
            getSessionCache().setSessionDataStore(sessionDataStore);
        } else {
            SessionCache sessionCache = new DefaultSessionCache(this);
            sessionCache.setSessionDataStore(sessionDataStore);
            setSessionCache(sessionCache);
        }
    }

    /**
     * Completes the active session associated with the given servlet request early
     * (e.g., once a streaming activity finishes) and marks the request so that
     * Jetty's stream completion callback does not release the session a second time.
     * @param servletRequest the current servlet request
     */
    public void completeActiveSession(@Nullable HttpServletRequest servletRequest) {
        if (servletRequest == null) {
            return;
        }
        ServletContextRequest contextRequest = ServletContextRequest.getServletContextRequest(servletRequest);
        if (contextRequest != null && !Boolean.TRUE.equals(contextRequest.getAttribute(SESSION_COMPLETED_ATTR))) {
            contextRequest.setAttribute(SESSION_COMPLETED_ATTR, Boolean.TRUE);
            ManagedSession session = contextRequest.getManagedSession();
            if (session != null) {
                complete(session);
            }
        }
    }

    @Override
    protected void addSessionStreamWrapper(@NonNull Request request) {
        request.addHttpStreamWrapper(stream -> new HttpStream.Wrapper(stream) {
            @Override
            public void send(MetaData.Request metaRequest, MetaData.Response metaResponse, boolean last,
                             ByteBuffer content, Callback callback) {
                if (metaResponse != null) {
                    request.getContext().run(() -> commit(getManagedSession(request)), request);
                }
                super.send(metaRequest, metaResponse, last, content, callback);
            }

            @Override
            public void succeeded() {
                if (!Boolean.TRUE.equals(request.getAttribute(SESSION_COMPLETED_ATTR))) {
                    request.getContext().run(() -> complete(getManagedSession(request)), request);
                }
                super.succeeded();
            }

            @Override
            public void failed(Throwable x) {
                if (!Boolean.TRUE.equals(request.getAttribute(SESSION_COMPLETED_ATTR))) {
                    request.getContext().run(() -> complete(getManagedSession(request)), request);
                }
                super.failed(x);
            }
        });
    }

}
