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
package com.aspectran.core.component.session;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;

/**
 * Acts as a delegate for session management on a per-request basis.
 * It provides a simplified interface for accessing and manipulating the session
 * associated with the current activity.
 *
 * <p>Created: 2017. 9. 10.</p>
 */
public class SessionAgent {

    private final SessionManager sessionManager;

    private volatile String sessionId;

    /**
     * Instantiates a new SessionAgent.
     * @param sessionManager the session manager
     */
    public SessionAgent(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    /**
     * Returns the unique identifier assigned to this session.
     * @return the session id, or {@code null} if no session exists
     */
    public String getId() {
        return getId(false);
    }

    /**
     * Returns the unique identifier assigned to this session.
     * @param create {@code true} to create a new session if one does not exist;
     *               {@code false} to return {@code null} if there is no current session
     * @return the session ID, or {@code null} if {@code create} is false and no session exists
     */
    public String getId(boolean create) {
        Session session = getSession(create);
        return (session != null ? session.getId() : null);
    }

    /**
     * Returns the time when this session was created, measured in milliseconds
     * since midnight January 1, 1970 GMT.
     * @return the session creation time, or {@code 0L} if no session exists
     */
    public long getCreationTime() {
        Session session = getSession(false);
        return (session != null ? session.getCreationTime() : 0L);
    }

    /**
     * Returns the last time the client sent a request associated with this session,
     * as the number of milliseconds since midnight January 1, 1970 GMT.
     * @return the last accessed time, or {@code 0L} if no session exists
     */
    public long getLastAccessedTime() {
        Session session = getSession(false);
        return (session != null ? session.getLastAccessedTime() : 0L);
    }

    /**
     * Returns the maximum time interval, in seconds, that the session will be kept open
     * between client accesses.
     * @return the maximum inactive interval, or {@code 0} if no session exists
     */
    public int getMaxInactiveInterval() {
        Session session = getSession(false);
        return (session != null ? session.getMaxInactiveInterval() : 0);
    }

    /**
     * Specifies the time, in seconds, between client requests before the session
     * will be invalidated.
     * @param secs the maximum inactive interval in seconds
     */
    public void setMaxInactiveInterval(int secs) {
        getSession(true).setMaxInactiveInterval(secs);
    }

    /**
     * Returns an {@link Enumeration} of {@link String} objects containing the names of all the
     * objects bound to this session.
     * @return an enumeration of attribute names
     */
    public Enumeration<String> getAttributeNames() {
        Session session = getSession(false);
        if (session == null) {
            return Collections.emptyEnumeration();
        }
        return Collections.enumeration(session.getAttributeNames());
    }

    /**
     * Returns a {@link Set} of {@link String} objects containing the names of all the
     * objects bound to this session.
     * @return a set of attribute names
     */
    public Set<String> getAttributeNameSet() {
        Session session = getSession(false);
        if (session == null) {
            return Collections.emptySet();
        }
        return session.getAttributeNames();
    }

    /**
     * Returns whether an attribute with the specified name exists in this session.
     * @param name the name of the attribute to check
     * @return {@code true} if the attribute exists; {@code false} otherwise
     */
    public boolean containsAttribute(String name) {
        return (getAttribute(name) != null);
    }

    /**
     * Returns the object bound with the specified name in this session, or
     * {@code null} if no object is bound under the name.
     * @param <T> the type of the attribute
     * @param name a string specifying the name of the object
     * @return the object with the specified name
     */
    public <T> T getAttribute(String name) {
        Session session = getSession(false);
        if (session == null) {
            return null;
        }
        return session.getAttribute(name);
    }

    /**
     * Binds an object to this session, using the name specified.
     * @param name the name to which the object is bound
     * @param value the object to be bound
     */
    public void setAttribute(String name, Object value) {
        getSession(true).setAttribute(name, value);
    }

    /**
     * Binds an object to this session only if no value is currently bound
     * under the specified name.
     * @param name the name to which the object is bound
     * @param value the object to be bound if absent
     * @return the existing value associated with the specified name, or
     *         {@code null} if there was no previous value and the new value was bound
     */
    public Object setAttributeIfAbsent(String name, Object value) {
        return getSession(true).setAttributeIfAbsent(name, value);
    }

    /**
     * Removes the object bound with the specified name from this session.
     * @param name the name of the object to remove from this session
     */
    public void removeAttribute(String name) {
        Session session = getSession(false);
        if (session != null) {
            session.removeAttribute(name);
        }
    }

    /**
     * Removes all objects bound to this session.
     */
    public void clear() {
        Session session = getSession(false);
        if (session != null) {
            for (String name : session.getAttributeNames()) {
                session.removeAttribute(name);
            }
        }
    }

    /**
     * Returns the current session associated with this request, or if the
     * request does not have a session, creates one.
     * @param create {@code true} to create a new session for this request if necessary;
     *               {@code false} to return {@code null} if there's no current session
     * @return the session associated with this request or {@code null} if {@code create} is
     *         {@code false} and the request has no valid session
     */
    public Session getSession(boolean create) {
        String id = this.sessionId;
        if (id == null) {
            if (!create) {
                return null;
            }
            synchronized (this) {
                if (this.sessionId == null) {
                    return createSession();
                }
                id = this.sessionId;
            }
        }
        Session session = sessionManager.getSession(id);
        if (session == null && create) {
            synchronized (this) {
                session = (this.sessionId != null ? sessionManager.getSession(this.sessionId) : null);
                if (session == null) {
                    session = createSession();
                }
            }
        }
        return session;
    }

    /**
     * Creates a new session.
     * @return the new session
     */
    private Session createSession() {
        String id = sessionManager.createSessionId();
        Session session = sessionManager.createSession(id);
        this.sessionId = id;
        return session;
    }

    /**
     * Invalidates this session then unbinds any objects bound to it.
     */
    public void invalidate() {
        Session session = getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }

    /**
     * Checks whether the session is still valid.
     * @return {@code true} if the session is valid, {@code false} otherwise
     */
    public boolean isValid() {
        Session session = getSession(false);
        return (session != null && session.isValid());
    }

    /**
     * Returns {@code true} if the client does not yet know about the session
     * or if the client chooses not to join the session.
     * @return {@code true} if the session is new, {@code false} otherwise
     */
    public boolean isNew() {
        Session session = getSession(false);
        return (session == null || session.isNew());
    }

    /**
     * Returns the remaining time until this session becomes inactive.
     * @return the remaining time in milliseconds
     */
    public long getRemainingInactiveInterval() {
        Session session = getSession(false);
        return (session != null ? session.getRemainingInactiveInterval() : -1L);
    }

    /**
     * Changes the current session ID to a new one and returns the new session ID.
     * @return the new session ID, or {@code null} if the session is invalid
     */
    public String changeSessionId() {
        Session session = getSession(false);
        if (session != null) {
            String newSessionId = sessionManager.createSessionId();
            sessionId = sessionManager.renewSessionId(session.getId(), newSessionId);
            return sessionId;
        }
        return null;
    }

    /**
     * Called when a session is first accessed by an {@code Activity}.
     */
    public void access() {
        Session session = getSession(false);
        if (session != null) {
            session.access();
        }
    }

    /**
     * Called when a session is last accessed by an {@code Activity}.
     */
    public void complete() {
        Session session = getSession(false);
        if (session != null) {
            session.complete();
        }
    }

}
