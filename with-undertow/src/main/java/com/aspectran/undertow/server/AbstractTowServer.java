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

import com.aspectran.core.component.session.SessionManager;
import com.aspectran.undertow.server.handler.RequestHandlerFactory;
import com.aspectran.undertow.server.session.TowSessionManager;
import com.aspectran.utils.Assert;
import com.aspectran.utils.lifecycle.AbstractLifeCycle;
import io.undertow.Undertow;
import io.undertow.server.HttpHandler;
import io.undertow.server.handlers.GracefulShutdownHandler;
import io.undertow.server.handlers.ProxyPeerAddressHandler;
import io.undertow.servlet.api.Deployment;
import io.undertow.servlet.api.DeploymentManager;
import io.undertow.servlet.api.ServletContainer;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xnio.Option;
import org.xnio.OptionMap;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Abstract base class for {@link TowServer} implementations.
 * <p>This class provides the fundamental infrastructure for an embedded Undertow server,
 * managing its lifecycle and configuration via an {@link Undertow.Builder}. It offers
 * setters for common server options like listeners, threads, and buffers, which can be
 * configured in a bean-style manner.</p>
 *
 * <p>Created: 11/25/23</p>
 */
public abstract class AbstractTowServer extends AbstractLifeCycle implements TowServer {

    private static final Logger logger = LoggerFactory.getLogger(AbstractTowServer.class);

    private final Undertow.Builder builder = Undertow.builder();

    private boolean autoStart = true;

    private boolean shutdownGracefully = true;

    private int shutdownTimeoutSecs;

    private boolean proxyAddressForwarding;

    private RequestHandlerFactory requestHandlerFactory;

    private HttpHandler handler;

    /**
     * Returns whether the server should start automatically when the context is initialized.
     * @return true if auto-start is enabled
     */
    protected boolean isAutoStart() {
        return autoStart;
    }

    /**
     * Sets whether the server should start automatically.
     * @param autoStart true to enable auto-start
     */
    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    /**
     * Returns whether to attempt a graceful shutdown.
     * @return true if graceful shutdown is enabled
     */
    protected boolean isShutdownGracefully() {
        return shutdownGracefully;
    }

    /**
     * Sets whether to attempt a graceful shutdown.
     * @param shutdownGracefully true to enable graceful shutdown
     */
    public void setShutdownGracefully(boolean shutdownGracefully) {
        this.shutdownGracefully = shutdownGracefully;
    }

    /**
     * Returns the timeout in seconds for a graceful shutdown.
     * @return the shutdown timeout in seconds
     */
    protected int getShutdownTimeoutSecs() {
        return shutdownTimeoutSecs;
    }

    /**
     * Sets the timeout in seconds for a graceful shutdown.
     * @param shutdownTimeoutSecs the shutdown timeout in seconds
     */
    public void setShutdownTimeoutSecs(int shutdownTimeoutSecs) {
        this.shutdownTimeoutSecs = shutdownTimeoutSecs;
    }

    /**
     * Returns whether proxy address forwarding headers (X-Forwarded-*) are trusted.
     * @return true if proxy address forwarding is enabled; false otherwise
     */
    public boolean isProxyAddressForwarding() {
        return proxyAddressForwarding;
    }

    /**
     * Sets whether proxy address forwarding headers (X-Forwarded-*) are trusted.
     * @param proxyAddressForwarding true to enable proxy address forwarding; false otherwise
     */
    public void setProxyAddressForwarding(boolean proxyAddressForwarding) {
        this.proxyAddressForwarding = proxyAddressForwarding;
    }

    /**
     * A utility method to set a Java system property.
     * @param key the property key
     * @param value the property value
     */
    public void setSystemProperty(String key, String value) {
        System.setProperty(key, value);
    }

    /**
     * Adds HTTP listeners to the server.
     * @param httpListenerConfigs an array of HTTP listener configurations
     */
    public void setHttpListeners(HttpListenerConfig... httpListenerConfigs) {
        Assert.notNull(httpListenerConfigs, "httpListenerConfigs must not be null");
        for (HttpListenerConfig listenerConfig : httpListenerConfigs) {
            builder.addListener(listenerConfig.getListenerBuilder());
        }
    }

    /**
     * Adds HTTPS listeners to the server.
     * @param httpsListenerConfigs an array of HTTPS listener configurations
     * @throws IOException if an SSL context cannot be created
     */
    public void setHttpsListeners(HttpsListenerConfig... httpsListenerConfigs) throws IOException {
        Assert.notNull(httpsListenerConfigs, "httpsListenerConfigs must not be null");
        for (HttpsListenerConfig listenerConfig : httpsListenerConfigs) {
            builder.addListener(listenerConfig.getListenerBuilder());
        }
    }

    /**
     * Adds AJP listeners to the server.
     * @param ajpListenerConfigs an array of AJP listener configurations
     */
    public void setAjpListeners(AjpListenerConfig... ajpListenerConfigs) {
        Assert.notNull(ajpListenerConfigs, "ajpListenerConfigs must not be null");
        for (AjpListenerConfig listenerConfig : ajpListenerConfigs) {
            builder.addListener(listenerConfig.getListenerBuilder());
        }
    }

