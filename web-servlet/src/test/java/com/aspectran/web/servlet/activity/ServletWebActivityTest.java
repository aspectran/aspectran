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

import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.test.web.servlet.ServletWebActivityTester;
import com.aspectran.test.web.servlet.ServletWebAspectranTest;
import com.aspectran.test.web.servlet.mock.MockHttpServletRequest;
import com.aspectran.test.web.servlet.mock.MockHttpServletResponse;
import com.aspectran.test.web.servlet.mock.MockPart;
import com.aspectran.test.web.servlet.mock.MockServletContext;
import com.aspectran.utils.json.JsonWriter;
import com.aspectran.web.service.WebService;
import com.aspectran.web.servlet.service.ServletWebService;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test case for ServletWebActivit.
 *
 * <p>Created: 2026. 3. 16.</p>
 */
@ServletWebAspectranTest(rules = "classpath:config/web-test-config.xml")
class ServletWebActivityTest {

    @Test
    void testHello(@NonNull ServletWebActivityTester tester) {
        tester.perform("/hello");
        Assertions.assertEquals("Hello, Web World!", tester.getWrittenResponse());
    }

    @Test
    void testDispatch(@NonNull ServletWebActivityTester tester) {
        tester.perform("/dispatch");
        Assertions.assertEquals("/WEB-INF/jsp/templates/default.jsp",
                tester.getLastRequest().getAttribute("jakarta.servlet.forward.request_uri"));

        Object page = tester.getLastRequest().getAttribute("page");
        assertNotNull(page);
        assertInstanceOf(Map.class, page);
        assertEquals("Welcome to Aspectran Demo Site", ((Map<?, ?>)page).get("headline"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void testParams(@NonNull ServletWebActivityTester tester) {
        Map<String, String> params = Collections.singletonMap("name", "aspectran");
        tester.perform("/test/params", MethodType.GET, params);

        Object echo = tester.getLastRequest().getAttribute("echo");
        assertNotNull(echo);
        assertInstanceOf(Map.class, echo);
        assertEquals("aspectran", ((Map<String, Object>)echo).get("name"));
    }

    @Test
    void testRedirect(@NonNull ServletWebActivityTester tester) {
        tester.perform("/test/redirect");
        Assertions.assertEquals(302, tester.getLastResponse().getStatus());
        Assertions.assertEquals("/hello", tester.getLastResponse().getRedirectLocation());
    }

    @Test
    void testDefaultEncoding(@NonNull ServletWebActivityTester tester) {
        tester.perform("/hello");
        Assertions.assertEquals("utf-8", tester.getLastResponse().getCharacterEncoding());
        Assertions.assertEquals("text/plain", tester.getLastResponse().getContentType());
    }

    @Test
    void testExplicitEncoding(@NonNull ServletWebActivityTester tester) {
        tester.perform("/test/encoding");
        Assertions.assertEquals("iso-8859-1", tester.getLastResponse().getCharacterEncoding());
        Assertions.assertEquals("application/xml", tester.getLastResponse().getContentType());
        String response = tester.getWrittenResponse();
        assertNotNull(response);
        assertTrue(response.contains("<xml>"), "Actual response: [" + response + "]");
        assertTrue(response.contains("<root>hello</root>"), "Actual response: [" + response + "]");
    }

    @Test
    void testMultipart(@NonNull ServletWebActivityTester tester) throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod(MethodType.POST.name());
        request.setRequestURI("/test/multipart");
        request.setContentType("multipart/form-data; boundary=testBoundary");
        request.addPart(new MockPart("param1", "value1".getBytes(StandardCharsets.UTF_8)));

        tester.perform(request);

        String response = tester.getWrittenResponse();
        assertNotNull(response);

        String expected = new JsonWriter(new StringWriter())
                .prettyPrint(true)
                .indentString("  ")
                .nullWritable(false)
                .beginObject()
                .name("echo")
                .beginObject()
                .name("param1")
                .value("value1")
                .endObject()
                .endObject()
                .toString();
        assertEquals(expected, response);
    }

    @Test
    void testMethodOverride(@NonNull ServletWebActivityTester tester) {
        com.aspectran.test.web.servlet.mock.MockHttpServletRequest request1 = new com.aspectran.test.web.servlet.mock.MockHttpServletRequest();
        request1.setMethod(MethodType.POST.name());
        request1.setRequestURI("/test/override");
        request1.setHeader(com.aspectran.web.support.http.HttpHeaders.X_HTTP_METHOD_OVERRIDE, "PATCH");

        tester.perform(request1);
        assertEquals("patched", tester.getWrittenResponse());

        com.aspectran.test.web.servlet.mock.MockHttpServletRequest request2 = new com.aspectran.test.web.servlet.mock.MockHttpServletRequest();
        request2.setMethod(MethodType.POST.name());
        request2.setRequestURI("/test/override");
        request2.setHeader(com.aspectran.web.support.http.HttpHeaders.X_METHOD_OVERRIDE, "PATCH");

        tester.perform(request2);
        assertEquals("patched", tester.getWrittenResponse());
    }

    @Test
    void testStreamingSessionCompleterCalledOnlyWhenStreaming(@NonNull ServletWebActivityTester tester) {
        tester.perform("/hello");
        MockServletContext servletContext = (MockServletContext) tester.getLastRequest().getServletContext();
        WebService webService = ServletWebService.findWebService(servletContext);

        AtomicInteger completedCount = new AtomicInteger();
        Consumer<HttpServletRequest> completer = req -> completedCount.incrementAndGet();
        servletContext.setAttribute(ServletWebService.STREAMING_SESSION_COMPLETER_ATTR_NAME, completer);

        try {
            // Non-streaming activity should not invoke the streaming session completer
            MockHttpServletRequest normalReq = new MockHttpServletRequest();
            normalReq.setServletContext(servletContext);
            ServletWebActivity normalActivity = new ServletWebActivity(webService, normalReq, new MockHttpServletResponse());
            normalActivity.removeCurrentActivity();
            assertEquals(0, completedCount.get());

            // Streaming activity should invoke the streaming session completer once
            MockHttpServletRequest streamReq = new MockHttpServletRequest();
            streamReq.setServletContext(servletContext);
            ServletWebActivity streamActivity = new ServletWebActivity(webService, streamReq, new MockHttpServletResponse()) {
                @Override
                public boolean isStreaming() {
                    return true;
                }
            };
            streamActivity.removeCurrentActivity();
            assertEquals(1, completedCount.get());
        } finally {
            servletContext.removeAttribute(ServletWebService.STREAMING_SESSION_COMPLETER_ATTR_NAME);
        }
    }

}
