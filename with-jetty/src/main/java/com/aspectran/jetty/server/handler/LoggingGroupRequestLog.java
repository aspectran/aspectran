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
package com.aspectran.jetty.server.handler;

import com.aspectran.jetty.server.servlet.JettyWebAppContext;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.eclipse.jetty.server.Context;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.RequestLog;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.util.component.ContainerLifeCycle;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A {@link RequestLog} wrapper that propagates the resolved logging group for the
 * current request to {@link LoggingGroupHelper} while writing the access log,
 * ensuring that no thread-local state leaks to subsequent requests.
 *
 * <p>Created: 2027-01-02</p>
 */
public class LoggingGroupRequestLog extends ContainerLifeCycle implements RequestLog {

    private final RequestLog delegate;

    /**
     * Constructs a new {@code LoggingGroupRequestLog} wrapping the given delegate.
     * @param delegate the underlying {@link RequestLog} to delegate to
     */
    public LoggingGroupRequestLog(@NonNull RequestLog delegate) {
        this.delegate = delegate;
        addBean(delegate);
    }

    /**
     * Returns the wrapped {@link RequestLog} delegate.
     * @return the delegate request log
     */
    @NonNull
    public RequestLog getDelegate() {
        return delegate;
    }

    @Override
    public void log(Request request, Response response) {
        String groupName = resolveGroupName(request);
        String previous = LoggingGroupHelper.get();
        LoggingGroupHelper.set(groupName);
        try {
            delegate.log(request, response);
        } finally {
            LoggingGroupHelper.set(previous);
        }
    }

    @Nullable
    protected String resolveGroupName(@Nullable Request request) {
        if (request == null) {
            return null;
        }
        Object attr = request.getAttribute(PathBasedLoggingGroupHandler.LOGGING_GROUP_ATTRIBUTE);
        if (attr instanceof String groupName && StringUtils.hasText(groupName)) {
            return groupName;
        }
        Context context = request.getContext();
        if (context instanceof ContextHandler.ScopedContext scopedContext) {
            ContextHandler contextHandler = scopedContext.getContextHandler();
            if (contextHandler instanceof JettyWebAppContext webAppContext) {
                String resolved = webAppContext.resolveLoggingGroup();
                if (StringUtils.hasText(resolved)) {
                    return resolved;
                }
            }
        }
        String contextPath = (context != null ? context.getContextPath() : null);
        if (StringUtils.hasText(contextPath) && !"/".equals(contextPath)) {
            return (contextPath.startsWith("/") ? contextPath.substring(1) : contextPath);
        }
        return null;
    }

}
