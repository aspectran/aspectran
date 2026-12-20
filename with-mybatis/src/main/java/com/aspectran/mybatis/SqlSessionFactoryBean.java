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
package com.aspectran.mybatis;

import com.aspectran.core.adapter.ApplicationAdapter;
import com.aspectran.core.component.bean.BeanRegistry;
import com.aspectran.core.component.bean.ablility.InitializableFactoryBean;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.component.bean.aware.ApplicationAdapterAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.mybatis.auditing.AuditingHandler;
import com.aspectran.mybatis.auditing.AuditingInterceptor;
import com.aspectran.mybatis.auditing.AuditorAware;
import com.aspectran.mybatis.auditing.DateTimeProvider;
import com.aspectran.mybatis.mapper.MapperScanner;
import com.aspectran.mybatis.metrics.MyBatisQueryMonitorInterceptor;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassUtils;
import com.aspectran.utils.ResourceUtils;
import com.aspectran.utils.wildcard.WildcardMatcher;
import com.aspectran.utils.wildcard.WildcardPattern;
import org.apache.ibatis.builder.xml.XMLConfigBuilder;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.executor.ErrorContext;
import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.defaults.DefaultSqlSessionFactory;
import org.apache.ibatis.transaction.TransactionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.type.TypeHandler;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static com.aspectran.utils.ResourceUtils.CLASSPATH_URL_PREFIX;

/**
 * {@link com.aspectran.core.component.bean.ablility.FactoryBean} that creates
 * a MyBatis {@link SqlSessionFactory}.
 *
 * <p>This is the standard way to configure a shared MyBatis {@code SqlSessionFactory}
 * within an Aspectran application context. It supports configuration via an
 * XML config file, a direct {@link Configuration} object, or declarative
 * properties ({@link DataSource}, {@code mapperLocations}, {@code mapperPackages},
 * {@code typeAliasesPackage}, {@code typeHandlersPackage}, {@code plugins},
 * {@code typeHandlers}, and optional {@link AuditingHandler} integration).</p>
 */