    /**
     * Sets the buffer size for the server.
     * @param bufferSize the buffer size in bytes
     */
    public void setBufferSize(int bufferSize) {
        builder.setBufferSize(bufferSize);
    }

    /**
     * Sets the number of I/O threads.
     * @param ioThreads the number of I/O threads
     */
    public void setIoThreads(int ioThreads) {
        builder.setIoThreads(ioThreads);
    }

    /**
     * Sets the number of worker threads.
     * @param workerThreads the number of worker threads
     */
    public void setWorkerThreads(int workerThreads) {
        builder.setWorkerThreads(workerThreads);
    }

    /**
     * Sets whether to use direct buffers.
     * @param directBuffers true to use direct buffers
     */
    public void setDirectBuffers(boolean directBuffers) {
        builder.setDirectBuffers(directBuffers);
    }

    /**
     * Sets a low-level server option.
     * @param option the XNIO option
     * @param value the option value
     * @param <T> the type of the option value
     */
    public <T> void setServerOption(Option<T> option, T value) {
        builder.setServerOption(option, value);
    }

    /**
     * Sets a low-level socket option.
     * @param option the XNIO option
     * @param value the option value
     * @param <T> the type of the option value
     */
    public <T> void setSocketOption(Option<T> option, T value) {
        builder.setSocketOption(option, value);
    }

    /**
     * Sets a low-level worker option.
     * @param option the XNIO option
     * @param value the option value
     * @param <T> the type of the option value
     */
    public <T> void setWorkerOption(Option<T> option, T value) {
        builder.setWorkerOption(option, value);
    }

    /**
     * Sets multiple server options from a {@link TowOptions} object.
     * @param options the server options to set
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setServerOptions(TowOptions options) {
        if (options != null) {
            OptionMap optionMap = options.getOptionMap();
            for (Option option : optionMap) {
                builder.setServerOption(option, optionMap.get(option));
            }
        }
    }

    /**
     * Sets multiple socket options from a {@link TowOptions} object.
     * @param options the socket options to set
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setSocketOptions(TowOptions options) {
        if (options != null) {
            OptionMap optionMap = options.getOptionMap();
            for (Option option : optionMap) {
                builder.setSocketOption(option, optionMap.get(option));
            }
        }
    }

    /**
     * Sets multiple worker options from a {@link TowOptions} object.
     * @param options the worker options to set
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setWorkerOptions(TowOptions options) {
        if (options != null) {
            OptionMap optionMap = options.getOptionMap();
            for (Option option : optionMap) {
                builder.setWorkerOption(option, optionMap.get(option));
            }
        }
    }

    /**
     * Returns the factory used to create the root HTTP handler.
     * @return the request handler factory
     */
    protected RequestHandlerFactory getRequestHandlerFactory() {
        Assert.state(requestHandlerFactory != null, "requestHandlerFactory is not set");
        return requestHandlerFactory;
    }

    /**
     * Sets the factory used to create the root HTTP handler.
     * @param requestHandlerFactory the request handler factory
     */
    public void setRequestHandlerFactory(RequestHandlerFactory requestHandlerFactory) {
        this.requestHandlerFactory = requestHandlerFactory;
    }

    /**
     * Builds the final {@link Undertow} server instance.
     * <p>This method creates the root handler, wraps it in a {@link GracefulShutdownHandler}
     * if enabled, and constructs the server.</p>
     * @return the configured Undertow server instance
     * @throws Exception if an error occurs during handler creation
     */
    protected Undertow buildServer() throws Exception {
        HttpHandler handler = getRequestHandlerFactory().createHandler();
        if (isProxyAddressForwarding()) {
            handler = new ProxyPeerAddressHandler(handler);
        }
        if (isShutdownGracefully()) {
            handler = new GracefulShutdownHandler(handler);
        }

        this.handler = handler;

        builder.setHandler(handler);
        return builder.build();
    }

    /**
     * Returns whether the root {@link HttpHandler} is set.
     * @return true if the root HTTP handler is set
     */
    public boolean hasHandler() {
        return (handler != null);
    }

    /**
     * Returns the root {@link HttpHandler} for the server.
     * @return the root HTTP handler
     */
    protected HttpHandler getHandler() {
        Assert.state(handler != null, "handler is not set");
        return handler;
    }

