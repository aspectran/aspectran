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
package com.aspectran.netty.server.sse;

import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.context.config.AspectranConfig;
import com.aspectran.embed.service.EmbeddedAspectran;
import com.aspectran.netty.server.DefaultNettyServer;
import com.aspectran.netty.server.NettyListenerConfig;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.web.activity.response.sse.SseEmitter;
import io.netty.handler.ssl.ApplicationProtocolConfig;
import io.netty.handler.ssl.ApplicationProtocolNames;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.pkitesting.CertificateBuilder;
import io.netty.pkitesting.X509Bundle;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for the connection idle timeout policy applied to
 * {@link SseEmitter} streams over HTTP/2 (cleartext h2c and TLS ALPN h2).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NettyHttp2SseIdleTest {

    private static final int IDLE_TIMEOUT = 1000;

    private EmbeddedAspectran aspectran;

    private DefaultNettyServer nettyServer;

    private X509Bundle x509Bundle;

    private int h2cPort;

    private int h2TlsPort;

    @BeforeAll
    void ready() throws Exception {
        File configFile = ResourceUtils.getResourceAsFile("config/aspectran-config.apon");
        AspectranConfig aspectranConfig = new AspectranConfig(configFile);
        aspectranConfig.touchContextConfig().addBasePackage("com.aspectran.netty.server.sse");
        aspectran = EmbeddedAspectran.run(aspectranConfig);

        nettyServer = aspectran.getBean("netty.server");
        nettyServer.stop();

        NettyListenerConfig h2cListener = new NettyListenerConfig("127.0.0.1", 0);
        h2cListener.setHttp2(true);

        x509Bundle = new CertificateBuilder()
                .subject("cn=localhost")
                .setIsCertificateAuthority(true)
                .addSanDnsName("localhost")
                .addSanIpAddress("127.0.0.1")
                .buildSelfSigned();
        ApplicationProtocolConfig apc = new ApplicationProtocolConfig(
                ApplicationProtocolConfig.Protocol.ALPN,
                ApplicationProtocolConfig.SelectorFailureBehavior.NO_ADVERTISE,
                ApplicationProtocolConfig.SelectedListenerFailureBehavior.ACCEPT,
                ApplicationProtocolNames.HTTP_2,
                ApplicationProtocolNames.HTTP_1_1);
        SslContext sslContext = SslContextBuilder
                .forServer(x509Bundle.getKeyPair().getPrivate(), x509Bundle.getCertificate())
                .applicationProtocolConfig(apc)
                .build();

        NettyListenerConfig h2TlsListener = new NettyListenerConfig("127.0.0.1", 0);
        h2TlsListener.setSsl(true);
        h2TlsListener.setHttp2(true);
        h2TlsListener.setSslContext(sslContext);

        nettyServer.setListeners(h2cListener, h2TlsListener);
        nettyServer.setIdleTimeout(IDLE_TIMEOUT);
        nettyServer.start();

        h2cPort = h2cListener.getActualPort();
        h2TlsPort = h2TlsListener.getActualPort();
        assertTrue(h2cPort > 0);
        assertTrue(h2TlsPort > 0);
    }

    @AfterAll
    void finish() throws Exception {
        if (nettyServer != null && nettyServer.isRunning()) {
            nettyServer.stop();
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

    private void assertHeartbeatStreamSurvivesIdleTimeout(boolean tls) throws Exception {
        H2SseController controller = aspectran.getBean(H2SseController.class);
        controller.reset();

        HttpClient client = createClient(tls);
        String baseUri = (tls ? "https://127.0.0.1:" + h2TlsPort : "http://127.0.0.1:" + h2cPort);

        // Warm up so that the connection is established (and upgraded for h2c) before streaming
        HttpRequest warmUp = HttpRequest.newBuilder().uri(URI.create(baseUri + "/hello")).GET().build();
        HttpResponse<String> warmUpResponse = client.send(warmUp, HttpResponse.BodyHandlers.ofString());
        assertEquals(HttpClient.Version.HTTP_2, warmUpResponse.version());

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUri + "/h2sse/heartbeat"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, response.version());

        int heartbeats = 0;
        boolean done = false;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.equals(":ping")) {
                    heartbeats++;
                } else if (line.equals("data:done")) {
                    done = true;
                    break;
                }
            }
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(done, "Stream must reach the final event");
        assertTrue(elapsedMillis > IDLE_TIMEOUT * 2L, "Stream ended too early: " + elapsedMillis + " ms");
        assertEquals(H2SseController.HEARTBEAT_COUNT, heartbeats);
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    void testHeartbeatStreamOverH2c() throws Exception {
        assertHeartbeatStreamSurvivesIdleTimeout(false);
    }

    @Test
    void testHeartbeatStreamOverH2Tls() throws Exception {
        assertHeartbeatStreamSurvivesIdleTimeout(true);
    }

    @Test
    void testSilentStreamClosedOverH2Tls() throws Exception {
        H2SseController controller = aspectran.getBean(H2SseController.class);
        controller.reset();

        HttpClient client = createClient(true);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://127.0.0.1:" + h2TlsPort + "/h2sse/silent"))
                .GET()
                .build();

        long started = System.nanoTime();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        assertEquals(HttpClient.Version.HTTP_2, response.version());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertEquals("data:hello", reader.readLine());
            assertEquals("", reader.readLine());
            try {
                assertNull(reader.readLine());
            } catch (IOException e) {
                // The connection is closed (GOAWAY) while the stream is still open
            }
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(elapsedMillis >= IDLE_TIMEOUT - 100, "Closed too early: " + elapsedMillis + " ms");
        assertTrue(controller.completedLatch.await(5, TimeUnit.SECONDS));
    }

    @Component
    @Bean
    public static class H2SseController {

        static final int HEARTBEAT_COUNT = 8;

        volatile CountDownLatch completedLatch = new CountDownLatch(1);

        void reset() {
            completedLatch = new CountDownLatch(1);
        }

        @RequestToGet("/h2sse/heartbeat")
        public SseEmitter heartbeat() {
            SseEmitter emitter = new SseEmitter(0L);
            emitter.onCompletion(() -> completedLatch.countDown());
            Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 0; i < HEARTBEAT_COUNT; i++) {
                        Thread.sleep(IDLE_TIMEOUT / 3);
                        emitter.send(SseEmitter.event().comment("ping"));
                    }
                    emitter.send("done");
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            });
            return emitter;
        }

        @RequestToGet("/h2sse/silent")
        public SseEmitter silent() throws IOException {
            SseEmitter emitter = new SseEmitter(0L);
            emitter.onCompletion(() -> completedLatch.countDown());
            emitter.send("hello");
            return emitter;
        }

    }

}
