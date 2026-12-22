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

import com.aspectran.utils.ToStringBuilder;
import com.aspectran.utils.concurrent.AutoLock;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * A concrete implementation of the {@link Session} interface.
 *
 * <p>This class manages the actual state and lifecycle logic for an individual
 * session. It holds {@link SessionData}, tracks request counts, handles
 * inactivity timers, and coordinates with the {@link SessionManager} for
 * persistence and event notification. It is designed to be thread-safe
 * through internal locking mechanisms.</p>
 *
 * <p>Created: 2017. 6. 12.</p>
 */
public class ManagedSession implements Session {

    private static final Logger logger = LoggerFactory.getLogger(ManagedSession.class);

    private final AutoLock autoLock = new AutoLock();

    private final AbstractSessionManager sessionManager;

    private final SessionInactivityTimer inactivityTimer;

    private SessionData sessionData;

    private boolean newSession;

    private boolean justLoaded;

    private boolean resident;

    private boolean deletedInStore = true;

    private int requests;

    private State state = State.VALID;

    /**
     * Represents the lifecycle state of the session.
     */
    private enum State {
        VALID,
        INVALID,
        INVALIDATING
    }

    private Session.DestroyedReason destroyedReason;

    /**
     * Instantiates a new Managed session.
     * @param sessionManager the session manager
     * @param sessionData the session data
     * @param newSession true if the session is new
     */
    protected ManagedSession(AbstractSessionManager sessionManager,
                             @NonNull SessionData sessionData, boolean newSession) {
        this.sessionManager = sessionManager;
        this.inactivityTimer = new SessionInactivityTimer(sessionManager, this);
        this.sessionData = sessionData;
        this.newSession = newSession;
        if (newSession) {
            // new sessions will skip access() call
            this.sessionData.setDirty(true);
            this.requests = 1;
            reduceInactiveInterval();
        } else {
            this.justLoaded = true;
        }
    }

    /**
     * Returns the session manager that owns this session.
     * @return the session manager
     */
    public SessionManager getSessionManager() {
        return sessionManager;
    }

    /**
     * Returns the underlying session data object.
     * @return the session data
     */
    protected SessionData getSessionData() {
        return sessionData;
    }

    /**
     * Sets the underlying session data object.
     * @param sessionData the new session data
     */
    protected void setSessionData(SessionData sessionData) {
        this.sessionData = sessionData;
    }

    @Override
    public String getId() {
        try (AutoLock ignored = autoLock.lock()) {
            return sessionData.getId();
        }
    }

