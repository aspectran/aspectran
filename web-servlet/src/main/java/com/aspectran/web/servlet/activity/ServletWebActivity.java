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
package com.aspectran.web.servlet.activity;

import com.aspectran.core.activity.ActivityPrepareException;
import com.aspectran.core.activity.ActivityTerminatedException;
import com.aspectran.core.activity.AdapterException;
import com.aspectran.core.activity.CoreActivity;
import com.aspectran.core.activity.TransletNotFoundException;
import com.aspectran.core.activity.request.RequestParseException;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.core.adapter.SessionAdapter;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.web.activity.request.WebRequestBodyParser;
import com.aspectran.web.adapter.WebRequestAdapter;
import com.aspectran.web.service.WebService;
import com.aspectran.web.servlet.adapter.HttpServletRequestAdapter;
import com.aspectran.web.servlet.adapter.HttpServletResponseAdapter;
import com.aspectran.web.servlet.adapter.HttpSessionAdapter;
import com.aspectran.web.servlet.service.ServletWebService;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import com.aspectran.web.support.util.WebUtils;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.UnsupportedEncodingException;
import java.util.function.Consumer;

import static com.aspectran.web.activity.request.WebRequestBodyParser.MAX_REQUEST_SIZE_SETTING_NAME;

/**
 * Activity implementation used by the web service to process HTTP requests.
 * <p>This class extends {@link CoreActivity} and adapts the core Aspectran processing
 * pipeline to a Servlet-based web environment. It wraps the native {@link HttpServletRequest}
 * and {@link HttpServletResponse} objects, providing web-specific request and response
 * adapters, and handling concerns like URI decoding, static resource handling, and
 * asynchronous request processing.</p>
 *
 * @since 2008-04-28
 */
public class ServletWebActivity extends CoreActivity {

    private final WebService webService;

    private final String effectiveContextPath;

    private final HttpServletRequest request;

    private final HttpServletResponse response;

    private String requestName;

    private MethodType requestMethod;

    /**
     * Instantiates a new WebActivity.
     * @param webService the {@link WebService} instance
     * @param request the HTTP request
     * @param response the HTTP response
     */
    public ServletWebActivity(@NonNull WebService webService,
                              @NonNull HttpServletRequest request,
                              @NonNull HttpServletResponse response) {
        this(webService, StringUtils.EMPTY, null, request, response);
    }

    /**
     * Instantiates a new WebActivity.
     * @param webService the {@link WebService} instance
     * @param contextPath the context path of the web application
     * @param effectiveContextPath the effective context path for URL generation
     * @param request the HTTP request
     * @param response the HTTP response
     */
    public ServletWebActivity(@NonNull WebService webService,
                              @NonNull String contextPath,
                              @Nullable String effectiveContextPath,
                              @NonNull HttpServletRequest request,
                              @NonNull HttpServletResponse response) {
        super(webService.getActivityContext(), contextPath);
        this.webService = webService;
        this.effectiveContextPath = effectiveContextPath;
        this.request = request;
        this.response = response;
    }

    @Override
    @NonNull
    public Mode getMode() {
        return Mode.WEB;
    }

    /**
     * Returns the {@link WebService} associated with this activity.
     * @return the web service
     */
    @NonNull
    public WebService getWebService() {
        return webService;
    }

    @Override
    @Nullable
    public String getEffectiveContextPath() {
        return effectiveContextPath;
    }

    /**
     * Returns the underlying {@link HttpServletRequest} object.
     * @return the HTTP servlet request
     */
    @NonNull
    public HttpServletRequest getRequest() {
        return request;
    }

    /**
     * Returns the underlying {@link HttpServletResponse} object.
     * @return the HTTP servlet response
     */
    @NonNull
    public HttpServletResponse getResponse() {
        return response;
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
            String method = request.getHeader(HttpHeaders.X_HTTP_METHOD_OVERRIDE);
            if (method == null) {
                method = request.getHeader(HttpHeaders.X_METHOD_OVERRIDE);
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
            if (webService.isSessionAdaptable()) {
                SessionAdapter sessionAdapter = new HttpSessionAdapter(request);
                setSessionAdapter(sessionAdapter);
            }

            HttpServletRequestAdapter requestAdapter = new HttpServletRequestAdapter(getTranslet().getRequestMethod(), request);
            requestAdapter.setProxyAddressForwarding(webService.isProxyAddressForwarding());
            if (getPendingActivity() == null) {
                String maxRequestSizeSetting = getSetting(MAX_REQUEST_SIZE_SETTING_NAME);
                if (StringUtils.hasLength(maxRequestSizeSetting)) {
                    try {
                        long maxRequestSize = Long.parseLong(maxRequestSizeSetting);
                        if (maxRequestSize >= 0L) {
                            requestAdapter.setMaxRequestSize(maxRequestSize);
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

            ResponseAdapter responseAdapter = new HttpServletResponseAdapter(response, this);
            if (getPendingActivity() == null) {
                String responseEncoding = getDefinitiveResponseEncoding();
                responseAdapter.setEncoding(responseEncoding);
            }
            setResponseAdapter(responseAdapter);
        } catch (Exception e) {
            throw new AdapterException("Failed to adapt for the web activity", e);
        }

        setFlashMapManager(webService.getFlashMapManager());
        setLocaleResolver(webService.getLocaleResolver());

        super.adapt();
    }

    @Override
    @NonNull
    public WebRequestAdapter getRequestAdapter() {
        return (WebRequestAdapter)super.getRequestAdapter();
    }

    @Override
    protected void parseRequest() throws RequestParseException, ActivityTerminatedException {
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
    protected boolean isHeaderAcceptable(String headerRule) {
        if (headerRule == null) {
            return true;
        }
        int eqIdx = headerRule.indexOf('=');
        if (eqIdx > 0) {
            boolean isNot = (headerRule.charAt(eqIdx - 1) == '!');
            String headerName = isNot ? headerRule.substring(0, eqIdx - 1).trim() : headerRule.substring(0, eqIdx).trim();
            String expectedValue = headerRule.substring(eqIdx + 1).trim();
            if (HttpHeaders.ACCEPT.equalsIgnoreCase(headerName)) {
                boolean matched = WebUtils.isAcceptContentTypes(getRequestAdapter(), expectedValue);
                return (isNot != matched);
            }
        }
        return super.isHeaderAcceptable(headerRule);
    }

    @Override
    protected void removeCurrentActivity() {
        if (isOriginalActivity() && isStreaming()) {
            completeStreamingSession();
        }
        super.removeCurrentActivity();
    }

    @SuppressWarnings("unchecked")
    private void completeStreamingSession() {
        ServletContext servletContext = request.getServletContext();
        if (servletContext == null && webService instanceof ServletWebService servletWebService) {
            servletContext = servletWebService.getServletContext();
        }
        if (servletContext != null) {
            Object attr = servletContext.getAttribute(ServletWebService.STREAMING_SESSION_COMPLETER_ATTR_NAME);
            if (attr instanceof Consumer<?> completer) {
                ((Consumer<HttpServletRequest>)completer).accept(request);
            }
        }
    }

}