public class SqlSessionFactoryBean implements ActivityContextAware, ApplicationAdapterAware,
        InitializableFactoryBean<SqlSessionFactory> {

    private static final Logger logger = LoggerFactory.getLogger(SqlSessionFactoryBean.class);

    private static final String CLASSPATH_ALL_URL_PREFIX = "classpath*:";

    private ActivityContext activityContext;

    private ApplicationAdapter applicationAdapter;

    private DataSource dataSource;

    private TransactionFactory transactionFactory;

    private Properties variables;

    private String environmentId;

    private Environment environment;

    private DatabaseIdProvider databaseIdProvider;

    private String configLocation;

    private String[] mapperLocations;

    private String[] mapperPackages;

    @Nullable
    private Class<? extends Annotation> mapperAnnotation;

    private String[] typeAliasesPackage;

    private Class<?> typeAliasesSuperType;

    private String[] typeHandlersPackage;

    private Interceptor[] plugins;

    private TypeHandler<?>[] typeHandlers;

    private boolean autoConfigureAuditing = true;

    private AuditingHandler auditingHandler;

    private AuditorAware<?> auditorAware;

    private DateTimeProvider dateTimeProvider;

    private boolean queryMonitorEnabled;

    private long slowQueryThresholdMillis = -1L;

    private Configuration configuration;

    private SqlSessionFactory sqlSessionFactory;

    @Override
    public void setActivityContext(@NonNull ActivityContext activityContext) {
        this.activityContext = activityContext;
    }

    @Override
    public void setApplicationAdapter(@NonNull ApplicationAdapter applicationAdapter) {
        this.applicationAdapter = applicationAdapter;
    }

    /**
     * Sets the JDBC {@link DataSource} used when building a default {@link Environment}.
     * @param dataSource the JDBC data source
     */
    public void setDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Sets the MyBatis {@link TransactionFactory} used with {@link #setDataSource(DataSource)}.
     * Defaults to {@link JdbcTransactionFactory}.
     * @param transactionFactory the transaction factory
     */
    public void setTransactionFactory(TransactionFactory transactionFactory) {
        this.transactionFactory = transactionFactory;
    }

    /**
     * Set optional properties to be passed into the SqlSession configuration.
     * @param variables the optional properties
     */
    public void setVariables(Properties variables) {
        this.variables = variables;
    }

    /**
     * Alias for {@link #setVariables(Properties)} to set MyBatis configuration properties.
     * @param configurationProperties the configuration properties
     */
    public void setConfigurationProperties(Properties configurationProperties) {
        setVariables(configurationProperties);
    }

    /**
     * Sets the environment id.
     * @param environmentId the environment id
     */
    public void setEnvironmentId(String environmentId) {
        this.environmentId = environmentId;
    }

    /**
     * Sets the MyBatis environment.
     * @param environment the MyBatis environment
     */
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    /**
     * Sets the database id provider.
     * @param databaseIdProvider the database id provider
     */
    public void setDatabaseIdProvider(DatabaseIdProvider databaseIdProvider) {
        this.databaseIdProvider = databaseIdProvider;
    }

    /**
     * Set the location of the MyBatis {@code SqlSessionFactory} config file.
     * @param configLocation the location of the MyBatis {@code SqlSessionFactory} config file
     */
    public void setConfigLocation(String configLocation) {
        this.configLocation = configLocation;
    }

    /**
     * Sets locations of MyBatis mapper XML files (supports {@code classpath:},
     * {@code classpath*:}, and Ant-style wildcards such as {@code *}, {@code **}).
     * @param mapperLocations the mapper XML location patterns
     */
    public void setMapperLocations(String... mapperLocations) {
        this.mapperLocations = (mapperLocations != null ? mapperLocations.clone() : null);
    }

    /**
     * Sets base packages to scan for MyBatis mapper interfaces to register on
     * {@link Configuration}.
     * @param mapperPackages the base packages to scan
     */
    public void setMapperPackages(String... mapperPackages) {
        this.mapperPackages = (mapperPackages != null ? mapperPackages.clone() : null);
    }

    /**
     * Sets an optional marker annotation filter for {@link #setMapperPackages(String...)}.
     * Defaults to {@code null} (registers all interfaces in {@code mapperPackages}).
     * @param mapperAnnotation the marker annotation class, or {@code null}
     */
    public void setMapperAnnotation(@Nullable Class<? extends Annotation> mapperAnnotation) {
        this.mapperAnnotation = mapperAnnotation;
    }

    /**
     * Sets packages to scan for domain objects whose aliases are registered automatically.
     * @param typeAliasesPackage package names to scan
     */
    public void setTypeAliasesPackage(String... typeAliasesPackage) {
        this.typeAliasesPackage = (typeAliasesPackage != null ? typeAliasesPackage.clone() : null);
    }

    /**
     * Limits {@link #setTypeAliasesPackage(String...)} registration to subclasses of this type.
     * @param typeAliasesSuperType the supertype filter
     */
    public void setTypeAliasesSuperType(Class<?> typeAliasesSuperType) {
        this.typeAliasesSuperType = typeAliasesSuperType;
    }

    /**
     * Sets packages to scan for MyBatis {@link TypeHandler} implementations.
     * @param typeHandlersPackage package names to scan
     */
    public void setTypeHandlersPackage(String... typeHandlersPackage) {
        this.typeHandlersPackage = (typeHandlersPackage != null ? typeHandlersPackage.clone() : null);
    }

    /**
     * Registers custom MyBatis {@link Interceptor} plugins on the {@link Configuration}.
     * @param plugins the interceptor plugins
     */
    public void setPlugins(Interceptor... plugins) {
        this.plugins = (plugins != null ? plugins.clone() : null);
    }

    /**
     * Registers custom MyBatis {@link TypeHandler} instances on the {@link Configuration}.
     * @param typeHandlers the type handlers
     */
    public void setTypeHandlers(TypeHandler<?>... typeHandlers) {
        this.typeHandlers = (typeHandlers != null ? typeHandlers.clone() : null);
    }

    /**
     * Sets whether to automatically register {@link AuditingInterceptor} when an
     * {@link AuditingHandler}, {@link AuditorAware}, or {@link DateTimeProvider} is
     * configured or present in the bean registry.
     * @param autoConfigureAuditing {@code true} to auto-configure auditing (default)
     */
    public void setAutoConfigureAuditing(boolean autoConfigureAuditing) {
        this.autoConfigureAuditing = autoConfigureAuditing;
    }

    /**
     * Sets the {@link AuditingHandler} used by the auto-registered {@link AuditingInterceptor}.
     * @param auditingHandler the auditing handler
     */
    public void setAuditingHandler(AuditingHandler auditingHandler) {
        this.auditingHandler = auditingHandler;
    }

    /**
     * Sets the {@link AuditorAware} strategy used when creating a default {@link AuditingHandler}.
     * @param auditorAware the auditor aware strategy
     */
    public void setAuditorAware(AuditorAware<?> auditorAware) {
        this.auditorAware = auditorAware;
    }

    /**
     * Sets the {@link DateTimeProvider} strategy used when creating a default {@link AuditingHandler}.
     * @param dateTimeProvider the date time provider
     */
    public void setDateTimeProvider(DateTimeProvider dateTimeProvider) {
        this.dateTimeProvider = dateTimeProvider;
    }

    /**
     * Returns whether {@link MyBatisQueryMonitorInterceptor} is automatically
     * registered on the built {@link Configuration}.
     * @return {@code true} if query monitoring is enabled, {@code false} otherwise
     */
    public boolean isQueryMonitorEnabled() {
        return queryMonitorEnabled;
    }

    /**
     * Sets whether to automatically register {@link MyBatisQueryMonitorInterceptor}
     * on the built {@link Configuration}.
     * @param queryMonitorEnabled {@code true} to enable query monitoring
     */
    public void setQueryMonitorEnabled(boolean queryMonitorEnabled) {
        this.queryMonitorEnabled = queryMonitorEnabled;
    }

    /**
     * Returns the slow-query logging threshold in milliseconds.
     * @return the slow-query threshold in milliseconds, or non-positive if disabled
     */
    public long getSlowQueryThresholdMillis() {
        return slowQueryThresholdMillis;
    }

    /**
     * Sets the slow-query logging threshold in milliseconds. Setting a positive value
     * automatically registers {@link MyBatisQueryMonitorInterceptor}.
     * @param slowQueryThresholdMillis slow-query warning threshold in milliseconds
     */
    public void setSlowQueryThresholdMillis(long slowQueryThresholdMillis) {
        this.slowQueryThresholdMillis = slowQueryThresholdMillis;
    }

    /**
     * Sets the MyBatis configuration.
     * @param configuration the MyBatis configuration
     */
    public void setConfiguration(Configuration configuration) {
        this.configuration = configuration;
    }

    private Configuration createConfiguration() throws Exception {
        Properties variablesToUse = new Properties();
        if (variables != null) {
            variablesToUse.putAll(variables);
            variables = null;
        }
        if (configLocation != null) {
            try (InputStream inputStream = openResourceStream(configLocation)) {
                XMLConfigBuilder builder = new XMLConfigBuilder(inputStream, environmentId, variablesToUse);
                return builder.parse();
            } catch (Exception e) {
                throw new Exception("Error building configuration with resource " + configLocation, e);
            } finally {
                ErrorContext.instance().reset();
            }
        } else {
            if (logger.isDebugEnabled()) {
                logger.debug("Property 'configuration' or 'configLocation' not specified, using default MyBatis Configuration");
            }
            Configuration cfg = new Configuration();
            cfg.setVariables(variablesToUse);
            return cfg;
        }
    }

    @NonNull
    private InputStream openResourceStream(@NonNull String location) throws IOException {
        if (location.startsWith(CLASSPATH_ALL_URL_PREFIX)) {
            return ResourceUtils.getResourceAsStream(location.substring(CLASSPATH_ALL_URL_PREFIX.length()), resolveClassLoader());
        }
        if (location.startsWith(CLASSPATH_URL_PREFIX)) {
            return ResourceUtils.getResourceAsStream(location.substring(CLASSPATH_URL_PREFIX.length()), resolveClassLoader());
        }
        Assert.state(applicationAdapter != null, "No ApplicationAdapter injected");
        return new FileInputStream(applicationAdapter.getRealPath(location).toFile());
    }

    /**
     * A hook for subclasses to further customize the {@link Configuration}
     * before the {@link SqlSessionFactory} is built.
     * @param configuration the MyBatis configuration
     */
    protected void configure(Configuration configuration) {
    }

    /**
     * Builds the {@link SqlSessionFactory} instance.
     * @throws Exception if the factory cannot be built
     */
    @Override
    public void initialize() throws Exception {
        if (sqlSessionFactory == null) {
            if (configuration == null) {
                configuration = createConfiguration();
            }
            if (variables != null && !variables.isEmpty()) {
                Properties merged = new Properties();
                if (configuration.getVariables() != null) {
                    merged.putAll(configuration.getVariables());
                }
                merged.putAll(variables);
                configuration.setVariables(merged);
                variables = null;
            }

            registerTypeAliases(configuration);
            registerTypeHandlers(configuration);
            registerPlugins(configuration);
            configureAuditing(configuration);
            configureQueryMonitor(configuration);

            Environment env = this.environment;
            if (env == null && dataSource != null) {
                TransactionFactory txFactory = (transactionFactory != null ?
                        transactionFactory : new JdbcTransactionFactory());
                String envId = (environmentId != null ?
                        environmentId : SqlSessionFactoryBean.class.getSimpleName());
                env = new Environment(envId, txFactory, dataSource);
            }
            if (env != null) {
                configuration.setEnvironment(env);
                if (databaseIdProvider != null && env.getDataSource() != null) {
                    configuration.setDatabaseId(databaseIdProvider.getDatabaseId(env.getDataSource()));
                }
            }

            parseMapperLocations(configuration);
            registerMapperPackages(configuration);

            configure(configuration);
            sqlSessionFactory = new DefaultSqlSessionFactory(configuration);
        }
    }

    /**
     * Returns the singleton {@link SqlSessionFactory} instance.
     * @return the SqlSessionFactory instance, or {@code null} if it has not been initialized yet
     */
    @Override
    public SqlSessionFactory getObject() {
        return sqlSessionFactory;
    }

    private void registerTypeAliases(@NonNull Configuration cfg) {
        if (typeAliasesPackage != null) {
            for (String pkg : typeAliasesPackage) {
                if (pkg != null && !pkg.isEmpty()) {
                    if (typeAliasesSuperType != null) {
                        cfg.getTypeAliasRegistry().registerAliases(pkg, typeAliasesSuperType);
                    } else {
                        cfg.getTypeAliasRegistry().registerAliases(pkg);
                    }
                }
            }
        }
    }

    private void registerTypeHandlers(@NonNull Configuration cfg) {
        if (typeHandlersPackage != null) {
            for (String pkg : typeHandlersPackage) {
                if (pkg != null && !pkg.isEmpty()) {
                    cfg.getTypeHandlerRegistry().register(pkg);
                }
            }
        }
        if (typeHandlers != null) {
            for (TypeHandler<?> handler : typeHandlers) {
                if (handler != null) {
                    cfg.getTypeHandlerRegistry().register(handler);
                }
            }
        }
    }

    private void registerPlugins(@NonNull Configuration cfg) {
        if (plugins != null) {
            for (Interceptor plugin : plugins) {
                if (plugin != null) {
                    cfg.addInterceptor(plugin);
                }
            }
        }
    }

    private void configureAuditing(@NonNull Configuration cfg) {
        if (!autoConfigureAuditing) {
            return;
        }
        for (Interceptor existing : cfg.getInterceptors()) {
            if (existing instanceof AuditingInterceptor) {
                return;
            }
        }
        AuditingHandler handler = this.auditingHandler;
        if (handler == null) {
            handler = detectBean(AuditingHandler.class);
        }
        if (handler == null) {
            AuditorAware<?> resolvedAuditor = (this.auditorAware != null ?
                    this.auditorAware : detectBean(AuditorAware.class));
            DateTimeProvider resolvedDateProvider = (this.dateTimeProvider != null ?
                    this.dateTimeProvider : detectBean(DateTimeProvider.class));
            if (resolvedAuditor != null || resolvedDateProvider != null) {
                handler = new AuditingHandler();
                if (resolvedAuditor != null) {
                    handler.setAuditorAware(resolvedAuditor);
                }
                if (resolvedDateProvider != null) {
                    handler.setDateTimeProvider(resolvedDateProvider);
                }
            }
        } else {
            if (this.auditorAware != null && handler.getAuditorAware() == null) {
                handler.setAuditorAware(this.auditorAware);
            }
            if (this.dateTimeProvider != null) {
                handler.setDateTimeProvider(this.dateTimeProvider);
            }
        }
        if (handler != null) {
            cfg.addInterceptor(new AuditingInterceptor(handler));
        }
    }

    private void configureQueryMonitor(@NonNull Configuration cfg) {
        if (!queryMonitorEnabled && slowQueryThresholdMillis <= 0) {
            return;
        }
        for (Interceptor existing : cfg.getInterceptors()) {
            if (existing instanceof MyBatisQueryMonitorInterceptor) {
                return;
            }
        }
        cfg.addInterceptor(new MyBatisQueryMonitorInterceptor(slowQueryThresholdMillis));
    }

    @Nullable
    private <T> T detectBean(Class<T> type) {
        if (activityContext == null) {
            return null;
        }
        BeanRegistry registry = activityContext.getBeanRegistry();
        if (registry == null) {
            return null;
        }
        try {
            T[] beans = registry.getBeansOfType(type);
            if (beans != null && beans.length == 1) {
                return beans[0];
            }
        } catch (Exception e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Skipping {} auto-detection: {}", type.getSimpleName(), e.getMessage());
            }
        }
        return null;
    }

    private void registerMapperPackages(@NonNull Configuration cfg) throws IOException {
        if (mapperPackages == null || mapperPackages.length == 0) {
            return;
        }
        Set<Class<?>> mappers = MapperScanner.scanMapperInterfaces(
                resolveClassLoader(), mapperPackages, mapperAnnotation);
        for (Class<?> mapperType : mappers) {
            if (!cfg.hasMapper(mapperType)) {
                cfg.addMapper(mapperType);
            }
        }
    }

    private void parseMapperLocations(@NonNull Configuration cfg) throws Exception {
        if (mapperLocations == null || mapperLocations.length == 0) {
            return;
        }
        Set<String> parsedResources = new LinkedHashSet<>();
        ClassLoader cl = resolveClassLoader();
        for (String location : mapperLocations) {
            if (location == null || location.isEmpty()) {
                continue;
            }
            if (!containsWildcard(location)) {
                if (parsedResources.add(location)) {
                    try (InputStream is = openResourceStream(location)) {
                        XMLMapperBuilder builder = new XMLMapperBuilder(
                                is, cfg, location, cfg.getSqlFragments());
                        builder.parse();
                    } finally {
                        ErrorContext.instance().reset();
                    }
                }
                continue;
            }

            if (location.startsWith(CLASSPATH_ALL_URL_PREFIX) || location.startsWith(CLASSPATH_URL_PREFIX)) {
                String pathPattern = location.startsWith(CLASSPATH_ALL_URL_PREFIX) ?
                        location.substring(CLASSPATH_ALL_URL_PREFIX.length()) :
                        location.substring(CLASSPATH_URL_PREFIX.length());
                if (pathPattern.startsWith("/")) {
                    pathPattern = pathPattern.substring(1);
                }
                scanClasspathMappers(cl, pathPattern, cfg, parsedResources);
            } else {
                Assert.state(applicationAdapter != null, "No ApplicationAdapter injected");
                scanFileSystemMappers(location, cfg, parsedResources);
            }
        }
    }

    private void scanClasspathMappers(@NonNull ClassLoader cl,
                                      @NonNull String pathPattern,
                                      @NonNull Configuration cfg,
                                      @NonNull Set<String> parsedResources) throws Exception {
        String rootPrefix = determineRootDir(pathPattern);
        String subPattern = (pathPattern.length() > rootPrefix.length() ?
                pathPattern.substring(rootPrefix.length()) : "");
        WildcardMatcher matcher = new WildcardMatcher(WildcardPattern.compile(subPattern, '/'));
        String normalizedRoot = (!rootPrefix.isEmpty() && !rootPrefix.endsWith("/") ? rootPrefix + "/" : rootPrefix);

        Enumeration<URL> resources = cl.getResources(rootPrefix);
        while (resources.hasMoreElements()) {
            URL url = resources.nextElement();
            if (ResourceUtils.isJarURL(url)) {
                JarURLConnection jarConn = (JarURLConnection) url.openConnection();
                try (JarFile jarFile = jarConn.getJarFile()) {
                    Enumeration<JarEntry> entries = jarFile.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        if (entry.isDirectory()) {
                            continue;
                        }
                        String name = entry.getName();
                        if (name.startsWith(normalizedRoot)) {
                            String relPath = name.substring(normalizedRoot.length());
                            if (matcher.matches(relPath)) {
                                String resourceKey = CLASSPATH_URL_PREFIX + name;
                                if (parsedResources.add(resourceKey)) {
                                    try (InputStream is = jarFile.getInputStream(entry)) {
                                        XMLMapperBuilder builder = new XMLMapperBuilder(
                                                is, cfg, resourceKey, cfg.getSqlFragments());
                                        builder.parse();
                                    } finally {
                                        ErrorContext.instance().reset();
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                File rootDir = ResourceUtils.getFile(url);
                if (rootDir.isDirectory()) {
                    Path rootPath = rootDir.toPath();
                    try (Stream<Path> walk = Files.walk(rootPath)) {
                        for (Path file : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                            String relPath = rootPath.relativize(file).toString().replace(File.separatorChar, '/');
                            if (matcher.matches(relPath)) {
                                String resourceKey = CLASSPATH_URL_PREFIX + normalizedRoot + relPath;
                                if (parsedResources.add(resourceKey)) {
                                    try (InputStream is = Files.newInputStream(file)) {
                                        XMLMapperBuilder builder = new XMLMapperBuilder(
                                                is, cfg, resourceKey, cfg.getSqlFragments());
                                        builder.parse();
                                    } finally {
                                        ErrorContext.instance().reset();
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void scanFileSystemMappers(@NonNull String pattern,
                                       @NonNull Configuration cfg,
                                       @NonNull Set<String> parsedResources) throws Exception {
        String normalized = pattern.replace(File.separatorChar, '/');
        String rootPrefix = determineRootDir(normalized);
        String subPattern = (normalized.length() > rootPrefix.length() ?
                normalized.substring(rootPrefix.length()) : "");
        WildcardMatcher matcher = new WildcardMatcher(WildcardPattern.compile(subPattern, '/'));

        Path rootPath = applicationAdapter.getRealPath(rootPrefix);
        if (!Files.isDirectory(rootPath)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(rootPath)) {
            for (Path file : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                String relPath = rootPath.relativize(file).toString().replace(File.separatorChar, '/');
                if (matcher.matches(relPath)) {
                    String resourceKey = file.toAbsolutePath().toString();
                    if (parsedResources.add(resourceKey)) {
                        try (InputStream is = Files.newInputStream(file)) {
                            XMLMapperBuilder builder = new XMLMapperBuilder(
                                    is, cfg, resourceKey, cfg.getSqlFragments());
                            builder.parse();
                        } finally {
                            ErrorContext.instance().reset();
                        }
                    }
                }
            }
        }
    }

    private static boolean containsWildcard(@NonNull String location) {
        return (location.indexOf('*') >= 0 || location.indexOf('?') >= 0);
    }

    private static @NonNull String determineRootDir(@NonNull String pattern) {
        int wildcardPos = pattern.indexOf('*');
        int qPos = pattern.indexOf('?');
        if (qPos >= 0 && (wildcardPos < 0 || qPos < wildcardPos)) {
            wildcardPos = qPos;
        }
        if (wildcardPos < 0) {
            return pattern;
        }
        int slashPos = pattern.lastIndexOf('/', wildcardPos);
        return (slashPos >= 0 ? pattern.substring(0, slashPos + 1) : "");
    }

    private ClassLoader resolveClassLoader() {
        if (activityContext != null && activityContext.getClassLoader() != null) {
            return activityContext.getClassLoader();
        }
        return ClassUtils.getDefaultClassLoader();
    }

}
