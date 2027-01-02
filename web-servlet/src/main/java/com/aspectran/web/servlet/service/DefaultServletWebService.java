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
package com.aspectran.web.servlet.service;

import com.aspectran.core.activity.ActivityTerminatedException;
import com.aspectran.core.activity.TransletNotFoundException;
import com.aspectran.core.activity.request.RequestMethodNotAllowedException;
import com.aspectran.core.activity.request.SizeLimitExceededException;
import com.aspectran.core.component.session.MaxSessionsExceededException;
import com.aspectran.core.component.translet.TransletRuleRegistry;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.core.context.rule.type.ResponseType;
import com.aspectran.core.service.CoreService;
import com.aspectran.utils.DurationUtils;
import com.aspectran.utils.ExceptionUtils;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.ToStringBuilder;
import com.aspectran.utils.logging.LoggingGroupHelper;
import com.aspectran.utils.thread.ThreadContextHelper;
import com.aspectran.web.service.WebService;
import com.aspectran.web.servlet.activity.ServletWebActivity;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.util.WebUtils;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.concurrent.atomic.AtomicReference;

import static com.aspectran.core.component.session.MaxSessionsExceededException.MAX_SESSIONS_EXCEEDED;

/**
 * Default implementation of the {@link WebService} interface.
 * <p>This class provides the core functionality for building web applications
 * within a Servlet container. It handles incoming HTTP requests, dispatches them
 * to Aspectran's processing pipeline, and manages web-specific concerns like
 * URI decoding, static resource handling, and asynchronous request processing.
 * </p>
 */
public class DefaultServletWebService extends AbstractServletWebService {

    private static final Logger logger = LoggerFactory.getLogger(DefaultServletWebService.class);

    protected volatile long pauseTimeout = -2L;

    DefaultServletWebService(@NonNull ServletContext servletContext, @Nullable CoreService parentService, boolean derived) {
        super(servletContext, parentService, derived);
    }

    @Override
    public void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (checkPaused(response)) {
            return;
        }

        final String requestUri;
        if (getUriDecoding() != null) {
            requestUri = URLDecoder.decode(request.getRequestURI(), getUriDecoding());
        } else {
            requestUri = request.getRequestURI();
        }

        final String requestName = WebUtils.getRelativePath(getContextPath(), requestUri);
        final MethodType requestMethod = MethodType.resolve(request.getMethod(), MethodType.GET);
        final String effectiveContextPath = determineEffectiveContextPath(request, getContextPath());

        if (logger.isDebugEnabled()) {
            logger.debug(getRequestInfo(request, effectiveContextPath, requestName, requestMethod));
        }

