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
package com.aspectran.undertow.server.session;

import com.aspectran.core.component.session.NonPersistentValue;
import com.aspectran.core.component.session.Session;
import com.aspectran.utils.Assert;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.session.SessionConfig;
import io.undertow.server.session.SessionManager;
import io.undertow.server.session.SessionReference;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * An Undertow {@link io.undertow.server.session.Session} implementation that
 * wraps and delegates to an Aspectran {@link Session}.
 *
 * <p>Created: 2019-08-11</p>
 */
public final class TowSession implements io.undertow.server.session.Session {

    private final TowSessionManager sessionManager;

    private final Session session;

    /**
     * Creates a new Undertow session that wraps the given Aspectran session.
     * @param sessionManager the session manager
     * @param session the Aspectran session
     */
    TowSession(TowSessionManager sessionManager, Session session) {
        this.sessionManager = sessionManager;
        this.session = session;
    }

    @Override
    public String getId() {
        return session.getId();
    }

    /**
     * This method is called when a request or out-of-band access is started.
     * @return {@code true} if the session is valid and accessible, {@code false} otherwise
     */
    boolean requestStarted() {
        return session.access();
    }

    @Override
    public void requestDone(@Nullable HttpServerExchange exchange) {
        if (exchange == null || sessionManager.consumeActiveSession(exchange, this)) {
            session.complete();
        }
    }

    @Override
    public long getCreationTime() {
        return session.getCreationTime();
    }

    @Override
    public long getLastAccessedTime() {
        return session.getLastAccessedTime();
    }

    @Override
    public void setMaxInactiveInterval(int interval) {
        session.setMaxInactiveInterval(interval);
    }

    @Override
    public int getMaxInactiveInterval() {
        return session.getMaxInactiveInterval();
    }

    @Override
    public Object getAttribute(String name) {
        return session.getAttribute(name);
    }

    @Override
    public Set<String> getAttributeNames() {
        return session.getAttributeNames();
    }

    @Override
    public Object setAttribute(String name, Object value) {
        Assert.notNull(name, "name must not be null");
        if (value != null && isNonPersistent(name)) {
            return session.setAttribute(name, NonPersistentValue.wrap(value));
        } else {
            return session.setAttribute(name, value);
        }
    }

    /**
     * Binds an object to this session only if no value is currently bound
     * under the specified name.
     * @param name the name to which the object is bound; cannot be null
     * @param value the object to be bound if absent
     * @return the existing value associated with the specified name, or
     *         {@code null} if there was no previous value and the new value was bound
     */
    public Object setAttributeIfAbsent(String name, Object value) {
        Assert.notNull(name, "name must not be null");
        if (value != null && isNonPersistent(name)) {
            return session.setAttributeIfAbsent(name, NonPersistentValue.wrap(value));
        } else {
            return session.setAttributeIfAbsent(name, value);
        }
    }

    @Override
    public Object removeAttribute(String name) {
        return session.removeAttribute(name);
    }

    @Override
    public void invalidate(HttpServerExchange exchange) {
        session.invalidate();
        if (exchange != null) {
            sessionManager.clearSession(exchange, session.getId());
        }
    }

    @Override
    public boolean isInvalid() {
        return !session.isValid();
    }

    @Override
    public SessionManager getSessionManager() {
        return sessionManager;
    }

    @Override
    @Nullable
    public String changeSessionId(@Nullable HttpServerExchange exchange, @Nullable SessionConfig config) {
        synchronized (session) {
            if (!session.isValid()) {
                return null;
            }
            String oldId = session.getId();
            String newId = sessionManager.createSessionId();
            String newIdToUse = sessionManager.renewSessionId(oldId, newId);
            if (newIdToUse != null && exchange != null && config != null) {
                config.setSessionId(exchange, newIdToUse);
            }
            return newIdToUse;
        }
    }

    @Override
    @NonNull
    public SessionReference getReference() {
        return new TowSessionReference(sessionManager, session.getId());
    }

    /**
     * Returns the remaining inactive interval for this session.
     * @return the remaining inactive interval in seconds
     */
    public long getRemainingInactiveInterval() {
        return session.getRemainingInactiveInterval();
    }

    /**
     * Checks if an attribute should not be persisted.
     * This is used to prevent Undertow's internal attributes from being
     * saved by Aspectran's session store.
     * @param name the name of the attribute
     * @return true if the attribute should be non-persistent, false otherwise
     */
    private boolean isNonPersistent(@NonNull String name) {
        return name.startsWith("io.undertow.");
    }

    /**
     * A lightweight {@link SessionReference} that holds only the session manager
     * and session ID so that out-of-band access via {@code HttpSession.Accessor}
     * goes through {@link TowSessionManager#getSession} and {@link TowSession#requestDone}.
     */
    private record TowSessionReference(TowSessionManager sessionManager, String id) implements SessionReference {

        @Override
        public String getId() {
            return id;
        }

        @Override
        public SessionManager getSessionManager() {
            return sessionManager;
        }

    }

}
