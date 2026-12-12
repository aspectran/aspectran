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

import com.aspectran.core.activity.ActivityTerminatedException;
import com.aspectran.core.activity.TransletNotFoundException;
import com.aspectran.core.activity.request.RequestMethodNotAllowedException;
import com.aspectran.core.activity.request.SizeLimitExceededException;
import com.aspectran.core.component.session.MaxSessionsExceededException;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.core.service.CoreService;
import com.aspectran.undertow.activity.TowActivity;
import com.aspectran.utils.DurationUtils;
import com.aspectran.utils.ExceptionUtils;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.ToStringBuilder;
import com.aspectran.utils.thread.ThreadContextHelper;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.HttpStatus;
import com.aspectran.web.support.util.WebUtils;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.SameThreadExecutor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xnio.IoUtils;
import org.xnio.XnioExecutor;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.aspectran.core.component.session.MaxSessionsExceededException.MAX_SESSIONS_EXCEEDED;

/**
 * Default implementation of the {@link TowService} interface.
 * <p>This class provides the core functionality for building web applications
 * on Undertow. It handles incoming {@link HttpServerExchange} requests,
 * dispatches them to Aspectran's processing pipeline, and manages web-specific
 * concerns like URI decoding and request filtering.</p>
 */
public class DefaultTowService extends AbstractTowService {

    private static final Logger logger = LoggerFactory.getLogger(DefaultTowService.class);

    protected volatile long pauseTimeout = -2L;

    /**
     * Instantiates a new DefaultTowService.
     * @param parentService the parent core service
     * @param derived whether this service is derived from a parent
     */
    DefaultTowService(CoreService parentService, boolean derived) {
        super(parentService, derived);
    }

    /**
     * Handles an incoming {@link HttpServerExchange}.
     * <p>This is the main entry point for all web requests. It creates and executes a
     * {@link TowActivity} to process the request, handling various outcomes such as
     * translet not found, exceptions, and successful completion.</p>
     * @param exchange the HTTP request/response exchange
     * @return true if the request was handled by an Aspectran translet; false otherwise
     * @throws IOException if an I/O error occurs
     */
    @Override
    public boolean service(@NonNull HttpServerExchange exchange) throws IOException {
        if (checkPaused(exchange)) {
            return false;
        }

        final String requestName;
        if (getUriDecoding() != null) {
            requestName = URLDecoder.decode(exchange.getRequestURI(), getUriDecoding());
        } else {
            requestName = exchange.getRequestURI();
        }
        final MethodType requestMethod = MethodType.resolve(exchange.getRequestMethod().toString(), MethodType.GET);
        final String effectiveContextPath = determineEffectiveContextPath(exchange, exchange.getResolvedPath());

        if (logger.isDebugEnabled()) {
            logger.debug(getRequestInfo(exchange, effectiveContextPath, requestName, requestMethod));
        }

        if (!isRequestAcceptable(requestName)) {
            sendError(exchange, HttpStatus.NOT_FOUND, null);
            return false;
        }

        TowActivity activity = new TowActivity(this, exchange, effectiveContextPath);
        activity.setRequestName(requestName);
        activity.setRequestMethod(requestMethod);
        try {
            activity.prepare();
        } catch (TransletNotFoundException e) {
            transletNotFound(activity);
            return false;
        } catch (Exception e) {
            sendError(activity, e);
            return false;
        }
        Long timeout = activity.getTimeout();
        if (timeout != null && timeout > 0L) {
            exchange.dispatch(SameThreadExecutor.INSTANCE, () -> performWithTimeout(activity, timeout));
        } else {
            perform(activity);
        }
        return true;
    }

