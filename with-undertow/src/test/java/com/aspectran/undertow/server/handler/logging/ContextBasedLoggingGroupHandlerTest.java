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
import com.aspectran.utils.wildcard.IncludeExcludeParameters;
import com.aspectran.utils.wildcard.IncludeExcludeWildcardPatterns;
import io.undertow.server.ExchangeCompletionListener;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Test cases for {@link ContextBasedLoggingGroupHandler} and override precedence with
 * {@link PathBasedLoggingGroupHandler}.
 *
 * <p>Created: 2026-12-29</p>
 */
class ContextBasedLoggingGroupHandlerTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testLongestContextPathMatchAndBoundarySafety() throws Exception {
        Map<String, String> mappings = new LinkedHashMap<>();
        mappings.put("/", "root");
        mappings.put("/jpetstore", "jpetstore");
        mappings.put("/jpetstore/admin", "jpetstore-admin");

        AtomicReference<String> seenGroup = new AtomicReference<>();
        HttpHandler terminal = exchange -> seenGroup.set(LoggingGroupHelper.get());
        ContextBasedLoggingGroupHandler handler = new ContextBasedLoggingGroupHandler(terminal, mappings);

        assertEquals("jpetstore", invokeWithPath(handler, seenGroup, "/jpetstore"));
        assertEquals("jpetstore", invokeWithPath(handler, seenGroup, "/jpetstore/catalog/items"));
        assertEquals("jpetstore-admin", invokeWithPath(handler, seenGroup, "/jpetstore/admin/users"));
        assertEquals("root", invokeWithPath(handler, seenGroup, "/jpetstore-other"),
                "Prefix '/jpetstore' must not match '/jpetstore-other'");
        assertEquals("root", invokeWithPath(handler, seenGroup, "/home"));
    }

    @Test
    void testOuterPathBasedHandlerTakesPrecedence() throws Exception {
        Map<String, String> contextMappings = Map.of(
                "/", "root",
                "/examples", "examples"
        );
        Map<String, IncludeExcludeWildcardPatterns> patternOverrides = Map.of(
                "examples2", IncludeExcludeWildcardPatterns.of(
                        new IncludeExcludeParameters("+: /examples/rest/**"), '/')
        );

        AtomicReference<String> seenGroup = new AtomicReference<>();
        HttpHandler terminal = exchange -> seenGroup.set(LoggingGroupHelper.get());
        ContextBasedLoggingGroupHandler contextHandler = new ContextBasedLoggingGroupHandler(terminal, contextMappings);
        PathBasedLoggingGroupHandler pathHandler = new PathBasedLoggingGroupHandler(contextHandler, patternOverrides);

        assertEquals("examples2", invokeWithPath(pathHandler, seenGroup, "/examples/rest/hello"));
        assertEquals("examples", invokeWithPath(pathHandler, seenGroup, "/examples/web/index"));
    }

    @Test
    void testUnmatchedPathClearsStaleThreadLocal() throws Exception {
        Map<String, String> mappings = Map.of(
                "/jpetstore", "jpetstore",
                "/petclinic", "petclinic"
        );

        AtomicReference<String> seenGroup = new AtomicReference<>();
        HttpHandler terminal = exchange -> seenGroup.set(LoggingGroupHelper.get());
        ContextBasedLoggingGroupHandler handler = new ContextBasedLoggingGroupHandler(terminal, mappings);

        LoggingGroupHelper.set("jpetstore");
        assertNull(invokeWithPath(handler, seenGroup, "/a/a.js"));
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testCompletionListenerRetainsDuringProceedAndClearsAfter() {
        HttpServerExchange exchange = new HttpServerExchange(null);
        ExchangeLoggingGroupHelper.setTo(exchange, "petclinic");
        LoggingGroupHelper.clear();

        AtomicReference<String> seenDuringAccessLog = new AtomicReference<>();
        ExchangeCompletionListener.NextListener nextListener = () -> seenDuringAccessLog.set(LoggingGroupHelper.get());

        LoggingGroupCompletionListener listener = new LoggingGroupCompletionListener();
        listener.exchangeEvent(exchange, nextListener);

        assertEquals("petclinic", seenDuringAccessLog.get());
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testLoggingGroupAssistHandlerRestoresPreviousThreadLocal() throws Exception {
        HttpServerExchange exchange = new HttpServerExchange(null);
        ExchangeLoggingGroupHelper.setTo(exchange, "petclinic");
        LoggingGroupHelper.clear();

        AtomicReference<String> seenInsideHandler = new AtomicReference<>();
        LoggingGroupAssistHandler assistHandler = new LoggingGroupAssistHandler(ex ->
                seenInsideHandler.set(LoggingGroupHelper.get()));

        assistHandler.handleRequest(exchange);

        assertEquals("petclinic", seenInsideHandler.get());
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testHandlersClearThreadLocalAfterReturningForAsyncDispatch() throws Exception {
        Map<String, String> contextMappings = Map.of(
                "/", "root",
                "/examples", "examples"
        );
        Map<String, IncludeExcludeWildcardPatterns> patternOverrides = Map.of(
                "examples2", IncludeExcludeWildcardPatterns.of(
                        new IncludeExcludeParameters("+: /examples/rest/**"), '/')
        );

        AtomicReference<String> seenInsideContextHandler = new AtomicReference<>();
        HttpServerExchange contextExchange = new HttpServerExchange(null);
        contextExchange.setRequestPath("/examples/web/index");

        ContextBasedLoggingGroupHandler contextHandler = new ContextBasedLoggingGroupHandler(
                ex -> seenInsideContextHandler.set(LoggingGroupHelper.get()), contextMappings);
        contextHandler.handleRequest(contextExchange);

        assertEquals("examples", seenInsideContextHandler.get());
        assertNull(LoggingGroupHelper.get(), "ContextBasedLoggingGroupHandler must clear ThreadLocal on return");
        assertEquals("examples", ExchangeLoggingGroupHelper.get(contextExchange));

        AtomicReference<String> seenInsidePathHandler = new AtomicReference<>();
        HttpServerExchange pathExchange = new HttpServerExchange(null);
        pathExchange.setRequestPath("/examples/rest/hello");

        PathBasedLoggingGroupHandler pathHandler = new PathBasedLoggingGroupHandler(
                new ContextBasedLoggingGroupHandler(
                        ex -> seenInsidePathHandler.set(LoggingGroupHelper.get()), contextMappings),
                patternOverrides);
        pathHandler.handleRequest(pathExchange);

        assertEquals("examples2", seenInsidePathHandler.get());
        assertNull(LoggingGroupHelper.get(), "PathBasedLoggingGroupHandler must clear ThreadLocal on return");
        assertEquals("examples2", ExchangeLoggingGroupHelper.get(pathExchange));
    }

    private String invokeWithPath(HttpHandler handler,
                                  AtomicReference<String> seenGroup,
                                  String requestPath) throws Exception {
        HttpServerExchange exchange = new HttpServerExchange(null);
        exchange.setRequestPath(requestPath);
        handler.handleRequest(exchange);
        return seenGroup.get();
    }

}
