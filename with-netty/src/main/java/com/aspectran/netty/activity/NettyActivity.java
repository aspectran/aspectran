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
package com.aspectran.netty.activity;

import com.aspectran.core.activity.ActivityPrepareException;
import com.aspectran.core.activity.ActivityTerminatedException;
import com.aspectran.core.activity.AdapterException;
import com.aspectran.core.activity.CoreActivity;
import com.aspectran.core.activity.TransletNotFoundException;
import com.aspectran.core.activity.request.RequestParseException;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.netty.adapter.NettyRequestAdapter;
import com.aspectran.netty.adapter.NettyResponseAdapter;
import com.aspectran.netty.adapter.NettySessionAdapter;
import com.aspectran.netty.service.NettyService;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.web.activity.request.WebRequestBodyParser;
import com.aspectran.web.adapter.WebRequestAdapter;
import com.aspectran.web.support.http.HttpHeaders;
import com.aspectran.web.support.http.MediaType;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.FullHttpRequest;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.UnsupportedEncodingException;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.aspectran.web.activity.request.WebRequestBodyParser.MAX_REQUEST_SIZE_SETTING_NAME;

/**
 * A {@link CoreActivity} implementation for the embedded Netty server.
 * <p>Adapts Aspectran's core execution pipeline to Netty's {@link ChannelHandlerContext}
 * and {@link FullHttpRequest}, enabling full Aspectran request processing without the Servlet API.</p>
 *
 * <p>Created: 2026-09-02</p>
 */
public class NettyActivity extends CoreActivity {

    private final NettyService nettyService;

    private final ChannelHandlerContext ctx;

    private final FullHttpRequest request;

    private final String effectiveContextPath;

    private String requestName;

    private MethodType requestMethod;

    private final AtomicBoolean responseCommitted = new AtomicBoolean(false);

    /**
     * Instantiates a new {@code NettyActivity} without a reverse context path.
     * @param nettyService the Netty service managing this activity
     * @param ctx the Netty channel handler context for the client connection
     * @param request the native Netty HTTP request
     */
    public NettyActivity(
            @NonNull NettyService nettyService,
            @NonNull ChannelHandlerContext ctx,
            @NonNull FullHttpRequest request) {
        this(nettyService, ctx, request, null);
    }

    /**
     * Instantiates a new {@code NettyActivity} with the specified effective context path.
     * @param nettyService the Netty service managing this activity
     * @param ctx the Netty channel handler context for the client connection
     * @param request the native Netty HTTP request
     * @param effectiveContextPath the effective context path for URL resolution
     */
    public NettyActivity(
            @NonNull NettyService nettyService,
            @NonNull ChannelHandlerContext ctx,
            @NonNull FullHttpRequest request,
            @Nullable String effectiveContextPath) {
        super(nettyService.getActivityContext(), nettyService.getContextPath());
        this.nettyService = nettyService;
        this.ctx = ctx;
        this.request = request;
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
     * Returns the Netty service managing this activity.
     * @return the Netty service
     */
    @NonNull
    public NettyService getNettyService() {
        return nettyService;
    }

    /**
     * Returns the Netty channel handler context associated with the client connection.
     * @return the channel handler context
     */
    @NonNull
    public ChannelHandlerContext getChannelHandlerContext() {
        return ctx;
    }

    /**
     * Returns the native Netty HTTP request being processed.
     * @return the full HTTP request
     */
    @NonNull
    public FullHttpRequest getRequest() {
        return request;
    }

    /**
     * Returns the request name corresponding to the translet path.
     * @return the request name
     */
    @Nullable
    public String getRequestName() {
        return requestName;
    }

    /**
     * Sets the request name corresponding to the translet path.
     * @param requestName the request name
     */
    public void setRequestName(@Nullable String requestName) {
        this.requestName = requestName;
    }

    /**
     * Returns the HTTP request method type.
     * @return the request method type
     */
    @Nullable
    public MethodType getRequestMethod() {
        return requestMethod;
    }

    /**
     * Sets the HTTP request method type.
     * @param requestMethod the request method type
     */
    public void setRequestMethod(@Nullable MethodType requestMethod) {
        this.requestMethod = requestMethod;
    }

    /**
     * Returns the full request name including the HTTP method, reverse context path, and request name.
     * @return the full request representation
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
     * Prepares the activity execution for the configured request name and method.
     * @throws TransletNotFoundException if no matching translet is found
     * @throws ActivityPrepareException if preparing the activity fails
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
            String method = request.headers().get(HttpHeaders.X_HTTP_METHOD_OVERRIDE);
            if (method == null) {
                method = request.headers().get(HttpHeaders.X_METHOD_OVERRIDE);
            }
            if (method != null) {
                MethodType hiddenRequestMethod = MethodType.resolve(method);
                if (hiddenRequestMethod != null) {
                    requestMethod = hiddenRequestMethod;
                }
            }
        }
        super.prepare(requestName, requestMethod);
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

    @Override
    protected void adapt() throws AdapterException {
        try {
            NettyResponseAdapter responseAdapter = new NettyResponseAdapter(ctx, request, this);
            if (getPendingActivity() == null) {
                String responseEncoding = getDefinitiveResponseEncoding();
                responseAdapter.setEncoding(responseEncoding);
            }
            setResponseAdapter(responseAdapter);

            if (nettyService.isSessionAdaptable()) {
                if (getPendingActivity() == null) {
                    NettySessionAdapter sessionAdapter = new NettySessionAdapter(ctx, request, responseAdapter, this);
                    setSessionAdapter(sessionAdapter);
                } else if (getPendingActivity().hasSessionAdapter()) {
                    setSessionAdapter(getPendingActivity().getSessionAdapter());
                }
            }

            NettyRequestAdapter requestAdapter = new NettyRequestAdapter(
                    getTranslet().getRequestMethod(), request, ctx, getContextPath(),
                    nettyService.isProxyAddressForwarding());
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
        } catch (Exception e) {
            throw new AdapterException("Failed to adapt for Netty activity", e);
        }

        setFlashMapManager(nettyService.getFlashMapManager());
        setLocaleResolver(nettyService.getLocaleResolver());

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
    protected void saveCurrentActivity() {
        super.saveCurrentActivity();
        if (isOriginalActivity() && hasSessionAdapter() &&
                getSessionAdapter() instanceof NettySessionAdapter sessionAdapter) {
            sessionAdapter.access();
        }
    }

    @Override
    protected void removeCurrentActivity() {
        if (isOriginalActivity() && hasSessionAdapter() &&
                getSessionAdapter() instanceof NettySessionAdapter sessionAdapter) {
            sessionAdapter.complete();
        }
        super.removeCurrentActivity();
    }

}
