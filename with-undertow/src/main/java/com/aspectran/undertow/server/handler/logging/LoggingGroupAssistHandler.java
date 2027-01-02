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
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import org.jspecify.annotations.NonNull;

/**
 * An auxiliary {@link HttpHandler} that assists in propagating the logging group.
 * <p>In a servlet environment, this handler is typically placed inside the servlet
 * handler chain to ensure that the logging group, which was set by an outer handler
 * (like {@link PathBasedLoggingGroupHandler}), is correctly applied to the thread
 * handling the servlet request.</p>
 *
 * <p>Created: 2024. 12. 11.</p>
 */
public class LoggingGroupAssistHandler implements HttpHandler  {

    private final HttpHandler handler;

    /**
     * Constructs a new LoggingGroupAssistHandler.
     * @param handler the next handler in the chain
     */
    public LoggingGroupAssistHandler(HttpHandler handler) {
        this.handler = handler;
    }

    /**
     * Handles the request by setting the logging group from the exchange and then
     * delegating to the next handler, restoring the previous thread-local state afterward.
     * @param exchange the HTTP server exchange
     * @throws Exception if an error occurs during request processing
     */
    @Override
    public void handleRequest(@NonNull HttpServerExchange exchange) throws Exception {
        String previous = LoggingGroupHelper.get();
        ExchangeLoggingGroupHelper.setFrom(exchange);
        try {
            handler.handleRequest(exchange);
        } finally {
            LoggingGroupHelper.set(previous);
        }
    }

}