    /**
     * Initiates the server shutdown process.
     * <p>If graceful shutdown is enabled, it will wait for active requests to complete.
     * Otherwise, it disposes of resources immediately.</p>
     */
    protected void shutdown() {
        HttpHandler rootHandler = this.handler;
        this.handler = null;
        if (rootHandler instanceof GracefulShutdownHandler shutdownHandler) {
            // Step 1: Reject new incoming requests
            shutdownHandler.shutdown();

            // Step 1.5: Close long-lived streaming responses (e.g. SSE) so awaitShutdown does not hang
            if (requestHandlerFactory != null) {
                requestHandlerFactory.prepareShutdown();
            }

            // Step 2: Register a listener to dispose of contexts after all active requests complete
            shutdownHandler.addShutdownListener(shutdownSuccessful -> {
                try {
                    if (requestHandlerFactory != null) {
                        requestHandlerFactory.dispose();
                    }
                } catch (Exception e) {
                    logger.error("TowServer shutdown failed", e);
                }
            });

            // Step 3: Await completion of in-flight requests (graceful drain)
            try {
                if (getShutdownTimeoutSecs() > 0) {
                    boolean result = shutdownHandler.awaitShutdown(getShutdownTimeoutSecs() * 1000L);
                    if (!result) {
                        logger.warn("Undertow server did not shut down gracefully within {} seconds. " +
                                "Proceeding with forceful shutdown", getShutdownTimeoutSecs());
                    }
                } else {
                    shutdownHandler.awaitShutdown();
                }
            } catch (Exception ex) {
                logger.error("Unable to gracefully stop Undertow server");
            }
        } else if (requestHandlerFactory != null) {
            // Forceful shutdown: dispose of contexts immediately without waiting
            try {
                requestHandlerFactory.dispose();
            } catch (Exception e) {
                logger.error("TowServer shutdown failed", e);
            }
        }
    }

    @Override
    public DeploymentManager getDeploymentManager(String deploymentName) {
        ServletContainer container = getRequestHandlerFactory().getServletContainer();
        if (container == null) {
            return null;
        }
        if (deploymentName == null || deploymentName.isEmpty() || "/".equals(deploymentName) || "root".equalsIgnoreCase(deploymentName)) {
            DeploymentManager manager = container.getDeploymentByPath("/");
            if (manager != null) {
                return manager;
            }
            if (container.listDeployments().size() == 1) {
                return container.getDeployment(container.listDeployments().iterator().next());
            }
            return null;
        }
        DeploymentManager manager = container.getDeployment(deploymentName);
        if (manager == null) {
            String path = (deploymentName.startsWith("/") ? deploymentName : "/" + deploymentName);
            manager = container.getDeploymentByPath(path);
        }
        return manager;
    }

    @Override
    public DeploymentManager getDeploymentManagerByPath(String path) {
        Assert.notNull(path, "path must not be null");
        ServletContainer container = getRequestHandlerFactory().getServletContainer();
        if (container == null) {
            return null;
        }
        String normalized = (path.startsWith("/") ? path : "/" + path);
        DeploymentManager manager = container.getDeploymentByPath(normalized);
        if (manager == null && !normalized.equals(path)) {
            manager = container.getDeploymentByPath(path);
        }
        return manager;
    }

    @Override
    public Map<String, SessionManager> getAllSessionManagers() {
        if (requestHandlerFactory == null) {
            return Collections.emptyMap();
        }
        Map<String, SessionManager> sessionManagers = new LinkedHashMap<>();
        ServletContainer container = requestHandlerFactory.getServletContainer();
        for (String deploymentName : container.listDeployments()) {
            DeploymentManager deploymentManager = container.getDeployment(deploymentName);
            if (deploymentManager != null) {
                SessionManager sessionManager = getSessionManager(deploymentManager);
                if (sessionManager != null) {
                    sessionManagers.put(deploymentName, sessionManager);
                }
            }
        }
        return (sessionManagers.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(sessionManagers));
    }

    /**
     * Retrieves the Aspectran {@link SessionManager} for the root context.
     * @return the session manager, or {@code null} if not found
     */
    @Override
    public SessionManager getSessionManager() {
        return getSessionManager((String)null);
    }

    @Override
    public SessionManager getSessionManager(String deploymentName) {
        DeploymentManager deploymentManager = getDeploymentManager(deploymentName);
        return (deploymentManager != null ? getSessionManager(deploymentManager) : null);
    }

    @Override
    public SessionManager getSessionManagerByPath(String path) {
        DeploymentManager deploymentManager = getDeploymentManagerByPath(path);
        return (deploymentManager != null ? getSessionManager(deploymentManager) : null);
    }

    /**
     * Retrieves the Aspectran {@link SessionManager} from an Undertow {@link DeploymentManager}.
     * @param deploymentManager the deployment manager for a specific web application
     * @return the Aspectran session manager, or {@code null} if not applicable
     */
    @Nullable
    private SessionManager getSessionManager(@NonNull DeploymentManager deploymentManager) {
        Deployment deployment = deploymentManager.getDeployment();
        if (deployment != null) {
            io.undertow.server.session.SessionManager sessionManager = deployment.getSessionManager();
            if (sessionManager instanceof TowSessionManager towSessionManager) {
                return towSessionManager.getSessionManager();
            }
        }
        return null;
    }

    @Override
    public int getActivePort() {
        if (isRunning()) {
            Undertow undertow = getUndertow();
            if (undertow != null) {
                for (Undertow.ListenerInfo listenerInfo : undertow.getListenerInfo()) {
                    // Note: Undertow has a typo in the method name 'getProtcol'
                    if ("http".equals(listenerInfo.getProtcol()) || "https".equals(listenerInfo.getProtcol())) {
                        if (listenerInfo.getAddress() instanceof InetSocketAddress inetSocketAddress) {
                            return inetSocketAddress.getPort();
                        }
                    }
                }
            }
        }
        return -1;
    }

}
