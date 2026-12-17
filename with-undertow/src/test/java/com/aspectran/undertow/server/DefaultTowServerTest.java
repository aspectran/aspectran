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
package com.aspectran.undertow.server;

import com.aspectran.core.activity.Translet;
import com.aspectran.core.component.session.SessionManager;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.utils.FileCopyUtils;
import com.aspectran.utils.ResourceUtils;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpHead;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static com.aspectran.core.context.config.AspectranConfig.BASE_PATH_PROPERTY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DefaultTowServerTest {

    private EmbeddedAspectran aspectran;

    @BeforeAll
    void ready() throws Exception {
        File root = new File("target/app");
        String basePath = root.getCanonicalPath();
        System.setProperty(BASE_PATH_PROPERTY, basePath); // for logback
        FileCopyUtils.copyDirectory(ResourceUtils.getResourceAsFile("webroot"), new File(root, "webroot"));

        File configFile = ResourceUtils.getResourceAsFile("config/aspectran-config.apon");
        AspectranConfig aspectranConfig = new AspectranConfig(configFile);
        aspectranConfig.touchContextConfig().setBasePath(basePath);

        aspectran = EmbeddedAspectran.run(aspectranConfig);
        aspectran.translate("undertow start");
    }

    @AfterAll
    void finish() {
        if (aspectran != null) {
            aspectran.translate("undertow stop");
            aspectran.destroy();
        }
    }

    @Test
    void testHello() throws IOException {
        Translet translet = aspectran.translate("/hello");
        String result1 = translet.getWrittenResponse();
        String result2;

        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpGet request = new HttpGet("http://127.0.0.1:8098/hello_jsp");
            result2 = httpClient.execute(request, response -> EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8, 65536).trim());
        }

        assertEquals(result1, result2);
    }

    @Test
    void testHeadRequest() throws IOException {
        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpHead request = new HttpHead("http://127.0.0.1:8098/hello_jsp");
            httpClient.execute(request, response -> {
                assertEquals(200, response.getCode());
                Header contentLengthHeader = response.getFirstHeader("Content-Length");
                assertNotNull(contentLengthHeader, "Content-Length header should be present on HEAD response");
                assertTrue(Long.parseLong(contentLengthHeader.getValue()) > 0);
                return null;
            });
        }
    }

    @Test
    void testTowServerSessionManagerLookup() {
        TowServer towServer = aspectran.getBean(TowServer.class);
        assertNotNull(towServer);
        Map<String, SessionManager> allSessionManagers = towServer.getAllSessionManagers();
        assertNotNull(allSessionManagers);
        assertFalse(allSessionManagers.isEmpty());
        assertTrue(allSessionManagers.containsKey("root"));
        assertNotNull(allSessionManagers.get("root"));
        assertSame(towServer.getSessionManager(), allSessionManagers.get("root"));
    }

    @Test
    void testDestroyWithoutStart() {
        DefaultTowServer server = new DefaultTowServer();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(server::destroy);
        org.junit.jupiter.api.Assertions.assertFalse(server.hasHandler());
    }

}
