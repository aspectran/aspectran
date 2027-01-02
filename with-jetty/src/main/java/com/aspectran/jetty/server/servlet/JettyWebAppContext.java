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
package com.aspectran.jetty.server.servlet;

import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.service.CoreService;
import com.aspectran.jetty.server.session.JettySessionHandler;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import com.aspectran.web.servlet.service.DefaultServletWebService;
import com.aspectran.web.servlet.service.DefaultServletWebServiceBuilder;
import com.aspectran.web.servlet.service.ServletWebService;
import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.ServletContainerInitializer;
import jakarta.servlet.http.HttpServletRequest;
import org.eclipse.jetty.ee.webapp.WebAppClassLoader;
import org.eclipse.jetty.ee11.servlet.ErrorPageErrorHandler;
import org.eclipse.jetty.ee11.servlet.ServletMapping;
import org.eclipse.jetty.ee11.webapp.WebAppContext;
import org.eclipse.jetty.ee11.webapp.WebXmlConfiguration;
import org.eclipse.jetty.ee11.websocket.jakarta.server.config.JakartaWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.util.component.LifeCycle;
import org.eclipse.jetty.util.resource.Resource;
import org.eclipse.jetty.util.resource.ResourceFactory;
import org.eclipse.jetty.util.resource.Resources;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EventListener;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.aspectran.utils.ResourceUtils.CLASSPATH_URL_PREFIX;

/**
 * A custom {@link WebAppContext} that integrates Aspectran's {@link com.aspectran.web.service.WebService}
 * lifecycle with the Jetty server's startup and shutdown process.
 * <p>This class supports "deferred initialization", meaning that the Aspectran {@code WebService}
 * is initialized only after the Jetty server has fully started. This ensures that all server
 * resources are available when the Aspectran application context is being built.
 *
 * <p>Created: 2017. 1. 27.</p>
 */
public class JettyWebAppContext extends WebAppContext implements ActivityContextAware {

    private static final Logger logger = LoggerFactory.getLogger(JettyWebAppContext.class);

    private ActivityContext context;

    private List<JettyErrorPage> errorPages;

    private JettyWebSocketServerContainerInitializer webSocketServerContainerInitializer;

    private MultipartConfigElement multipartConfig;

    private DefaultServletWebService rootWebService;

    private String loggingGroup;

    @NonNull
    private ActivityContext getActivityContext() {
        Assert.state(context != null, "No ActivityContext injected");
        return context;
    }

    @Override
    public void setActivityContext(@NonNull ActivityContext context) {
        this.context = context;
    }

    @Override
    public void setWar(String war) {
        try {
            if (war != null && war.startsWith(CLASSPATH_URL_PREFIX)) {
                String path = war.substring(CLASSPATH_URL_PREFIX.length());
                Resource resource = getResourceFactory().newClassLoaderResource(path);
                setBaseResource(resource);
            } else {
                Path path = getActivityContext().getApplicationAdapter().getRealPath(war);
                if (Files.isDirectory(path)) {
                    Files.createDirectories(path);
                    if (!Files.exists(path)) {
                        throw new IOException("Could not create WAR directory: " + path);
                    }
                }
                super.setWar(path.toString());
            }
        } catch (Exception e) {
            logger.error("Failed to establish WAR for webapp: {}", war, e);
        }
    }

    /**
     * Sets the temporary directory for this web application.
     * @param tempDirectory the path to the temporary directory
     */
    public void setTempDirectory(String tempDirectory) {
        try {
            Path path = getActivityContext().getApplicationAdapter().getRealPath(tempDirectory);
            Files.createDirectories(path);
            if (!Files.isDirectory(path) || !Files.isWritable(path)) {
                throw new IOException("Could not create scratch directory: " + path);
            }
            super.setTempDirectory(path.toFile());
        } catch (Exception e) {
            logger.error("Failed to establish scratch directory: {}", tempDirectory, e);
        }
    }

