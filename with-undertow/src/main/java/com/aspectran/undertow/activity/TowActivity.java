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
package com.aspectran.undertow.activity;

import com.aspectran.core.activity.ActivityPrepareException;
import com.aspectran.core.activity.ActivityTerminatedException;
import com.aspectran.core.activity.AdapterException;
import com.aspectran.core.activity.CoreActivity;
import com.aspectran.core.activity.TransletNotFoundException;
import com.aspectran.core.activity.request.RequestParseException;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.undertow.adapter.TowRequestAdapter;
import com.aspectran.undertow.adapter.TowResponseAdapter;
import com.aspectran.undertow.adapter.TowSessionAdapter;
import com.aspectran.undertow.server.session.TowSessionManager;
import com.aspectran.undertow.service.TowService;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.web.activity.request.WebRequestBodyParser;
import com.aspectran.web.adapter.WebRequestAdapter;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.handlers.resource.ResourceManager;
import io.undertow.server.session.SessionConfig;
import io.undertow.server.session.SessionManager;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.UnsupportedEncodingException;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.aspectran.web.activity.request.WebRequestBodyParser.MAX_REQUEST_SIZE_SETTING_NAME;

/**
 * An {@link CoreActivity} implementation for the embedded Undertow server.
 * <p>This class adapts the core Aspectran processing pipeline to the Undertow environment.
 * It wraps the native {@link HttpServerExchange} and provides Undertow-specific request
 * and response adapters, enabling Aspectran to handle web requests without relying on
 * the Servlet API.</p>
 */
public class TowActivity extends CoreActivity {

    private final TowService towService;

    private final HttpServerExchange exchange;

    private final String effectiveContextPath;

    private String requestName;

    private MethodType requestMethod;

    private final AtomicBoolean responseCommitted = new AtomicBoolean(false);

    /**
     * Instantiates a new TowActivity.
     * @param towService the main Aspectran Undertow service
     * @param exchange the Undertow {@link HttpServerExchange} for the current request
     */
    public TowActivity(@NonNull TowService towService, @NonNull HttpServerExchange exchange) {
        this(towService, exchange, null);
    }

    /**
     * Instantiates a new TowActivity.
     * @param towService the main Aspectran Undertow service
     * @param exchange the Undertow {@link HttpServerExchange} for the current request
     * @param effectiveContextPath the effective context path for URL generation
     */
    public TowActivity(
            @NonNull TowService towService,
            @NonNull HttpServerExchange exchange,
            @Nullable String effectiveContextPath) {
        super(towService.getActivityContext(), exchange.getResolvedPath());
        this.towService = towService;
        this.exchange = exchange;
        this.effectiveContextPath = effectiveContextPath;
    }

    @Override
    @NonNull
    public Mode getMode() {
        return Mode.WEB;
    }

    @Override
    @Nullable
    public String getEffectiveContextPath() {
        return effectiveContextPath;
    }

    /**
     * Returns the Undertow service associated with this activity.
     * @return the Undertow service
     */
    @NonNull
    public TowService getTowService() {
        return towService;
    }

    /**
     * Returns the resource manager for serving static files.
     * @return the static resource manager
     */
    @Nullable
    public ResourceManager getResourceManager() {
        return towService.getResourceManager();
    }

    /**
     * Returns the underlying Undertow {@link HttpServerExchange} object.
     * @return the HTTP server exchange
     */
    @NonNull
    public HttpServerExchange getExchange() {
        return exchange;
    }

    /**
     * Returns the name of the request being processed by this activity.
     * @return the request name
     */
    @Nullable
    public String getRequestName() {
        return requestName;
    }

    /**
     * Sets the name of the request to be processed by this activity.
     * @param requestName the request name
     */
    public void setRequestName(@Nullable String requestName) {
        this.requestName = requestName;
    }

    /**
     * Returns the method type of the request being processed by this activity.
     * @return the request method type
     */
    @Nullable
    public MethodType getRequestMethod() {
        return requestMethod;
    }

    /**
     * Sets the method type of the request to be processed by this activity.
     * @param requestMethod the request method type
     */
    public void setRequestMethod(@Nullable MethodType requestMethod) {
        this.requestMethod = requestMethod;
    }

    /**
     * Returns a human-readable representation of the request, combining
     * method, reverse context path, and name (e.g., "GET /context/path/to/translet").
     * @return the combined request information
     */
    @NonNull
    public String getFullRequestName() {
        StringBuilder sb = new StringBuilder();
        if (requestMethod != null) {
            sb.append(requestMethod).append(' ');
        }
        if (StringUtils.hasLength(effectiveContextPath)) {
            sb.append(effectiveContextPath);
        }
        if (requestName != null) {
            sb.append(requestName);
        }
        return sb.toString();
    }

    @NonNull
    public AtomicBoolean getResponseCommitted() {
        return responseCommitted;
    }

    /**
     * Atomically marks the response as committed.
     * @return {@code true} if this call transitioned the state to committed;
     *      {@code false} if already committed
     */
    public boolean tryMarkResponseCommitted() {
        return responseCommitted.compareAndSet(false, true);
    }

    /**
     * Returns whether the response has been marked as committed.
     * @return {@code true} if committed; {@code false} otherwise
     */
    public boolean isResponseCommitted() {
        return responseCommitted.get();
    }

