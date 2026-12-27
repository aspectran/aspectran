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
package com.aspectran.netty.adapter;

import com.aspectran.core.adapter.AbstractSessionAdapter;
import com.aspectran.core.component.session.ManagedSession;
import com.aspectran.core.component.session.Session;
import com.aspectran.core.component.session.SessionManager;
import com.aspectran.netty.activity.NettyActivity;
import com.aspectran.netty.server.handler.accesslog.NettyAccessLogHandler;
import com.aspectran.netty.server.session.ChannelSessionHelper;
import com.aspectran.netty.server.session.NettySessionConfig;
import com.aspectran.netty.service.AbstractNettyService;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import org.jspecify.annotations.NonNull;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;

/**
 * An adapter that exposes session management in a Netty environment
 * via the {@link com.aspectran.core.adapter.SessionAdapter} interface.
 * <p>Integrates with Aspectran's {@link SessionManager} and manages HTTP session cookies.</p>
 *
 * <p>Created: 2026-09-02</p>
 */
public class NettySessionAdapter extends AbstractSessionAdapter {

    private final ChannelHandlerContext ctx;

    private final boolean accessLogEnabled;

    private final FullHttpRequest request;

    private final NettyResponseAdapter responseAdapter;

    private final SessionManager sessionManager;

    private final NettySessionConfig sessionConfig;

    private volatile Session session;

    private volatile boolean newSession;

