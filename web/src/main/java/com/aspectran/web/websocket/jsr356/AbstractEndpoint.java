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
package com.aspectran.web.websocket.jsr356;

import com.aspectran.core.activity.InstantActivitySupport;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.service.CoreServiceHolder;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ExceptionUtils;
import com.aspectran.utils.logging.LoggingGroupHelper;
import jakarta.websocket.CloseReason;
import jakarta.websocket.MessageHandler;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketException;
import java.nio.channels.ClosedChannelException;
import java.util.concurrent.TimeoutException;

/**
 * An abstract base class for WebSocket endpoints, providing common lifecycle handling
 * and integration with the Aspectran framework.
 * <p>This class handles {@link OnOpen}, {@link OnClose}, and {@link OnError} events,
 * provides a hook for authorization ({@link #checkAuthorized}), and manages a
 * logging context for endpoint activities.
 *
 * <p>Created: 2025-03-24</p>
 */
public abstract class AbstractEndpoint extends InstantActivitySupport {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private volatile boolean loggingGroupResolved;

    private String groupName;

    public AbstractEndpoint() {
    }

    public AbstractEndpoint(@NonNull String groupName) {
        this.groupName = groupName;
        this.loggingGroupResolved = true;
    }

    /**
     * Handles the opening of a new WebSocket session.
     * @param session the new session
     * @throws IOException if an I/O error occurs during session closing
     */
    @OnOpen
    public void doOnOpen(@NonNull Session session) throws IOException {
        try (LoggingGroupHelper.Scope ignored = scopeLoggingGroup()) {
            if (checkAuthorized(session)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("WebSocket connection established for session {}", session.getId());
                }
                registerMessageHandlers(session);
            } else {
                String reason = "Unauthorized";
                session.close(new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT, reason));
                if (logger.isDebugEnabled()) {
                    logger.debug("WebSocket connection rejected for session {}. Cause: {}", session.getId(), reason);
                }
            }
        }
    }

    /**
     * Checks if the session is authorized to connect. Subclasses can override this
     * method to implement their own authorization logic.
     * @param session the session to check
     * @return {@code true} if the session is authorized, {@code false} otherwise
     */
    protected boolean checkAuthorized(Session session) {
        return true;
    }

    /**
     * Subclasses must implement this method to register the appropriate message
     * handlers for the session.
     * @param session the session to register handlers for
     */
    protected abstract void registerMessageHandlers(Session session);

    /**
     * Handles the closing of a WebSocket session.
     * @param session the closed session
     * @param reason the reason for closing
     */
    @OnClose
    public void doOnClose(@NonNull Session session, CloseReason reason) {
        try (LoggingGroupHelper.Scope ignored = scopeLoggingGroup()) {
            if (logger.isDebugEnabled()) {
                logger.debug("Websocket session {} has been closed. Reason: {}", session.getId(), reason);
            }
            removeSession(session);
        }
    }

    /**
     * Handles any errors that occur during the WebSocket session.
     * @param session the session in which the error occurred
     * @param error the throwable representing the error
     */
    @OnError
    public void doOnError(@NonNull Session session, Throwable error) {
        try (LoggingGroupHelper.Scope ignored = scopeLoggingGroup()) {
            if (!ExceptionUtils.hasCause(error, ClosedChannelException.class, TimeoutException.class,
                    SocketException.class, EOFException.class)) {
                logger.warn("Error in websocket session: {}", session.getId(), error);
            }
            try {
                removeSession(session);
                if (session.isOpen()) {
                    session.close(new CloseReason(CloseReason.CloseCodes.UNEXPECTED_CONDITION, null));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    protected abstract void removeSession(Session session);

    /**
     * Registers a {@link MessageHandler.Whole} on the given session, wrapping each
     * message callback within {@link #scopeLoggingGroup()} so the logging group is
     * applied and restored automatically.
     * @param session the session to register the handler on
     * @param clazz the message type
     * @param handler the whole-message handler
     * @param <T> the message type
     */
    protected <T> void addMessageHandler(
            @NonNull Session session,
            @NonNull Class<T> clazz,
            MessageHandler.@NonNull Whole<T> handler) {
        Assert.notNull(session, "session must not be null");
        Assert.notNull(clazz, "clazz must not be null");
        Assert.notNull(handler, "handler must not be null");
        session.addMessageHandler(clazz, message -> {
            try (LoggingGroupHelper.Scope ignored = scopeLoggingGroup()) {
                handler.onMessage(message);
            }
        });
    }

    /**
     * Registers a {@link MessageHandler.Partial} on the given session, wrapping each
     * message callback within {@link #scopeLoggingGroup()} so the logging group is
     * applied and restored automatically.
     * @param session the session to register the handler on
     * @param clazz the message type
     * @param handler the partial-message handler
     * @param <T> the message type
     */
    protected <T> void addMessageHandler(
            @NonNull Session session,
            @NonNull Class<T> clazz,
            MessageHandler.@NonNull Partial<T> handler) {
        Assert.notNull(session, "session must not be null");
        Assert.notNull(clazz, "clazz must not be null");
        Assert.notNull(handler, "handler must not be null");
        session.addMessageHandler(clazz, (partialMessage, last) -> {
            try (LoggingGroupHelper.Scope ignored = scopeLoggingGroup()) {
                handler.onMessage(partialMessage, last);
            }
        });
    }

    /**
     * Resolves and applies the endpoint's logging group for the current thread,
     * returning a {@link LoggingGroupHelper.Scope} that restores the previous state on close.
     * @return a scope handle for restoring the previous logging group
     */
    protected LoggingGroupHelper.@NonNull Scope scopeLoggingGroup() {
        ensureLoggingGroupResolved();
        return LoggingGroupHelper.scope(groupName);
    }

    protected void setLoggingGroup() {
        ensureLoggingGroupResolved();
        LoggingGroupHelper.set(groupName);
    }

    private void ensureLoggingGroupResolved() {
        if (!loggingGroupResolved) {
            synchronized (this) {
                if (!loggingGroupResolved) {
                    groupName = resolveLoggingGroup();
                    loggingGroupResolved = true;
                }
            }
        }
    }

    @Nullable
    private String resolveLoggingGroup() {
        ActivityContext context = CoreServiceHolder.findActivityContext(getClass());
        if (context != null && context.getName() != null) {
            return context.getName();
        }
        return null;
    }

}