    /**
     * Prepares this activity for execution by validating and applying the
     * configured request name and method.
     * @throws TransletNotFoundException if the target request cannot be found
     * @throws ActivityPrepareException if preparation fails for any reason
     */
    public void prepare() throws TransletNotFoundException, ActivityPrepareException {
        Assert.state(requestName != null, "requestName is not set");
        Assert.state(requestMethod != null, "requestMethod is not set");
        prepare(requestName, requestMethod);
    }

    @Override
    public void prepare(@NonNull String requestName, MethodType requestMethod)
            throws TransletNotFoundException, ActivityPrepareException {
        // Check for HTTP POST with the X-HTTP-Method-Override or X-Method-Override header
        if (requestMethod == MethodType.POST) {
            String method = exchange.getRequestHeaders().getFirst(HttpHeaders.X_HTTP_METHOD_OVERRIDE);
            if (method == null) {
                method = exchange.getRequestHeaders().getFirst(HttpHeaders.X_METHOD_OVERRIDE);
            }
            if (method != null) {
                // Check if the header value is in our methods list
                MethodType hiddenRequestMethod = MethodType.resolve(method);
                if (hiddenRequestMethod != null) {
                    // Change the request method
                    requestMethod = hiddenRequestMethod;
                }
            }
        }
        super.prepare(requestName, requestMethod);
    }

    @Override
    protected void adapt() throws AdapterException {
        try {
            if (towService.isSessionAdaptable()) {
                if (getPendingActivity() == null) {
                    SessionManager sessionManager = exchange.getAttachment(SessionManager.ATTACHMENT_KEY);
                    SessionConfig sessionConfig = exchange.getAttachment(SessionConfig.ATTACHMENT_KEY);
                    if (sessionManager != null && sessionConfig != null) {
                        setSessionAdapter(new TowSessionAdapter(exchange));
                    }
                } else if (getPendingActivity().hasSessionAdapter()) {
                    setSessionAdapter(getPendingActivity().getSessionAdapter());
                }
            }

            TowRequestAdapter requestAdapter = new TowRequestAdapter(getTranslet().getRequestMethod(), exchange);
            requestAdapter.setProxyAddressForwarding(towService.isProxyAddressForwarding());
            if (getPendingActivity() == null) {
                String maxRequestSizeSetting = getSetting(MAX_REQUEST_SIZE_SETTING_NAME);
                if (StringUtils.hasLength(maxRequestSizeSetting)) {
                    try {
                        long maxRequestSize = Long.parseLong(maxRequestSizeSetting);
                        if (maxRequestSize >= 0L) {
                            requestAdapter.setMaxRequestSize(maxRequestSize);
                            exchange.setMaxEntitySize(maxRequestSize);
                        }
                    } catch (NumberFormatException e) {
                        throw new RequestParseException("Illegal value for " + MAX_REQUEST_SIZE_SETTING_NAME +
                                ": " + maxRequestSizeSetting, e);
                    }
                }
                String requestEncoding = getDefinitiveRequestEncoding();
                try {
                    requestAdapter.setEncoding(requestEncoding);
                } catch (UnsupportedEncodingException e) {
                    throw new RequestParseException("Unable to set request encoding to " + requestEncoding, e);
                }
            }
            setRequestAdapter(requestAdapter);

            ResponseAdapter responseAdapter = new TowResponseAdapter(exchange, this);
            if (getPendingActivity() == null) {
                String responseEncoding = getDefinitiveResponseEncoding();
                responseAdapter.setEncoding(responseEncoding);
            }
            setResponseAdapter(responseAdapter);
        } catch (Exception e) {
            throw new AdapterException("Failed to adapt for the tow activity", e);
        }

        setFlashMapManager(towService.getFlashMapManager());
        setLocaleResolver(towService.getLocaleResolver());

        super.adapt();
    }

    @Override
    @NonNull
    public WebRequestAdapter getRequestAdapter() {
        return (WebRequestAdapter)super.getRequestAdapter();
    }

    @Override
    protected void parseRequest() throws ActivityTerminatedException, RequestParseException {
        if (getPendingActivity() == null) {
            getRequestAdapter().preparse();
        } else {
            getRequestAdapter().preparse((WebRequestAdapter)getPendingActivity().getRequestAdapter());
        }

        MediaType mediaType = getRequestAdapter().getMediaType();
        if (mediaType != null) {
            if (WebRequestBodyParser.isMultipartForm(getRequestAdapter().getRequestMethod(), mediaType)) {
                WebRequestBodyParser.parseMultipartFormData(this);
            } else if (mediaType.isURLEncodedForm()) {
                WebRequestBodyParser.parseURLEncodedFormData(getRequestAdapter());
            }
        }

        super.parseRequest();
    }

    @Override
    protected void removeCurrentActivity() {
        if (isOriginalActivity() && isStreaming()) {
            SessionManager sessionManager = exchange.getAttachment(SessionManager.ATTACHMENT_KEY);
            if (sessionManager instanceof TowSessionManager towSessionManager) {
                towSessionManager.completeActiveSession(exchange);
            }
        }
        super.removeCurrentActivity();
    }

}