    /**
     * Creates a new {@code NettySessionAdapter}.
     * @param ctx the Netty {@link ChannelHandlerContext} for the client connection
     * @param request the native Netty HTTP request
     * @param responseAdapter the response adapter used to write session cookies
     * @param activity the current {@link NettyActivity}
     */
    public NettySessionAdapter(
            ChannelHandlerContext ctx,
            FullHttpRequest request,
            NettyResponseAdapter responseAdapter,
            @NonNull NettyActivity activity) {
        super(request);
        this.ctx = ctx;
        this.accessLogEnabled = NettyAccessLogHandler.isLoggingEnabled(ctx);
        this.request = request;
        this.responseAdapter = responseAdapter;

        if (activity.getNettyService() instanceof AbstractNettyService service) {
            this.sessionManager = service.getSessionManager();
            this.sessionConfig = service.getSessionConfig();
        } else {
            this.sessionManager = null;
            this.sessionConfig = null;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAdaptee() {
        return (T) getSession(false);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAdaptee(boolean create) {
        return (T) getSession(create);
    }

    @Override
    public String getId() {
        return getId(false);
    }

    @Override
    public String getId(boolean create) {
        Session sess = getSession(create);
        return (sess != null ? sess.getId() : null);
    }

    @Override
    public long getCreationTime() {
        Session sess = getSession(false);
        return (sess != null ? sess.getCreationTime() : 0L);
    }

    @Override
    public long getLastAccessedTime() {
        Session sess = getSession(false);
        return (sess != null ? sess.getLastAccessedTime() : 0L);
    }

    @Override
    public int getMaxInactiveInterval() {
        Session sess = getSession(false);
        return (sess != null ? sess.getMaxInactiveInterval() : 0);
    }

    @Override
    public void setMaxInactiveInterval(int interval) {
        Session sess = getSession(true);
        if (sess != null) {
            sess.setMaxInactiveInterval(interval);
        }
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        Session sess = getSession(false);
        return (sess != null ? Collections.enumeration(sess.getAttributeNames()) : Collections.emptyEnumeration());
    }

    @Override
    public Set<String> getAttributeNameSet() {
        Session sess = getSession(false);
        return (sess != null ? sess.getAttributeNames() : Collections.emptySet());
    }

    @Override
    public boolean containsAttribute(String name) {
        return (getAttribute(name) != null);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String name) {
        Session sess = getSession(false);
        return (sess != null ? (T) sess.getAttribute(name) : null);
    }

    @Override
    public void setAttribute(String name, Object value) {
        Session sess = getSession(true);
        if (sess != null) {
            sess.setAttribute(name, value);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T setAttributeIfAbsent(String name, T value) {
        if (value != null) {
            Session sess = getSession(true);
            if (sess != null) {
                return (T) sess.setAttributeIfAbsent(name, value);
            }
            return null;
        }
        return getAttribute(name);
    }

    @Override
    public void removeAttribute(String name) {
        Session sess = getSession(false);
        if (sess != null) {
            sess.removeAttribute(name);
        }
    }

    @Override
    public void clear() {
        Session sess = getSession(false);
        if (sess != null) {
            for (String name : sess.getAttributeNames()) {
                sess.removeAttribute(name);
            }
        }
    }

    @Override
    public void invalidate() {
        Session sess = getSession(false);
        if (sess != null) {
            try {
                sess.invalidate();
            } finally {
                session = null;
                setSessionIdToChannel(null);
            }
            if (sessionConfig != null && responseAdapter != null) {
                responseAdapter.addHeader(HttpHeaderNames.SET_COOKIE.toString(), sessionConfig.encodeExpiredCookie());
            }
        }
    }

    @Override
    public boolean isValid() {
        Session sess = getSession(false);
        return (sess != null && sess.isValid());
    }

    @Override
    public boolean isNew() {
        Session sess = getSession(false);
        return (sess == null || newSession);
    }

    @Override
    public long getRemainingInactiveInterval() {
        Session sess = getSession(false);
        return (sess != null ? sess.getRemainingInactiveInterval() : -1L);
    }

    @Override
    public String changeSessionId() {
        Session sess = getSession(false);
        if (sess != null && sessionManager != null && sessionConfig != null) {
            String newId = sessionManager.createSessionId();
            String oldId = sess.getId();
            String renewedId = sessionManager.renewSessionId(oldId, newId);
            if (renewedId != null) {
                setSessionIdToChannel(renewedId);
                if (responseAdapter != null) {
                    responseAdapter.addHeader(HttpHeaderNames.SET_COOKIE.toString(), sessionConfig.encodeCookie(renewedId));
                }
                return renewedId;
            }
        }
        return null;
    }

    /**
     * Records an access to the underlying session, updating its last accessed time.
     */
    public void access() {
        Session sess = getSession(false);
        if (sess != null) {
            sess.access();
        }
    }

    /**
     * Completes request processing for the underlying session.
     */
    public void complete() {
        Session sess = getSession(false);
        if (sess != null) {
            sess.complete();
        }
    }

    /**
     * Retrieves the current {@link Session}, or creates a new one if requested.
     * @param create true to create a new session if one does not already exist
     * @return the existing or newly created session, or {@code null}
     */
    public Session getSession(boolean create) {
        Session sess = this.session;
        if (sess != null) {
            if (sess.isValid()) {
                setSessionIdToChannel(sess.getId());
                return sess;
            } else {
                this.session = null;
                setSessionIdToChannel(null);
            }
        }

        if (sessionManager == null || sessionConfig == null) {
            return null;
        }

        synchronized (this) {
            sess = this.session;
            if (sess != null && sess.isValid()) {
                setSessionIdToChannel(sess.getId());
                return sess;
            }

            String sessionId = sessionConfig.findSessionId(request);
            if (sessionId != null) {
                ManagedSession existingSession = sessionManager.getSession(sessionId);
                if (existingSession != null && existingSession.isValid()) {
                    this.session = existingSession;
                    setSessionIdToChannel(existingSession.getId());
                    return existingSession;
                }
            }

            if (create) {
                String newId = sessionManager.createSessionId();
                ManagedSession created = sessionManager.createSession(newId);
                this.newSession = true;
                this.session = created;
                setSessionIdToChannel(newId);

                if (responseAdapter != null) {
                    responseAdapter.addHeader(HttpHeaderNames.SET_COOKIE.toString(), sessionConfig.encodeCookie(newId));
                }
                return created;
            }
        }

        return null;
    }

    private void setSessionIdToChannel(String sessionId) {
        if (accessLogEnabled && ctx != null && ctx.channel() != null) {
            ChannelSessionHelper.setSessionId(ctx.channel(), sessionId);
        }
    }

}
