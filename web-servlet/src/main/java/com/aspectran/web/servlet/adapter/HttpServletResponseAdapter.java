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

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.response.RedirectTarget;
import com.aspectran.core.activity.response.Response;
import com.aspectran.core.activity.response.ResponseException;
import com.aspectran.core.activity.response.stream.ResponseStream;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.activity.response.transform.TransformResponse;
import com.aspectran.core.adapter.AbstractResponseAdapter;
import com.aspectran.core.context.rule.RedirectRule;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.utils.Assert;
import com.aspectran.web.servlet.activity.ServletWebActivity;
import com.aspectran.web.sse.SseEmitter;
import com.aspectran.web.support.util.WebUtils;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * An adapter that wraps a {@link jakarta.servlet.http.HttpServletResponse},
 * exposing it as a {@link com.aspectran.core.adapter.ResponseAdapter} for the Aspectran framework.
 * <p>This class acts as a bridge between the Jakarta Servlet API and the Aspectran core,
 * allowing the framework to write to the servlet response in a consistent, abstracted manner.</p>
 *
 * @since 2011. 3. 13.
 */
public class HttpServletResponseAdapter extends AbstractResponseAdapter {

    private final Activity activity;

    private boolean precommitDone;

    private String reservedRedirectLocation;

    private ServletResponseStream responseStream;

    /**
     * Creates a new {@code HttpServletResponseAdapter}.
     * @param response the native {@link HttpServletResponse} to wrap
     * @param activity the current activity
     */
    public HttpServletResponseAdapter(HttpServletResponse response, Activity activity) {
        super(response);
        this.activity = activity;
    }

    @Override
    public String getHeader(String name) {
        return getHttpServletResponse().getHeader(name);
    }

    @Override
    public Collection<String> getHeaders(String name) {
        return getHttpServletResponse().getHeaders(name);
    }

    @Override
    public Collection<String> getHeaderNames() {
        return getHttpServletResponse().getHeaderNames();
    }

    @Override
    public boolean containsHeader(String name) {
        return getHttpServletResponse().containsHeader(name);
    }

    @Override
    public void setHeader(String name, String value) {
        getHttpServletResponse().setHeader(name, value);
    }

    @Override
    public void addHeader(String name, String value) {
        getHttpServletResponse().addHeader(name, value);
    }

    @Override
    public String getEncoding() {
        return getHttpServletResponse().getCharacterEncoding();
    }

    @Override
    public void setEncoding(String encoding) {
        getHttpServletResponse().setCharacterEncoding(encoding);
    }

    @Override
    public String getContentType() {
        return getHttpServletResponse().getContentType();
    }

    @Override
    public void setContentType(String contentType) {
        getHttpServletResponse().setContentType(contentType);
    }

    /**
     * {@inheritDoc}
     * <p>This implementation performs a pre-commit check before returning the stream.</p>
     */
    @Override
    public OutputStream getOutputStream() throws IOException {
        precommit();
        return getHttpServletResponse().getOutputStream();
    }

    /**
     * {@inheritDoc}
     * <p>This implementation performs a pre-commit check before returning the writer.</p>
     */
    @Override
    public Writer getWriter() throws IOException {
        precommit();
        return getHttpServletResponse().getWriter();
    }

    /**
     * {@inheritDoc}
     * <p>If a redirect location has been reserved, this method sends the redirect.</p>
     */
    @Override
    public void commit() throws IOException {
        if (responseStream != null) {
            return;
        }
        if (reservedRedirectLocation != null) {
            getHttpServletResponse().sendRedirect(reservedRedirectLocation);
            reservedRedirectLocation = null;
        }
    }

    /**
     * {@inheritDoc}
     * <p>Delegates to {@link HttpServletResponse#reset()}.</p>
     */
    @Override
    public void reset() {
        Assert.state(responseStream == null, "Cannot reset response; streaming already started");
        getHttpServletResponse().reset();
        reservedRedirectLocation = null;
    }