    @Override
    public void setDefaultsDescriptor(String defaultsDescriptor) {
        Assert.notNull(defaultsDescriptor, "defaultsDescriptor must not be null");
        String path = defaultsDescriptor;
        Resource resource;
        if (path.startsWith(CLASSPATH_URL_PREFIX)) {
            path = path.substring(CLASSPATH_URL_PREFIX.length());
            try {
                ResourceFactory resourceFactory = getResourceFactory();
                resource = resourceFactory.newClassLoaderResource(path);
                if (Resources.missing(resource)) {
                    String pkg = WebXmlConfiguration.class.getPackageName().replace(".", "/") + "/";
                    if (path.startsWith(pkg)) {
                        URL url = WebXmlConfiguration.class.getResource(path.substring(pkg.length()));
                        if (url != null) {
                            URI uri = url.toURI();
                            resource = resourceFactory.newResource(uri);
                        }
                    }
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid default descriptor: " + defaultsDescriptor, e);
            }
        } else {
            path = getActivityContext().getApplicationAdapter().getRealPath(path).toString();
            resource = getResourceFactory().newResource(path);
        }
        if (Resources.isReadableFile(resource)) {
            super.setDefaultsDescriptor(path);
        } else {
            throw new IllegalArgumentException("Unable to locate default descriptor: " + defaultsDescriptor);
        }
    }

    /**
     * Sets context initialization parameters.
     * @param initParams a map of initialization parameters
     */
    public void setInitParams(Map<String, String> initParams) {
        if (initParams != null) {
            for (Map.Entry<String, String> entry : initParams.entrySet()) {
                setInitParameter(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * Sets the servlet listeners.
     * @param jettyListeners an array of Jetty listeners
     */
    public void setListeners(JettyListener[] jettyListeners) {
        if (jettyListeners != null) {
            for (JettyListener jettyListener : jettyListeners) {
                getServletHandler().addListener(jettyListener);
            }
        }
    }

    /**
     * Sets standard servlet event listeners.
     * @param eventListeners an array of event listeners
     */
    public void setWebListeners(EventListener[] eventListeners) {
        if (eventListeners != null) {
            for (EventListener eventListener : eventListeners) {
                addEventListener(eventListener);
            }
        }
    }

    /**
     * Returns the multipart configuration for this context.
     * @return the multipart configuration
     */
    public MultipartConfigElement getMultipartConfig() {
        return multipartConfig;
    }

    /**
     * Sets the default multipart configuration for servlets in this context.
     * @param multipartConfig the multipart configuration
     */
    public void setMultipartConfig(MultipartConfigElement multipartConfig) {
        this.multipartConfig = multipartConfig;
    }

    /**
     * Sets the servlets for this context.
     * @param servlets an array of Jetty servlets
     */
    public void setServlets(JettyServlet[] servlets) {
        if (servlets != null) {
            for (JettyServlet servlet : servlets) {
                if (servlet.getMultipartConfig() == null && multipartConfig != null) {
                    servlet.setMultipartConfig(multipartConfig);
                }
                getServletHandler().addServlet(servlet);
                ServletMapping mapping = new ServletMapping();
                mapping.setServletName(servlet.getName());
                mapping.setPathSpecs(servlet.getMappings());
                getServletHandler().addServletMapping(mapping);
            }
        }
    }

    /**
     * Sets the filters for this context.
     * @param jettyFilters an array of Jetty filters
     */
    public void setFilters(JettyFilter[] jettyFilters) {
        if (jettyFilters != null) {
            for (JettyFilter jettyFilter : jettyFilters) {
                getServletHandler().addFilter(jettyFilter);
                if (jettyFilter.getUrlMappings() != null) {
                    for (JettyFilterUrlMapping urlMapping : jettyFilter.getUrlMappings()) {
                        getServletHandler().addFilterMapping(urlMapping);
                    }
                }
                if (jettyFilter.getServletMappings() != null) {
                    for (JettyFilterServletMapping servletMapping : jettyFilter.getServletMappings()) {
                        getServletHandler().addFilterMapping(servletMapping);
                    }
                }
            }
        }
    }

    /**
     * Sets the error page mappings for this context.
     * @param errorPages an array of error page configurations
     */
    public void setErrorPages(JettyErrorPage[] errorPages) {
        if (errorPages != null && errorPages.length > 0) {
            this.errorPages = Arrays.asList(errorPages);
        } else {
            this.errorPages = null;
        }
    }

    /**
     * Sets the servlet container initializers.
     * @param servletContainerInitializers an array of initializers
     */
    public void setServletContainerInitializers(ServletContainerInitializer[] servletContainerInitializers) {
        Assert.notNull(servletContainerInitializers, "servletContainerInitializers must not be null");
        for (ServletContainerInitializer initializer : servletContainerInitializers) {
            addServletContainerInitializer(initializer);
        }
    }

    /**
     * Sets the WebSocket server container initializer.
     * @param webSocketServerContainerInitializer the WebSocket initializer
     */
    public void setWebSocketServerContainerInitializer(JettyWebSocketServerContainerInitializer webSocketServerContainerInitializer) {
        this.webSocketServerContainerInitializer = webSocketServerContainerInitializer;
    }

    /**
     * Performs deferred initialization of the Aspectran WebService.
     * This method is called after the Jetty server has started, ensuring that the
     * servlet context is fully available.
     * @param server the parent Jetty server instance
     */
    public void deferredInitialize(Server server) {
        WebAppClassLoader webAppClassLoader = new WebAppClassLoader(getActivityContext().getClassLoader(), this);
        setClassLoader(webAppClassLoader);

        if (errorPages != null) {
            ErrorPageErrorHandler errorHandler = new ErrorPageErrorHandler();
            for (JettyErrorPage errorPage : errorPages) {
                if (StringUtils.hasText(errorPage.getLocation())) {
                    if (errorPage.getErrorCode() != null) {
                        if (errorPage.getToErrorCode() != null) {
                            errorHandler.addErrorPage(errorPage.getErrorCode(), errorPage.getToErrorCode(), errorPage.getLocation());
                        } else {
                            errorHandler.addErrorPage(errorPage.getErrorCode(), errorPage.getLocation());
                        }
                    } else if (errorPage.getExceptionType() != null) {
                        errorHandler.addErrorPage(errorPage.getExceptionType(), errorPage.getLocation());
                    }
                }
            }
            setErrorHandler(errorHandler);
        }

        if (webSocketServerContainerInitializer != null) {
            JakartaWebSocketServletContainerInitializer.configure(this,
                    (servletContext, serverContainer)
                        -> webSocketServerContainerInitializer.customize(serverContainer));
        }

        // Create a root web service
        CoreService masterService = getActivityContext().getMasterService();
        rootWebService = DefaultServletWebServiceBuilder.build(getServletContext(), masterService);
        if (getSessionHandler() instanceof JettySessionHandler jettySessionHandler) {
            Consumer<HttpServletRequest> completer = jettySessionHandler::completeActiveSession;
            getServletContext().setAttribute(ServletWebService.STREAMING_SESSION_COMPLETER_ATTR_NAME, completer);
        }
        if (rootWebService.isOrphan()) {
            server.addEventListener(new LifeCycle.Listener() {
                @Override
                public void lifeCycleStarted(LifeCycle event) {
                    try {
                        rootWebService.getServiceLifeCycle().start();
                    } catch (Exception e) {
                        logger.error("Failed to start root web service", e);
                        throw new RuntimeException(e);
                    }
                }
            });
        }
    }

    /**
     * Returns the explicit logging group name configured for this web application context.
     * @return the logging group name, or {@code null} if not explicitly set
     */
    @Nullable
    public String getLoggingGroup() {
        return loggingGroup;
    }

    /**
     * Sets the logging group name for this web application context.
     * @param loggingGroup the logging group name
     */
    public void setLoggingGroup(@Nullable String loggingGroup) {
        this.loggingGroup = loggingGroup;
    }

    /**
     * Resolves the effective logging group name for this web application context.
     * <p>Checks the explicit {@link #getLoggingGroup()}, then the underlying
     * {@link DefaultServletWebService}'s context name or {@link ActivityContext} name,
     * and finally falls back to the non-root context path without the leading slash.</p>
     * @return the resolved logging group name, or {@code null} if none applies
     */
    @Nullable
    public String resolveLoggingGroup() {
        if (StringUtils.hasText(loggingGroup)) {
            return loggingGroup;
        }
        if (rootWebService != null) {
            if (StringUtils.hasText(rootWebService.getContextName())) {
                return rootWebService.getContextName();
            }
            if (rootWebService.getActivityContext() != null &&
                    StringUtils.hasText(rootWebService.getActivityContext().getName())) {
                return rootWebService.getActivityContext().getName();
            }
        }
        String cp = getContextPath();
        if (StringUtils.hasText(cp) && !"/".equals(cp)) {
            return (cp.startsWith("/") ? cp.substring(1) : cp);
        }
        return null;
    }

    /**
     * Performs deferred disposal of the Aspectran WebService.
     * This method is called when the server is shutting down.
     */
    public void deferredDispose() {
        if (rootWebService != null) {
            if (rootWebService.isActive()) {
                rootWebService.stop();
            }
            rootWebService.withdraw();
            rootWebService = null;
        }
    }

}