        if (!isRequestAcceptable(requestName)) {
            try {
                if (!getDefaultServletHttpRequestHandler().handleRequest(request, response)) {
                    sendError(response, HttpServletResponse.SC_NOT_FOUND, null);
                }
            } catch (Exception e) {
                logger.error("Error while processing with default servlet", e);
                sendError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, null);
            }
            return;
        }

        ServletWebActivity activity = new ServletWebActivity(this, getContextPath(), effectiveContextPath, request, response);
        activity.setRequestName(requestName);
        activity.setRequestMethod(requestMethod);

        try {
            activity.prepare();
        } catch (TransletNotFoundException e) {
            transletNotFound(activity);
            return;
        } catch (Exception e) {
            sendError(activity, e);
            return;
        }

        ServletWebService.bind(activity, this);

        Long timeout = activity.getTimeout();
        boolean hasTimeout = (timeout != null && timeout > 0L);
        // Streaming endpoints manage their own AsyncContext and timeout via openStream()
        // before the container dispatch returns, so avoid pre-arming a container timer upfront
        boolean declaredStreaming = (activity.getDeclaredResponse() != null &&
                activity.getDeclaredResponse().getResponseType() == ResponseType.STREAM);
        if ((activity.isAsync() || (hasTimeout && !declaredStreaming)) && request.isAsyncSupported()) {
            asyncPerform(activity);
        } else {
            if (hasTimeout && !declaredStreaming && !request.isAsyncSupported()) {
                logger.warn("Async is not supported for this servlet request; " +
                        "ignoring request execution timeout ({} ms) for {}",
                        timeout, activity.getFullRequestName());
            }
            perform(activity);
        }
    }

    private void asyncPerform(@NonNull ServletWebActivity activity) {
        final AsyncContext asyncContext;
        if (activity.getRequest().isAsyncStarted()) {
            asyncContext = activity.getRequest().getAsyncContext();
            if (activity.getTimeout() != null) {
                try {
                    asyncContext.setTimeout(activity.getTimeout());
                } catch (IllegalStateException ex) {
                    logger.warn("Servlet request has been put into asynchronous mode by an external force. " +
                            "Proceeding with the existing AsyncContext instance, " +
                            "but cannot guarantee the correct behavior of JAX-RS AsyncResponse time-out support.");
                }
            }
        } else {
            asyncContext = activity.getRequest().startAsync();
            if (logger.isDebugEnabled()) {
                logger.debug("Async Started {}", asyncContext);
            }
            if (activity.getTimeout() != null) {
                asyncContext.setTimeout(activity.getTimeout());
            }
        }

        final AsyncState asyncState = new AsyncState();
        final String loggingGroup = LoggingGroupHelper.get();

        asyncContext.addListener(new AsyncListener() {
            @Override
            public void onComplete(AsyncEvent asyncEvent) {
                // no-op
            }

            @Override
            public void onTimeout(AsyncEvent asyncEvent) {
                try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope(loggingGroup)) {
                    handleAsyncCallback(activity, asyncState, asyncEvent.getAsyncContext(), "on timeout", () -> {
                        Long timeout = activity.getTimeout();
                        String msg = (timeout != null && timeout > 0L ?
                                "Request execution timed out after " + timeout + " ms" :
                                "Async execution timed out");
                        activity.markTimedOut(msg);
                        logger.warn("{}: {}", msg, activity.getFullRequestName());
                        asyncState.interruptWorker();
                        if (!activity.getResponse().isCommitted()) {
                            sendError(activity.getResponse(), HttpServletResponse.SC_GATEWAY_TIMEOUT, null);
                        }
                    });
                }
            }

            @Override
            public void onError(AsyncEvent asyncEvent) {
                try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope(loggingGroup)) {
                    handleAsyncCallback(activity, asyncState, asyncEvent.getAsyncContext(), "on error", () -> {
                        Throwable t = asyncEvent.getThrowable();
                        if (t != null) {
                            logger.error("Async error occurred while processing request: {}",
                                    activity.getFullRequestName(), t);
                        } else {
                            logger.error("Async error occurred while processing request: {}",
                                    activity.getFullRequestName());
                        }
                        asyncState.interruptWorker();
                        if (!activity.getResponse().isCommitted()) {
                            sendError(activity.getResponse(), HttpServletResponse.SC_INTERNAL_SERVER_ERROR, null);
                        }
                    });
                }
            }

            @Override
            public void onStartAsync(AsyncEvent asyncEvent) {
                // no-op
            }
        });
        asyncContext.start(() -> {
            asyncState.workerThread.set(Thread.currentThread());
            try (LoggingGroupHelper.Scope ignored = LoggingGroupHelper.scope(loggingGroup)) {
                perform(activity, asyncState);
            } finally {
                asyncState.workerThread.set(null);
                Thread.interrupted();
                if (!activity.isStreaming()) {
                    synchronized (asyncState.lock) {
                        asyncState.responseHandled = true;
                        if (!asyncState.callbackActive && !asyncState.completed) {
                            if (completeAsyncContext(asyncContext, null)) {
                                asyncState.completed = true;
                            }
                        }
                    }
                }
            }
        });
    }

    private void handleAsyncCallback(
            @NonNull ServletWebActivity activity,
            @NonNull AsyncState asyncState,
            @NonNull AsyncContext asyncContext,
            @NonNull String context,
            @NonNull Runnable failureHandler) {
        if (activity.isStreaming()) {
            return;
        }
        synchronized (asyncState.lock) {
            // Only the container callback thread may complete AsyncContext while
            // onTimeout/onError is active; prevent the worker thread from racing on complete().
            asyncState.callbackActive = true;
            try {
                if (!asyncState.responseHandled) {
                    asyncState.responseHandled = true;
                    failureHandler.run();
                }
            } finally {
                if (!asyncState.completed && completeAsyncContext(asyncContext, context)) {
                    asyncState.completed = true;
                }
            }
        }
    }

    private boolean completeAsyncContext(@NonNull AsyncContext asyncContext, @Nullable String context) {
        try {
            asyncContext.complete();
            return true;
        } catch (IllegalStateException e) {
            if (logger.isDebugEnabled()) {
                if (context != null) {
                    logger.debug("AsyncContext already completed {}", context, e);
                } else {
                    logger.debug("AsyncContext already completed", e);
                }
            }
            return false;
        }
    }

    private void perform(@NonNull ServletWebActivity activity) {
        perform(activity, null);
    }

    private void perform(@NonNull ServletWebActivity activity, @Nullable AsyncState asyncState) {
        ClassLoader origClassLoader = ThreadContextHelper.overrideClassLoader(getServiceClassLoader());
        try {
            activity.perform();
            if (asyncState != null && !activity.isStreaming()) {
                synchronized (asyncState.lock) {
                    asyncState.responseHandled = true;
                }
            }
        } catch (ActivityTerminatedException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Activity terminated: {}", e.getMessage());
            }
        } catch (Exception e) {
            sendError(activity, e, asyncState);
        } finally {
            ThreadContextHelper.restoreClassLoader(origClassLoader);
        }
    }

    private void transletNotFound(@NonNull ServletWebActivity activity) {
        // Provides for "trailing slash" redirects and serving directory index files
        if (isTrailingSlashRedirect() &&
                activity.getRequestMethod() == MethodType.GET &&
            StringUtils.startsWith(activity.getRequestName(), ActivityContext.NAME_SEPARATOR_CHAR) &&
            !StringUtils.endsWith(activity.getRequestName(), ActivityContext.NAME_SEPARATOR_CHAR)) {
            String requestNameWithTrailingSlash = activity.getRequestName() + ActivityContext.NAME_SEPARATOR_CHAR;
            TransletRuleRegistry transletRuleRegistry = getActivityContext().getTransletRuleRegistry();
            if (transletRuleRegistry.contains(requestNameWithTrailingSlash, activity.getRequestMethod())) {
                String location;
                if (StringUtils.hasLength(activity.getEffectiveContextPath())) {
                    location = activity.getEffectiveContextPath() + requestNameWithTrailingSlash;
                } else {
                    location = requestNameWithTrailingSlash;
                }
                activity.getResponse().setHeader(HttpHeaders.LOCATION, location);
                activity.getResponse().setHeader(HttpHeaders.CONNECTION, "close");
                sendError(activity.getResponse(), HttpServletResponse.SC_MOVED_PERMANENTLY, null);
                return;
            }
        }
        try {
            if (!getDefaultServletHttpRequestHandler().handleRequest(activity.getRequest(), activity.getResponse())) {
                if (logger.isTraceEnabled()) {
                    logger.trace("No translet mapped for {}", activity.getFullRequestName());
                }
                sendError(activity.getResponse(), HttpServletResponse.SC_NOT_FOUND, null);
            }
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            sendError(activity.getResponse(), HttpServletResponse.SC_INTERNAL_SERVER_ERROR, null);
        }
    }

    private void sendError(@NonNull ServletWebActivity activity, Exception e) {
        sendError(activity, e, null);
    }

    private void sendError(@NonNull ServletWebActivity activity, Exception e, @Nullable AsyncState asyncState) {
        if (activity.isTimedOut()) {
            return;
        }
        if (asyncState != null) {
            synchronized (asyncState.lock) {
                if (activity.isTimedOut() || asyncState.responseHandled || asyncState.callbackActive) {
                    return;
                }
                asyncState.responseHandled = true;
                writeErrorResponse(activity, e);
            }
        } else {
            writeErrorResponse(activity, e);
        }
    }

    private void writeErrorResponse(@NonNull ServletWebActivity activity, Exception e) {
        Throwable t;
        if (activity.isExceptionRaised()) {
            t = activity.getRaisedException();
        } else {
            t = e;
        }
        logger.error("Error occurred while processing request: {}", activity.getFullRequestName(), t);
        if (!activity.isStreaming() && !activity.getResponse().isCommitted()) {
            Throwable cause = ExceptionUtils.getRootCause(t);
            if (cause instanceof RequestMethodNotAllowedException) {
                sendError(activity.getResponse(), HttpServletResponse.SC_METHOD_NOT_ALLOWED, null);
            } else if (cause instanceof SizeLimitExceededException) {
                sendError(activity.getResponse(), HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, null);
            } else if (cause instanceof MaxSessionsExceededException) {
                sendError(activity.getResponse(), HttpServletResponse.SC_SERVICE_UNAVAILABLE, MAX_SESSIONS_EXCEEDED);
            } else {
                sendError(activity.getResponse(), HttpServletResponse.SC_INTERNAL_SERVER_ERROR, null);
            }
        }
    }

    private void sendError(@NonNull HttpServletResponse response, int sc, @Nullable String msg) {
        sendError(response, sc, msg, null);
    }

    private void sendError(
            @NonNull HttpServletResponse response,
            int sc,
            @Nullable String msg,
            @Nullable String retryAfter) {
        if (logger.isDebugEnabled()) {
            ToStringBuilder tsb = new ToStringBuilder("Response");
            tsb.append("code", sc);
            tsb.append("message", msg);
            if (retryAfter != null) {
                tsb.append("retryAfter", retryAfter);
            }
            logger.debug(tsb.toString());
        }
        if (retryAfter != null) {
            response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        try {
            if (msg != null) {
                response.sendError(sc, msg);
            } else {
                response.sendError(sc);
            }
        } catch (IOException e) {
            logger.error("Failed to send an error response to the client with status code {}", sc, e);
        }
    }

    @Nullable
    private String determineEffectiveContextPath(@NonNull HttpServletRequest request, String defaultContextPath) {
        if (isProxyAddressForwarding()) {
            String forwardedPath = request.getHeader(HttpHeaders.X_FORWARDED_PATH);
            if (forwardedPath != null) {
                if (forwardedPath.equals("/")) {
                    return StringUtils.EMPTY;
                } else if (forwardedPath.endsWith("/")) {
                    return forwardedPath.substring(0, forwardedPath.length() - 1);
                } else {
                    return forwardedPath;
                }
            }
        }
        return defaultContextPath;
    }

    @NonNull
    private String getRequestInfo(
            @NonNull HttpServletRequest request, String effectiveContextPath,
            String requestName, MethodType requestMethod) {
        StringBuilder sb = new StringBuilder();
        sb.append(requestMethod).append(" ");
        if (StringUtils.hasLength(effectiveContextPath)) {
            sb.append(effectiveContextPath);
        }
        sb.append(requestName).append(" ");
        sb.append(request.getProtocol()).append(" ");
        sb.append(getRemoteAddr(request));
        return sb.toString();
    }

    @NonNull
    private String getRemoteAddr(@NonNull HttpServletRequest request) {
        if (isProxyAddressForwarding()) {
            String forwardedFor = request.getHeader(HttpHeaders.X_FORWARDED_FOR);
            String remoteAddr = WebUtils.parseForwardedFor(forwardedFor);
            if (remoteAddr != null) {
                return remoteAddr;
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null ? remoteAddr : "127.0.0.1");
    }

    /**
     * Checks if the service is currently paused and, if so, sends a 503 Service Unavailable response.
     * @param response the current HTTP servlet response
     * @return true if the service is paused, false otherwise
     */
    private boolean checkPaused(@NonNull HttpServletResponse response) {
        // A value of 0L means the service is active.
        // A value of -1L means the service is paused indefinitely.
        // A value of -2L means the service is not yet started.
        // Any other positive value is the time in milliseconds until the service is paused.
        if (pauseTimeout != 0L) {
            // If the service is not yet started, wait for it to start.
            // This is necessary because a request can come in before the service is fully initialized.
            if (pauseTimeout == -2L) {
                if (logger.isDebugEnabled()) {
                    logger.debug("{} is not yet started, waiting for it to start...", getServiceName());
                }
                while (pauseTimeout == -2L) {
                    try {
                        // Poll every 100ms to see if the state has changed.
                        Thread.sleep(100L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        logger.warn("Interrupted while waiting for service to start", e);
                        sendError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                                "Service is starting. Please try again in a moment.");
                        return true;
                    }
                }
                // If the service has started successfully, pauseTimeout will be 0L.
                // In this case, we can proceed with the request.
                if (pauseTimeout == 0L) {
                    return false;
                }
                // If the service state changes to paused (-1L) during startup,
                // fall through to the next check.
            }

            // Check if the service is paused (indefinitely or temporarily).
            // This check is separate from the one above to handle the race condition where
            // the service is paused while it is starting up.
            if (pauseTimeout == -1L || pauseTimeout >= System.currentTimeMillis()) {
                if (logger.isDebugEnabled()) {
                    logger.debug("{} is paused, so did not respond to requests", getServiceName());
                }
                response.setHeader(HttpHeaders.CONNECTION, "close");
                String msg = "Service is temporarily unavailable. Please try again later.";
                String retryAfter = null;
                if (pauseTimeout > 0L) {
                    long remainingMillis = pauseTimeout - System.currentTimeMillis();
                    if (remainingMillis > 0) {
                        long remainingSeconds = remainingMillis / 1000L;
                        if (remainingSeconds > 0) {
                            retryAfter = String.valueOf(remainingSeconds);
                        }
                        msg = "Service is temporarily unavailable. Please try again in " +
                                DurationUtils.toHumanReadableMillis(remainingMillis) + ".";
                    }
                }
                sendError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, msg, retryAfter);
                return true;
            } else {
                // If a temporary pause has expired, reset the timeout and allow requests.
                pauseTimeout = 0L;
            }
        }
        return false;
    }

    private static final class AsyncState {

        final Object lock = new Object();
        final AtomicReference<Thread> workerThread = new AtomicReference<>();
        boolean responseHandled;
        boolean callbackActive;
        boolean completed;

        void interruptWorker() {
            Thread thread = workerThread.get();
            if (thread != null) {
                thread.interrupt();
            }
        }

    }

}
