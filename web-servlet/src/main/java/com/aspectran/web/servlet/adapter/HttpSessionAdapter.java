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
package com.aspectran.web.servlet.adapter;

import com.aspectran.core.adapter.AbstractSessionAdapter;
import com.aspectran.core.component.bean.scope.SessionScope;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Enumeration;

/**
 * An adapter that wraps an {@link jakarta.servlet.http.HttpServletRequest} to expose
 * session management capabilities via the {@link com.aspectran.core.adapter.SessionAdapter}
 * interface.
 * <p>This class lazily retrieves the underlying {@link jakarta.servlet.http.HttpSession}
 * from the request as needed, providing a bridge between the Servlet API and the Aspectran
 * core. While this adapter holds an {@code HttpServletRequest}, the {@link #getAdaptee()}
 * method returns the underlying {@code HttpSession} for direct access.</p>
 *
 * @since 2011. 3. 13.
 */
public class HttpSessionAdapter extends AbstractSessionAdapter {

    /**
     * Creates a new {@code HttpSessionAdapter}.
     * @param request the native {@link HttpServletRequest} from which the session is obtained
     */
    public HttpSessionAdapter(HttpServletRequest request) {
        super(request);
    }

    /**
     * {@inheritDoc}
     * <p>Returns the underlying {@link HttpSession} if one exists, or {@code null} otherwise.</p>
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAdaptee() {
        return (T)getSession(false);
    }

    /**
     * {@inheritDoc}
     * <p>Returns the underlying {@link HttpSession}, creating it if {@code create} is true.</p>
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAdaptee(boolean create) {
        return (T)getSession(create);
    }

    /**
     * {@inheritDoc}
     * <p>Returns a new {@link HttpSessionScope} instance.</p>
     */
    @Override
    public SessionScope createSessionScope() {
        return new HttpSessionScope();
    }

    @Override
    public String getId() {
        return getId(false);
    }

    @Override
    public String getId(boolean create) {
        HttpSession session = getSession(create);
        return (session != null ? session.getId() : null);
    }

    @Override
    public long getCreationTime() {
        HttpSession session = getSession(false);
        return (session != null ? session.getCreationTime() : 0L);
    }

    @Override
    public long getLastAccessedTime() {
        HttpSession session = getSession(false);
        return (session != null ? session.getLastAccessedTime() : 0L);
    }

    @Override
    public int getMaxInactiveInterval() {
        HttpSession session = getSession(false);
        return (session != null ? session.getMaxInactiveInterval() : 0);
    }

    @Override
    public void setMaxInactiveInterval(int interval) {
        HttpSession session = getSession(true);
        if (session != null) {
            session.setMaxInactiveInterval(interval);
        }
    }

    /**
     * {@inheritDoc}
     * <p>Does not create a session if one does not exist.</p>
     */
    @Override
    public Enumeration<String> getAttributeNames() {
        HttpSession session = getSession(false);
        return (session != null ? session.getAttributeNames() : null);
    }

    /**
     * {@inheritDoc}
     * <p>Does not create a session if one does not exist.</p>
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String name) {
        HttpSession session = getSession(false);
        return (session != null ? (T)session.getAttribute(name) : null);
    }

    /**
     * {@inheritDoc}
     * <p>Creates a session if one does not exist and the value is not null.</p>
     */
    @Override
    public void setAttribute(String name, Object value) {
        if (value != null) {
            HttpSession session = getSession(true);
            if (session != null) {
                session.setAttribute(name, value);
            }
        } else {
            HttpSession session = getSession(false);
            if (session != null) {
                session.removeAttribute(name);
            }
        }
    }

    @Override
    public void removeAttribute(String name) {
        HttpSession session = getSession(false);
        if (session != null) {
            session.removeAttribute(name);
        }
    }

    /**
     * {@inheritDoc}
     * <p>Does not create a session if one does not exist.</p>
     */
    @Override
    public void invalidate() {
        HttpSession session = getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }

    /**
     * {@inheritDoc}
     * <p>A session is considered valid if it exists.</p>
     */
    @Override
    public boolean isValid() {
        return (getSession(false) != null);
    }

    @Override
    public boolean isNew() {
        HttpSession session = getSession(false);
        return (session == null || session.isNew());
    }

    @Override
    public String changeSessionId() {
        HttpServletRequest request = super.getAdaptee();
        if (request != null) {
            return request.changeSessionId();
        }
        return null;
    }

    /**
     * Gets the underlying {@link HttpSession}, creating it if necessary.
     * @param create {@code true} to create a new session if one does not exist
     * @return the session, or {@code null} if {@code create} is false and no session exists
     */
    public HttpSession getSession(boolean create) {
        HttpServletRequest request = super.getAdaptee();
        return (request != null ? request.getSession(create) : null);
    }

}