    /**
     * {@inheritDoc}
     * <p>This implementation reserves the redirect location. The actual redirect is
     * sent when {@link #commit()} is called.</p>
     */
    @Override
    public void redirect(String location) throws IOException {
        if (!activity.isResponded() && activity.hasTranslet()) {
            activity.getTranslet().redirect(location);
            return;
        }
        reservedRedirectLocation = location;
    }

    /**
     * {@inheritDoc}
     * <p>This implementation builds a redirect URL and reserves it.</p>
     */
    @Override
    public RedirectTarget redirect(RedirectRule redirectRule) throws IOException {
        if (!activity.isResponded() && activity.hasTranslet()) {
            activity.getTranslet().redirect(redirectRule);
            return WebUtils.getRedirectTarget(redirectRule, activity);
        }
        RedirectTarget redirectTarget = WebUtils.getRedirectTarget(redirectRule, activity);
        String path = redirectTarget.getLocation();
        String url = getHttpServletResponse().encodeRedirectURL(path);
        redirect(url);
        return redirectTarget;
    }

    @Override
    public int getStatus() {
        return getHttpServletResponse().getStatus();
    }

    @Override
    public void setStatus(int status) {
        getHttpServletResponse().setStatus(status);
    }

    /**
     * {@inheritDoc}
     * <p>Delegates to {@link HttpServletResponse#encodeURL(String)}.</p>
     */
    @Override
    public String transformPath(String path) {
        return getHttpServletResponse().encodeURL(path);
    }

    @Override
    public boolean isStreamingSupported() {
        return (getHttpServletRequest() != null);
    }

    @Override
    public boolean isStreaming() {
        return (responseStream != null);
    }

    @Override
    @Nullable
    public ResponseStream getResponseStream() {
        return responseStream;
    }

    @Override
    public void prepareStream(StreamingResponder responder) {
        if (responder instanceof SseEmitter && activity instanceof ServletWebActivity servletWebActivity) {
            servletWebActivity.getWebService().getSseEmitterRegistry().checkCapacity();
        }
    }

    @Override
    public ResponseStream openStream(@Nullable Long timeout) throws IOException {
        Assert.state(responseStream == null, "Streaming response already opened");
        HttpServletRequest request = getHttpServletRequest();
        Assert.state(request != null, "HttpServletRequest is not available");
        if (!request.isAsyncSupported()) {
            throw new IllegalStateException(
                    "Async is not supported for this servlet request; ensure asyncSupported=true is configured");
        }

        if (timeout == null && activity instanceof ServletWebActivity servletWebActivity) {
            timeout = servletWebActivity.getWebService().getSseEmitterRegistry().getDefaultTimeout();
        }

        precommitDone = true;

        final AsyncContext asyncContext;
        if (request.isAsyncStarted()) {
            asyncContext = request.getAsyncContext();
        } else {
            asyncContext = request.startAsync();
        }
        if (timeout != null) {
            asyncContext.setTimeout(timeout);
        }

        HttpServletResponse response = getHttpServletResponse();
        ServletOutputStream servletOutputStream = response.getOutputStream();
        response.flushBuffer();

        ServletResponseStream stream = new ServletResponseStream(asyncContext, servletOutputStream);
        asyncContext.addListener(new AsyncListener() {
            @Override
            public void onComplete(AsyncEvent event) {
                stream.handleClose();
            }

            @Override
            public void onTimeout(AsyncEvent event) {
                stream.handleTimeout();
            }

            @Override
            public void onError(AsyncEvent event) {
                stream.handleError(event.getThrowable());
            }

            @Override
            public void onStartAsync(AsyncEvent event) {
                // no-op
            }
        });
        if (activity instanceof ServletWebActivity servletWebActivity) {
            servletWebActivity.getWebService().registerResponseStream(stream);
        }
        this.responseStream = stream;
        return stream;
    }

    @Override
    public void onStreamInitialized(StreamingResponder responder) {
        if (responder instanceof SseEmitter emitter && activity instanceof ServletWebActivity servletWebActivity) {
            servletWebActivity.getWebService().getSseEmitterRegistry().register(emitter);
        }
    }

