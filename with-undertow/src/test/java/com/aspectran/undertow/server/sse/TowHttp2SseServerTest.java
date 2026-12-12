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
package com.aspectran.undertow.server.sse;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.core.context.config.WebConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.undertow.server.DefaultTowServer;
import com.aspectran.undertow.server.HttpListenerConfig;
import com.aspectran.undertow.server.HttpsListenerConfig;
import com.aspectran.undertow.server.TowOptions;
import com.aspectran.undertow.server.handler.LightRequestHandlerFactory;
import com.aspectran.undertow.server.handler.encoding.ContentEncodingPredicates;
import com.aspectran.undertow.server.handler.encoding.EncodingHandlerWrapper;
import com.aspectran.web.activity.response.sse.SseEmitter;
import io.netty.pkitesting.CertificateBuilder;
import io.netty.pkitesting.X509Bundle;
import io.undertow.Undertow;
import io.undertow.server.HandlerWrapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for non-blocking {@link SseEmitter} streaming on Undertow over HTTP/2
 * (cleartext h2c and TLS ALPN h2).
 *
 * <p>Created: 2026-12-12</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TowHttp2SseServerTest {

    private EmbeddedAspectran aspectran;

    private DefaultTowServer towServer;

    private X509Bundle x509Bundle;

    private int h2cPort;

    private int h2TlsPort;

    @BeforeAll
    void ready() throws Exception {
        AspectranConfig rootConfig = new AspectranConfig();
        rootConfig.touchContextConfig().addBasePackage("com.aspectran.undertow.server.sse");
        WebConfig webConfig = rootConfig.touchWebConfig();
        webConfig.setUriDecoding("utf-8");
        webConfig.touchAcceptableConfig().addIncludePattern("/**");

        aspectran = EmbeddedAspectran.run(rootConfig);

        EncodingHandlerWrapper encodingWrapper = new EncodingHandlerWrapper();
        encodingWrapper.setEncodingProviders("gzip");
        ContentEncodingPredicates predicates = new ContentEncodingPredicates();
        predicates.setMediaTypes(new String[] { "text/plain", "application/json" });
        encodingWrapper.setEncodingPredicates(predicates);

        LightRequestHandlerFactory handlerFactory = new LightRequestHandlerFactory();
        handlerFactory.setActivityContext(aspectran.getBean(H2SseController.class).activityContext);
        handlerFactory.setHandlerChainWrappers(new HandlerWrapper[] { encodingWrapper });

        TowOptions serverOptions = new TowOptions();
        serverOptions.setEnableHttp2(true);

        HttpListenerConfig httpListener = new HttpListenerConfig();
        httpListener.setHost("127.0.0.1");
        httpListener.setPort(0);

        x509Bundle = new CertificateBuilder()
                .subject("cn=localhost")
                .setIsCertificateAuthority(true)
                .addSanDnsName("localhost")
                .addSanIpAddress("127.0.0.1")
                .buildSelfSigned();

        HttpsListenerConfig httpsListener = new HttpsListenerConfig();
        httpsListener.setHost("127.0.0.1");
        httpsListener.setPort(0);
        httpsListener.setKeyManagers(x509Bundle.toKeyManagerFactory().getKeyManagers());

        towServer = new DefaultTowServer();
        towServer.setServerOptions(serverOptions);
        towServer.setHttpListeners(httpListener);
        towServer.setHttpsListeners(httpsListener);
        towServer.setRequestHandlerFactory(handlerFactory);
        towServer.start();

        Undertow undertow = towServer.getUndertow();
        for (Undertow.ListenerInfo listenerInfo : undertow.getListenerInfo()) {
            if (listenerInfo.getAddress() instanceof InetSocketAddress inetSocketAddress) {
                if ("http".equals(listenerInfo.getProtcol())) {
                    h2cPort = inetSocketAddress.getPort();
                } else if ("https".equals(listenerInfo.getProtcol())) {
                    h2TlsPort = inetSocketAddress.getPort();
                }
            }
        }
        assertTrue(h2cPort > 0);
        assertTrue(h2TlsPort > 0);
    }

    @AfterAll
    void finish() throws Exception {
        if (towServer != null && towServer.isRunning()) {
            towServer.stop();
        }
        if (aspectran != null) {
            aspectran.destroy();
        }
    }

    private HttpClient createClient(boolean tls) throws Exception {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(5));
        if (tls) {
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[] { x509Bundle.toTrustManager() }, new SecureRandom());
            builder.sslContext(sslContext);
        }
        return builder.build();
    }

    private void assertSseStreamOverHttp2(boolean tls) throws Exception {
        H2SseController.reset();

        HttpClient client = createClient(tls);
        String baseUri = (tls ? "https://127.0.0.1:" + h2TlsPort : "http://127.0.0.1:" + h2cPort);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUri + "/h2sse/stream"))
                .header("Accept", "text/event-stream")
                .header("Accept-Encoding", "gzip")
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, response.version());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:connected", reader.readLine());
            assertEquals("data:ok", reader.readLine());
            assertEquals("", reader.readLine());

            H2SseController.proceedLatch.countDown();

            assertEquals("id:1", reader.readLine());
            assertEquals("event:message", reader.readLine());
            assertEquals("data:{\"protocol\":\"h2\"}", reader.readLine());
            assertEquals("", reader.readLine());
            assertNull(reader.readLine());
        }

        assertTrue(H2SseController.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testSseOverH2c() throws Exception {
        assertSseStreamOverHttp2(false);
    }

    @Test
    void testSseOverH2Tls() throws Exception {
        assertSseStreamOverHttp2(true);
    }

    @Test
    void testStreamResetIsolationOverH2Tls() throws Exception {
        H2SseController.reset();

        HttpClient client = createClient(true);
        String baseUri = "https://127.0.0.1:" + h2TlsPort;

        HttpRequest healthyReq = HttpRequest.newBuilder()
                .uri(URI.create(baseUri + "/h2sse/stream"))
                .GET()
                .build();
        HttpRequest abortReq = HttpRequest.newBuilder()
                .uri(URI.create(baseUri + "/h2sse/abort"))
                .GET()
                .build();

        HttpResponse<InputStream> healthyRes = client.send(healthyReq, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> abortRes = client.send(abortReq, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, healthyRes.statusCode());
        assertEquals(200, abortRes.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, healthyRes.version());
        assertEquals(HttpClient.Version.HTTP_2, abortRes.version());

        try (BufferedReader healthyReader = new BufferedReader(
                     new InputStreamReader(healthyRes.body(), StandardCharsets.UTF_8));
             BufferedReader abortReader = new BufferedReader(
                     new InputStreamReader(abortRes.body(), StandardCharsets.UTF_8))) {
            assertEquals("event:connected", healthyReader.readLine());
            assertEquals("data:ok", healthyReader.readLine());
            assertEquals("", healthyReader.readLine());

            assertEquals("data:before-abort", abortReader.readLine());
            assertEquals("", abortReader.readLine());

            H2SseController.proceedLatch.countDown();

            try {
                abortReader.readLine();
            } catch (IOException expected) {
                // RST_STREAM on the aborted stream
            }

            // The sibling stream on the same HTTP/2 connection must remain unaffected
            assertEquals("id:1", healthyReader.readLine());
            assertEquals("event:message", healthyReader.readLine());
            assertEquals("data:{\"protocol\":\"h2\"}", healthyReader.readLine());
            assertEquals("", healthyReader.readLine());
            assertNull(healthyReader.readLine());
        }

        assertTrue(H2SseController.completedLatch.await(5, TimeUnit.SECONDS));
        assertTrue(H2SseController.abortedLatch.await(5, TimeUnit.SECONDS));
    }

    @Component
    @Bean
    public static class H2SseController implements ActivityContextAware {

        ActivityContext activityContext;
        static volatile CountDownLatch proceedLatch = new CountDownLatch(1);
        static volatile CountDownLatch completedLatch = new CountDownLatch(1);
        static volatile CountDownLatch abortedLatch = new CountDownLatch(1);

        @Override
        public void setActivityContext(ActivityContext context) {
            this.activityContext = context;
        }

        static void reset() {
            proceedLatch = new CountDownLatch(1);
            completedLatch = new CountDownLatch(1);
            abortedLatch = new CountDownLatch(1);
        }

        @RequestToGet("/h2sse/stream")
        public SseEmitter stream() throws IOException {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send(SseEmitter.event().name("connected").data("ok"));

            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        emitter.send(SseEmitter.event()
                                .id("1")
                                .name("message")
                                .data(Map.of("protocol", "h2")));
                        emitter.complete();
                    }
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet("/h2sse/abort")
        public SseEmitter abort() throws IOException {
            SseEmitter emitter = new SseEmitter(5000L);
            emitter.onCompletion(() -> abortedLatch.countDown());
            emitter.send("before-abort");

            Thread.ofVirtual().start(() -> {
                try {
                    if (proceedLatch.await(5, TimeUnit.SECONDS)) {
                        emitter.completeWithError(new IllegalStateException("abort stream"));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            return emitter;
        }

    }

}
