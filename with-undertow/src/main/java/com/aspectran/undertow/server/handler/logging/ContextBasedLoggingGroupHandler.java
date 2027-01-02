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
package com.aspectran.undertow.server.handler.logging;

import com.aspectran.utils.logging.LoggingGroupHelper;
import io.undertow.server.ExchangeCompletionListener;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * An Undertow {@link HttpHandler} that automatically resolves a logging group
 * from the deployed servlet context mappings (context path to context/logging-group name)
 * when no outer {@link PathBasedLoggingGroupHandler} has already assigned one.
 * <p>Uses {@link ExchangeLoggingGroupHelper} and {@link LoggingGroupCompletionListener}
 * to ensure async access logs retain the resolved group until completion.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class ContextBasedLoggingGroupHandler implements HttpHandler {

    private final ExchangeCompletionListener exchangeCompletionListener = new LoggingGroupCompletionListener();

    private final HttpHandler handler;

    private final List<ContextMapping> mappings;

    /**
     * Constructs a new ContextBasedLoggingGroupHandler.
     * @param handler the next handler in the chain
     * @param groupByContextPath mapping of normalized context paths to logging group names
     */
    public ContextBasedLoggingGroupHandler(
            @NonNull HttpHandler handler,
            @NonNull Map<String, String> groupByContextPath) {
        this.handler = handler;
        List<ContextMapping> list = new ArrayList<>(groupByContextPath.size());
        for (Map.Entry<String, String> entry : groupByContextPath.entrySet()) {
            String contextPath = normalizeContextPath(entry.getKey());
            String groupName = entry.getValue();
            if (groupName != null) {
                list.add(new ContextMapping(contextPath, groupName));
            }
        }
        // Longest context path wins first; root ("") matches last
        list.sort(Comparator.comparingInt((ContextMapping m) -> m.contextPath().length()).reversed());
        this.mappings = List.copyOf(list);
    }

    @Override
    public void handleRequest(@NonNull HttpServerExchange exchange) throws Exception {
        if (ExchangeLoggingGroupHelper.get(exchange) == null) {
            String groupName = resolveGroupName(exchange.getRequestPath());
            ExchangeLoggingGroupHelper.setTo(exchange, groupName);
            exchange.addExchangeCompleteListener(exchangeCompletionListener);
            try {
                handler.handleRequest(exchange);
            } finally {
                LoggingGroupHelper.clear();
            }
        } else {
            handler.handleRequest(exchange);
        }
    }

    @Nullable
    protected String resolveGroupName(@Nullable String requestPath) {
        if (requestPath == null || mappings.isEmpty()) {
            return null;
        }
        for (ContextMapping mapping : mappings) {
            if (mapping.matches(requestPath)) {
                return mapping.groupName();
            }
        }
        return null;
    }

    @NonNull
    private static String normalizeContextPath(@Nullable String contextPath) {
        if (contextPath == null || contextPath.isEmpty() || "/".equals(contextPath)) {
            return "";
        }
        String normalized = (contextPath.startsWith("/") ? contextPath : "/" + contextPath);
        if (normalized.endsWith("/") && normalized.length() > 1) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private record ContextMapping(@NonNull String contextPath, @NonNull String groupName) {

        boolean matches(@NonNull String requestPath) {
            if (contextPath.isEmpty()) {
                return true;
            }
            if (requestPath.equals(contextPath)) {
                return true;
            }
            return (requestPath.startsWith(contextPath) &&
                    requestPath.length() > contextPath.length() &&
                    requestPath.charAt(contextPath.length()) == '/');
        }

    }

}