    @Nullable
    private HttpServletRequest getHttpServletRequest() {
        if (activity instanceof ServletWebActivity servletWebActivity) {
            return servletWebActivity.getRequest();
        }
        if (activity.getRequestAdapter() != null &&
                activity.getRequestAdapter().getAdaptee() instanceof HttpServletRequest request) {
            return request;
        }
        return null;
    }

    /**
     * Returns the underlying {@link HttpServletResponse}.
     * @return the native servlet response
     */
    private HttpServletResponse getHttpServletResponse() {
        return getAdaptee();
    }

    /**
     * Performs a pre-commit action, which may involve executing a transform response
     * before the main response is written.
     * @throws IOException if an error occurs during the response
     */
    private void precommit() throws IOException {
        if (!precommitDone) {
            precommitDone = true;
            Response response = activity.getDeclaredResponse();
            if (response instanceof TransformResponse transformResponse) {
                FormatType formatType = transformResponse.getFormatType();
                if (formatType == null) {
                    try {
                        response.respond(activity);
                    } catch (ResponseException e) {
                        throw new IOException("Error during pre-commit", e);
                    }
                }
            }
        }
    }

    private static final class ServletResponseStream implements ResponseStream {

        private final AsyncContext asyncContext;

        private final ServletOutputStream outputStream;

        private final Object writeLock = new Object();

        private final AtomicBoolean open = new AtomicBoolean(true);

        private final AtomicBoolean closeNotified = new AtomicBoolean(false);

        private final List<Runnable> closeCallbacks = new CopyOnWriteArrayList<>();

        private final List<Runnable> timeoutCallbacks = new CopyOnWriteArrayList<>();

        private final List<Consumer<Throwable>> errorCallbacks = new CopyOnWriteArrayList<>();

        private ServletResponseStream(@NonNull AsyncContext asyncContext, @NonNull ServletOutputStream outputStream) {
            this.asyncContext = asyncContext;
            this.outputStream = outputStream;
        }

        @Override
        public void write(byte[] data) throws IOException {
            if (data == null || data.length == 0) {
                return;
            }
            synchronized (writeLock) {
                if (!open.get()) {
                    throw new IOException("Response stream is closed");
                }
                outputStream.write(data);
            }
        }

        @Override
        public void flush() throws IOException {
            synchronized (writeLock) {
                if (!open.get()) {
                    throw new IOException("Response stream is closed");
                }
                outputStream.flush();
            }
        }

        @Override
        public void complete() {
            if (open.compareAndSet(true, false)) {
                try {
                    asyncContext.complete();
                } catch (IllegalStateException ignored) {
                    // AsyncContext may already be completed or dispatched
                }
                fireClose();
            }
        }

        @Override
        public void completeWithError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                fireError(cause);
                try {
                    asyncContext.complete();
                } catch (IllegalStateException ignored) {
                    // AsyncContext may already be completed or dispatched
                }
                fireClose();
            }
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public void onClose(Runnable callback) {
            if (callback != null) {
                closeCallbacks.add(callback);
            }
        }

        @Override
        public void onTimeout(Runnable callback) {
            if (callback != null) {
                timeoutCallbacks.add(callback);
            }
        }

        @Override
        public void onError(Consumer<Throwable> callback) {
            if (callback != null) {
                errorCallbacks.add(callback);
            }
        }

        private void handleTimeout() {
            for (Runnable callback : timeoutCallbacks) {
                callback.run();
            }
            complete();
        }

        private void handleError(Throwable cause) {
            if (open.compareAndSet(true, false)) {
                fireError(cause);
                try {
                    asyncContext.complete();
                } catch (IllegalStateException ignored) {
                    // AsyncContext may already be completed or dispatched
                }
                fireClose();
            }
        }

        private void handleClose() {
            open.set(false);
            fireClose();
        }

        private void fireError(Throwable cause) {
            if (cause != null) {
                for (Consumer<Throwable> callback : errorCallbacks) {
                    callback.accept(cause);
                }
            }
        }

        private void fireClose() {
            if (closeNotified.compareAndSet(false, true)) {
                for (Runnable callback : closeCallbacks) {
                    callback.run();
                }
            }
        }

    }

}