    /**
     * Executes the main processing logic of the activity and handles any exceptions.
     * @param activity the prepared {@link TowActivity} to perform
     */
    private void perform(TowActivity activity) {
        ClassLoader origClassLoader = ThreadContextHelper.overrideClassLoader(getServiceClassLoader());
        try {
            activity.perform();
        } catch (ActivityTerminatedException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Activity terminated: {}", e.getMessage());
            }
        } catch (Exception e) {
            sendError(activity, e);
        } finally {
            ThreadContextHelper.restoreClassLoader(origClassLoader);
        }
    }

    private void performWithTimeout(@NonNull TowActivity activity, long timeout) {
        HttpServerExchange exchange = activity.getExchange();
        Thread workerThread = (!exchange.isInIoThread() ? Thread.currentThread() : null);
        AtomicBoolean timedOut = new AtomicBoolean(false);
        XnioExecutor.Key timeoutKey = exchange.getIoThread().executeAfter(
                () -> handleExecutionTimeout(activity, workerThread, timedOut),
                timeout,
                TimeUnit.MILLISECONDS);

        ClassLoader origClassLoader = ThreadContextHelper.overrideClassLoader(getServiceClassLoader());
        try {
            activity.perform();
        } catch (ActivityTerminatedException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Activity terminated: {}", e.getMessage());
            }
        } catch (Exception e) {
            if (!timedOut.get()) {
                sendError(activity, e);
            } else if (logger.isDebugEnabled()) {
                logger.debug("Timed-out activity finished with exception: {}", activity.getFullRequestName(), e);
            }
        } finally {
            timeoutKey.remove();
            if (timedOut.get()) {
                // Clear any interrupt flag left by handleExecutionTimeout() before returning the thread to the pool
                Thread.interrupted();
            }
            if (!activity.isStreaming() && !timedOut.get()) {
                endExchangeSafely(exchange);
            }
            ThreadContextHelper.restoreClassLoader(origClassLoader);
        }
    }

    private void handleExecutionTimeout(
            @NonNull TowActivity activity,
            @Nullable Thread workerThread,
            @NonNull AtomicBoolean timedOut) {
        if (activity.isStreaming() || !activity.tryMarkResponseCommitted()) {
            return;
        }
        timedOut.set(true);
        activity.markTimedOut("Request execution timed out after " + activity.getTimeout() + " ms");
        logger.warn("Request execution timed out after {} ms: {}",
                activity.getTimeout(), activity.getFullRequestName());
        if (workerThread != null) {
            workerThread.interrupt();
        }

        HttpServerExchange exchange = activity.getExchange();
        if (!exchange.isResponseStarted()) {
            sendError(exchange, HttpStatus.GATEWAY_TIMEOUT, null);
        } else {
            IoUtils.safeClose(exchange.getConnection());
        }
        finishExchangeFromTimeout(exchange);
    }

    private void finishExchangeFromTimeout(@NonNull HttpServerExchange exchange) {
        if (exchange.isBlocking() && exchange.isInIoThread()) {
            try {
                exchange.getConnection().getWorker().execute(() -> endExchangeSafely(exchange));
            } catch (RejectedExecutionException ignored) {
                IoUtils.safeClose(exchange.getConnection());
            }
        } else {
            endExchangeSafely(exchange);
        }
    }

    private void endExchangeSafely(@NonNull HttpServerExchange exchange) {
        try {
            if (!exchange.isComplete()) {
                exchange.endExchange();
            }
        } catch (Throwable ignored) {
            IoUtils.safeClose(exchange.getConnection());
        }
    }

    /**
     * Handles the case where no translet is found for the request.
     * <p>This method implements special logic for "trailing slash" redirects.
     * If not handled, it sends a 404 Not Found error.</p>
     * @param activity the current activity
     */
    private void transletNotFound(TowActivity activity) {
        // Provides for "trailing slash" redirects and serving directory index files
        if (isTrailingSlashRedirect() &&
                activity.getRequestMethod() == MethodType.GET &&
                StringUtils.startsWith(activity.getRequestName(), ActivityContext.NAME_SEPARATOR_CHAR) &&
                !StringUtils.endsWith(activity.getRequestName(), ActivityContext.NAME_SEPARATOR_CHAR)) {
            String requestNameWithTrailingSlash = activity.getRequestName() + ActivityContext.NAME_SEPARATOR_CHAR;
            if (getActivityContext().getTransletRuleRegistry().contains(requestNameWithTrailingSlash, activity.getRequestMethod())) {
                String location;
                if (StringUtils.hasLength(activity.getEffectiveContextPath())) {
                    location = activity.getEffectiveContextPath() + requestNameWithTrailingSlash;
                } else {
                    location = requestNameWithTrailingSlash;
                }
                activity.getExchange().getResponseHeaders().put(Headers.LOCATION, location);
                activity.getExchange().getResponseHeaders().put(Headers.CONNECTION, "close");
                sendError(activity.getExchange(), HttpStatus.MOVED_PERMANENTLY, null);
                return;
            }
        }
        if (logger.isTraceEnabled()) {
            logger.trace("No translet mapped for {}", activity.getFullRequestName());
        }
        sendError(activity.getExchange(), HttpStatus.NOT_FOUND, null);
    }

    /**
     * Sends an appropriate HTTP error response based on the type of exception thrown.
     * @param activity the current activity
     * @param e the exception that was thrown
     */
    private void sendError(@NonNull TowActivity activity, Exception e) {
        Throwable t;
        if (activity.isExceptionRaised()) {
            t = activity.getRaisedException();
        } else {
            t = e;
        }
        Throwable cause = ExceptionUtils.getRootCause(t);
        logger.error("Error occurred while processing request: {}", activity.getFullRequestName(), t);
        if (!activity.isStreaming() && activity.tryMarkResponseCommitted() && !activity.getExchange().isComplete()) {
            if (cause instanceof RequestMethodNotAllowedException) {
                sendError(activity.getExchange(), HttpStatus.METHOD_NOT_ALLOWED, null);
            } else if (cause instanceof SizeLimitExceededException) {
                sendError(activity.getExchange(), HttpStatus.PAYLOAD_TOO_LARGE, null);
            } else if (cause instanceof MaxSessionsExceededException) {
                sendError(activity.getExchange(), HttpStatus.SERVICE_UNAVAILABLE, MAX_SESSIONS_EXCEEDED);
            } else {
                sendError(activity.getExchange(), HttpStatus.INTERNAL_SERVER_ERROR, null);
            }
        }
    }

    /**
     * Sends a specific HTTP error status and message to the client.
     * @param exchange the current HTTP exchange
     * @param status the HTTP status to send
     * @param msg the reason phrase to send
     */
    private void sendError(@NonNull HttpServerExchange exchange, @NonNull HttpStatus status, @Nullable String msg) {
        sendError(exchange, status, msg, null);
    }

    /**
     * Sends a specific HTTP error status, message, and retry-after header to the client.
     * @param exchange the current HTTP exchange
     * @param status the HTTP status to send
     * @param msg the reason phrase to send
     * @param retryAfter the retry-after header value in seconds
     */
    private void sendError(
            @NonNull HttpServerExchange exchange,
            @NonNull HttpStatus status,
            @Nullable String msg,
            @Nullable String retryAfter) {
        if (logger.isDebugEnabled()) {
            ToStringBuilder tsb = new ToStringBuilder("Response");
            tsb.append("code", status.value());
            tsb.append("message", msg);
            if (retryAfter != null) {
                tsb.append("retryAfter", retryAfter);
            }
            logger.debug(tsb.toString());
        }
        if (retryAfter != null) {
            exchange.getResponseHeaders().put(Headers.RETRY_AFTER, retryAfter);
        }
        exchange.setStatusCode(status.value());
        if (msg != null) {
            exchange.setReasonPhrase(msg);
        }
    }

    @Nullable
    private String determineEffectiveContextPath(@NonNull HttpServerExchange exchange, String defaultContextPath) {
        if (isProxyAddressForwarding()) {
            String forwardedPath = exchange.getRequestHeaders().getFirst(HttpHeaders.X_FORWARDED_PATH);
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

    /**
     * Generates a concise, one-line log message for an incoming request.
     * @param exchange the current HTTP exchange
     * @param effectiveContextPath the effective context path for URL generation
     * @param requestName the processed request name
     * @param requestMethod the processed request method
     * @return a formatted string for logging
     */
    @NonNull
    private String getRequestInfo(
            @NonNull HttpServerExchange exchange,
            String effectiveContextPath,
            String requestName,
            MethodType requestMethod) {
        StringBuilder sb = new StringBuilder();
        sb.append(requestMethod).append(" ");
        if (StringUtils.hasLength(effectiveContextPath)) {
            sb.append(effectiveContextPath);
        }
        sb.append(requestName).append(" ");
        sb.append(exchange.getProtocol()).append(" ");
        sb.append(getRemoteAddr(exchange));
        return sb.toString();
    }

    @NonNull
    private String getRemoteAddr(@NonNull HttpServerExchange exchange) {
        if (isProxyAddressForwarding()) {
            String forwardedFor = exchange.getRequestHeaders().getFirst(HttpHeaders.X_FORWARDED_FOR);
            String remoteAddr = WebUtils.parseForwardedFor(forwardedFor);
            if (remoteAddr != null) {
                return remoteAddr;
            }
        }
        if (exchange.getSourceAddress() != null && exchange.getSourceAddress().getAddress() != null) {
            return exchange.getSourceAddress().getAddress().getHostAddress();
        }
        return "127.0.0.1";
    }

    /**
     * Checks if the service is currently paused and, if so, sends a 503 Service Unavailable response.
     * @param exchange the current HTTP exchange
     * @return true if the service is paused, false otherwise
     */
    private boolean checkPaused(@NonNull HttpServerExchange exchange) {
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
                        sendError(exchange, HttpStatus.SERVICE_UNAVAILABLE,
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
                exchange.getResponseHeaders().put(Headers.CONNECTION, "close");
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
                sendError(exchange, HttpStatus.SERVICE_UNAVAILABLE, msg, retryAfter);
                return true;
            } else {
                // If a temporary pause has expired, reset the timeout and allow requests.
                pauseTimeout = 0L;
            }
        }
        return false;
    }

}
