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
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    private String invokeWithPath(HttpHandler handler,
                                  AtomicReference<String> seenGroup,
                                  String requestPath) throws Exception {
        HttpServerExchange exchange = new HttpServerExchange(null);
        exchange.setRequestPath(requestPath);
        handler.handleRequest(exchange);
        return seenGroup.get();
    }

}