    @Override
    public <T> T getAttribute(String name) {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForRead();
            return NonPersistentValue.unwrap(sessionData.getAttribute(name));
        }
    }

    @Override
    public Set<String> getAttributeNames() {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForRead();
            return sessionData.getKeys();
        }
    }

    @Override
    public Object setAttribute(String name, Object value) {
        try (AutoLock ignored = autoLock.lock()) {
            // if session is not valid, don't accept the set
            checkValidForWrite();
            Object old = sessionData.setAttribute(name, value);
            if (value == null && old == null) {
                return null; // if same as remove attribute but attribute was already removed, no change
            }
            Object newValue = NonPersistentValue.unwrap(value);
            Object oldValue = NonPersistentValue.unwrap(old);
            onSessionAttributeUpdate(name, oldValue, newValue);
            return oldValue;
        }
    }

    @Override
    public Object setAttributeIfAbsent(String name, Object value) {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForWrite();
            Object existing = NonPersistentValue.unwrap(sessionData.getAttribute(name));
            if (existing != null) {
                return existing;
            }
            if (value == null) {
                return null;
            }
            Object old = sessionData.setAttribute(name, value);
            Object newValue = NonPersistentValue.unwrap(value);
            Object oldValue = NonPersistentValue.unwrap(old);
            onSessionAttributeUpdate(name, oldValue, newValue);
            return null;
        }
    }

    @Override
    public Object removeAttribute(String name) {
        return setAttribute(name, null);
    }

    @Override
    public long getCreationTime() {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForRead();
            return sessionData.getCreated();
        }
    }

    @Override
    public long getLastAccessedTime() {
        try (AutoLock ignored = autoLock.lock()) {
            return sessionData.getLastAccessed();
        }
    }

    @Override
    public int getMaxInactiveInterval() {
        try (AutoLock ignored = autoLock.lock()) {
            if (sessionData.getInactiveInterval() > 0L) {
                return (int)TimeUnit.MILLISECONDS.toSeconds(sessionData.getInactiveInterval());
            } else {
                return -1;
            }
        }
    }

    @Override
    public void setMaxInactiveInterval(int inactiveIntervalSecs) {
        try (AutoLock ignored = autoLock.lock()) {
            // Promote new sessions to normal sessions immediately when the inactive interval is explicitly configured
            boolean resided = sessionData.restoreInactiveInterval();

            long inactiveInterval = Math.max(TimeUnit.SECONDS.toMillis(inactiveIntervalSecs), -1L);
            sessionData.setInactiveInterval(inactiveInterval);
            sessionData.calcAndSetExpiry(System.currentTimeMillis());
            sessionData.setDirty(true);

            if (resided) {
                sessionManager.onSessionResided(this);
            }
            if (logger.isDebugEnabled()) {
                if (inactiveIntervalSecs <= 0) {
                    logger.debug("Session {} is now immortal (maxInactiveInterval={})",
                            sessionData.getId(), inactiveIntervalSecs);
                } else {
                    logger.debug("Session {} maxInactiveInterval={}", sessionData.getId(), inactiveIntervalSecs);
                }
            }
        }
    }

    @Override
    public long getRemainingInactiveInterval() {
        try (AutoLock ignored = autoLock.lock()) {
            if (sessionData.getInactiveInterval() <= 0L) {
                return -1L;
            }
            long remaining = sessionData.getExpiry() - System.currentTimeMillis();
            return (remaining > 0 ? remaining : 0L);
        }
    }

    /**
     * Reduces the inactive interval for this session, typically for new sessions.
     */
    private void reduceInactiveInterval() {
        int maxIdleSecs = sessionManager.getMaxIdleSecsForNew();
        if (maxIdleSecs > 0) {
            long inactiveInterval = TimeUnit.SECONDS.toMillis(maxIdleSecs);
            sessionData.reduceInactiveInterval(inactiveInterval);
        }
    }

    /**
     * Returns the eviction idle seconds for this session, considering if it's a new session.
     * @return the eviction idle seconds
     */
    protected int getEvictionIdleSecs() {
        if (sessionData.getExtraInactiveInterval() > 0) {
            return sessionManager.getSessionCache().getEvictionIdleSecsForNew();
        } else {
            return sessionManager.getSessionCache().getEvictionIdleSecs();
        }
    }

    @Override
    public boolean isNew() {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForRead();
            return newSession;
        }
    }

    /**
     * Checks if the session is currently resident in the in-memory cache.
     * @return true if resident, false otherwise
     */
    protected boolean isResident() {
        return resident;
    }

    /**
     * Sets whether the session is resident in the in-memory cache.
     * If set to false, the inactivity timer is destroyed.
     * @param resident true if resident, false otherwise
     */
    protected void setResident(boolean resident) {
        this.resident = resident;
        if (!resident) {
            inactivityTimer.destroy();
        }
    }

    /**
     * Returns whether the session was successfully deleted from the persistent store.
     * @return true if deleted from the store, false otherwise
     */
    protected boolean isDeletedInStore() {
        return deletedInStore;
    }

    /**
     * Sets whether the session was successfully deleted from the persistent store.
     * @param deletedInStore true if deleted from the store, false otherwise
     */
    protected void setDeletedInStore(boolean deletedInStore) {
        this.deletedInStore = deletedInStore;
    }

    @Override
    public boolean isTempResident() {
        try (AutoLock ignored = autoLock.lock()) {
            return (sessionData.getExtraInactiveInterval() > 0L);
        }
    }

    /**
     * Returns the current number of requests that are active in the Session.
     * @return the number of active requests for this session
     */
    public long getRequests() {
        try (AutoLock ignored = autoLock.lock()) {
            return requests;
        }
    }

    @Override
    public boolean isValid() {
        try (AutoLock ignored = autoLock.lock()) {
            return (state == State.VALID);
        }
    }

    @Override
    public boolean access() {
        try (AutoLock ignored = autoLock.lock()) {
            if (state != State.VALID) {
                return false;
            }

            if (requests == 0 && !justLoaded) {
                // if in clustering mode, session data will be updated
                sessionManager.refreshSession(this);
            }

            newSession = false;
            justLoaded = false;

            // new sessions will have full inactivity interval upon second access
            if (sessionData.restoreInactiveInterval()) {
                sessionData.setDirty(true);
                sessionManager.onSessionResided(this);
            }

            long now = System.currentTimeMillis();
            sessionData.setAccessed(now);
            sessionData.calcAndSetExpiry(now);
            if (isExpiredAt(now)) {
                invalidate();
                return false;
            }

            requests++;

            // temporarily stop the idle timer
            if (logger.isDebugEnabled()) {
                logger.debug("Session {} in use, stopping timer, active requests={}", getId(), requests);
            }
            inactivityTimer.cancel();

            return true;
        }
    }

    @Override
    public void complete() {
        try (AutoLock ignored = autoLock.lock()) {
            requests--;

            if (requests < 0) {
                int temp = requests;
                requests = 0;
                throw new IllegalStateException("Incomplete session transaction; requests=" + temp);
            }

            if (logger.isDebugEnabled()) {
                logger.debug("Session {} complete, active requests={}", getId(), requests);
            }

            // start the inactivity timer if necessary
            if (requests == 0) {
                // update the expiry time to take account of the time all requests spent inside of the session
                long now = System.currentTimeMillis();
                sessionData.calcAndSetExpiry(now);
                sessionData.setLastAccessed(sessionData.getAccessed());
                sessionManager.releaseSession(this);
                inactivityTimer.schedule(calculateInactivityTimeout(now));
            }
        }
    }

    /**
     * Calculates the timeout for the inactivity timer.
     * The timeout is the lesser of the time remaining until the session expires
     * and any configured idle eviction time.
     * @param now the current time in milliseconds
     * @return the calculated inactivity timeout in milliseconds
     */
    protected long calculateInactivityTimeout(long now) {
        long result;
        try (AutoLock ignored = autoLock.lock()) {
            long remaining = sessionData.getExpiry() - now;
            long inactiveInterval = sessionData.getInactiveInterval();
            int evictionIdleSecs = getEvictionIdleSecs();
            if (inactiveInterval <= 0L) {
                // sessions are immortal, they never expire
                if (evictionIdleSecs < SessionCache.EVICT_ON_INACTIVITY) {
                    // we do not want to evict inactive sessions
                    result = -1L;
                    if (logger.isTraceEnabled()) {
                        logger.trace("Session id={} is immortal && no inactivity eviction", getId());
                    }
                } else {
                    // sessions are immortal but we want to evict after inactivity
                    result = TimeUnit.SECONDS.toMillis(evictionIdleSecs);
                    if (logger.isTraceEnabled()) {
                        logger.trace("Session {} is immortal; evict after {} second(s) inactivity",
                                getId(), evictionIdleSecs);
                    }
                }
            } else {
                // sessions are not immortal
                if (evictionIdleSecs == SessionCache.NEVER_EVICT) {
                    // timeout is the time remaining until its expiry
                    result = Math.max(remaining, 0L);
                    if (logger.isTraceEnabled()) {
                        logger.trace("Session id={} no eviction", getId());
                    }
                } else if (evictionIdleSecs == SessionCache.EVICT_ON_SESSION_EXIT) {
                    // session will not remain in the cache, so no timeout
                    result = -1L;
                    if (logger.isTraceEnabled()) {
                        logger.trace("Session id={} evict on exit", getId());
                    }
                } else {
                    // want to evict on idle: timer is the lesser of the session's
                    // expiration remaining and the time to evict
                    if (remaining > 0L) {
                        result = Math.min(inactiveInterval, TimeUnit.SECONDS.toMillis(evictionIdleSecs));
                    } else {
                        result = 0L;
                    }
                    if (logger.isTraceEnabled()) {
                        logger.trace("Session id={} timer set to lesser of maxIdleSeconds={} and evictionIdleSeconds={}",
                                getId(), TimeUnit.MILLISECONDS.toSeconds(inactiveInterval), evictionIdleSecs);
                    }
                }
            }
        }
        return result;
    }

    @Override
    public void invalidate() {
        boolean result = beginInvalidate();
        // if the session was not already invalid, or in process of being
        // invalidated, do invalidate
        if (result) {
            try {
                try {
                    // do the invalidation
                    try (AutoLock ignored = autoLock.lock()) {
                        if (getDestroyedReason() == null) {
                            setDestroyedReason(DestroyedReason.INVALIDATED);
                        }
                        sessionManager.onSessionDestroyed(this);
                    }
                } catch (Exception e) {
                    logger.warn("Error during Session destroy listener", e);
                } finally {
                    // call the attribute removed listeners and finally mark it as invalid
                    finishInvalidate();
                    sessionManager.removeSession(sessionData.getId(), false);
                }
            } catch (Exception e) {
                logger.warn("Unable to invalidate session {}", this, e);
            }
        }
    }

    /**
     * Begins the invalidation process for the session.
     * @return true if the session moved to the INVALIDATING state, false otherwise
     */
    protected boolean beginInvalidate() {
        boolean result = false;
        try (AutoLock ignored = autoLock.lock()) {
            switch (state) {
                case INVALID:
                    // spec does not allow invalidation of already invalid session
                    throw new IllegalStateException();
                case INVALIDATING:
                    if (logger.isDebugEnabled()) {
                        logger.debug("Session {} already being invalidated", sessionData.getId());
                    }
                    break;
                case VALID:
                    // only first change from valid to invalidating should be actionable
                    state = State.INVALIDATING;
                    result = true;
                    break;
                default:
                    throw new IllegalStateException();
            }
        }
        return result;
    }

    /**
     * Finishes the invalidation process by removing all attributes and marking the session as invalid.
     */
    protected void finishInvalidate() {
        try (AutoLock ignored = autoLock.lock()) {
            try {
                if (state == State.VALID || state == State.INVALIDATING) {
                    if (logger.isTraceEnabled()) {
                        logger.trace("Invalidate session id={}", sessionData.getId());
                    }
                    Set<String> keys;
                    do {
                        keys = sessionData.getKeys();
                        for (String key : keys) {
                            Object old = sessionData.setAttribute(key, null);
                            if (old != null) {
                                onSessionAttributeUpdate(key, old, null);
                            }
                        }
                    } while (!keys.isEmpty());
                }
            } finally {
                // mark as invalid
                state = State.INVALID;
                sessionManager.getStatistics().sessionExpired();
                sessionManager.recordSessionTime(this);
            }
        }
    }

    @Override
    public DestroyedReason getDestroyedReason() {
        return destroyedReason;
    }

    /**
     * Sets the reason why the session was destroyed.
     * @param destroyedReason the reason for destruction
     */
    protected void setDestroyedReason(DestroyedReason destroyedReason) {
        this.destroyedReason = destroyedReason;
    }

    /**
     * Checks if the session has expired at the given time.
     * @param time the time in milliseconds since the epoch
     * @return true if expired, false otherwise
     */
    protected boolean isExpiredAt(long time) {
        try (AutoLock ignored = autoLock.lock()) {
            checkValidForRead();
            return sessionData.isExpiredAt(time);
        }
    }

    /**
     * Checks if the session has been idle for longer than the specified duration.
     * @param sec the duration in seconds
     * @return true if the session has been idle longer than the interval, false otherwise
     */
    protected boolean isIdleLongerThan(int sec) {
        long now = System.currentTimeMillis();
        try (AutoLock ignored = autoLock.lock()) {
            return ((sessionData.getAccessed() + TimeUnit.SECONDS.toMillis(sec)) <= now);
        }
    }

    /**
     * Calls binding and attribute listeners when a session attribute is added, updated, or removed.
     * @param name the name of the attribute
     * @param oldValue the previous value of the attribute
     * @param newValue the new value of the attribute
     */
    protected void onSessionAttributeUpdate(String name, Object oldValue, Object newValue) {
        if (newValue == null || !newValue.equals(oldValue)) {
            if (oldValue != null) {
                unbindValue(name, oldValue);
            }
            if (newValue != null) {
                bindValue(name, newValue);
            }
        }
        sessionManager.onSessionAttributeUpdate(this, name, oldValue, newValue);
    }

    /**
     * Calls {@link SessionBindingListener#valueUnbound} if the attribute value
     * implements {@link SessionBindingListener}.
     * @param name the name of the attribute
     * @param value the attribute value being unbound
     */
    protected void unbindValue(String name, Object value) {
        if (value instanceof SessionBindingListener listener) {
            listener.valueUnbound(this, name, value);
        }
    }

    /**
     * Calls {@link SessionBindingListener#valueBound} if the attribute value
     * implements {@link SessionBindingListener}.
     * @param name the name of the attribute
     * @param value the attribute value being bound
     */
    protected void bindValue(String name, Object value) {
        if (value instanceof SessionBindingListener listener) {
            listener.valueBound(this, name, value);
        }
    }

    /**
     * Checks if the session is in a valid state for modification.
     * @throws IllegalStateException if the session is invalid or not resident in the cache
     */
    protected void checkValidForWrite() {
        if (state == State.INVALID) {
            throw new IllegalStateException("Not valid for write; session " + this);
        }
        if (state == State.INVALIDATING) {
            return;  // in the process of being invalidated, listeners may try to remove attributes
        }
        if (!isResident()) {
            throw new IllegalStateException("Not valid for write; session " + this);
        }
    }

    /**
     * Checks if the session is in a valid state for reading.
     * @throws IllegalStateException if the session is invalid or not resident in the cache
     */
    protected void checkValidForRead() {
        if (state == State.INVALID) {
            throw new IllegalStateException("Invalid for read; session " + this);
        }
        if (state == State.INVALIDATING) {
            return;
        }
        if (!isResident()) {
            throw new IllegalStateException("Invalid for read; session id=" + sessionData.getId() + " not resident");
        }
    }

    @Override
    public <T> T read(Function<Session, T> action) {
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
        try (AutoLock ignored = autoLock.lock()) {
            if (state != State.VALID || isExpiredAt(System.currentTimeMillis())) {
                return null;
            }
            return action.apply(this);
        }
    }

    @Override
    public SessionSnapshot getSnapshot() {
        try (AutoLock ignored = autoLock.lock()) {
            if (state != State.VALID || isExpiredAt(System.currentTimeMillis())) {
                return null;
            }
            long remaining = sessionData.getExpiry() - System.currentTimeMillis();
            if (sessionData.getInactiveInterval() <= 0L) {
                remaining = -1L;
            } else if (remaining < 0L) {
                remaining = 0L;
            }
            boolean tempResident = (sessionData.getExtraInactiveInterval() > 0L);
            return new SessionSnapshot(
                    sessionData.getId(),
                    sessionData.getCreated(),
                    sessionData.getLastAccessed(),
                    getMaxInactiveInterval(),
                    remaining,
                    newSession,
                    tempResident,
                    sessionData.getAllAttributes()
            );
        }
    }

    /**
     * Acquires the lock on the session.
     * @return the lock
     */
    protected AutoLock lock() {
        return autoLock.lock();
    }

    /**
     * Attempts to acquire the lock on the session without waiting.
     * <p>This is intended for operations that visit many sessions, such as
     * iterating over all active sessions, where blocking on the lock of a busy
     * session could cause a lock-order inversion with threads that already hold
     * a session lock (e.g. while invalidating a session and notifying listeners).</p>
     * @return the lock if it was acquired, or {@code null} if the lock is held by another thread
     */
    protected AutoLock tryLock() {
        return autoLock.tryLock();
    }

    @Override
    public String toString() {
        try (AutoLock ignored = autoLock.lock()) {
            ToStringBuilder tsb = new ToStringBuilder();
            tsb.append("id", sessionData.getId());
            tsb.append("state", state);
            tsb.append("requests", requests);
            tsb.appendForce("resident", resident);
            return tsb.toString();
        }
    }

}
