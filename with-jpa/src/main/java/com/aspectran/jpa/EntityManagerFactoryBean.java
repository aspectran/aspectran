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
package com.aspectran.jpa;

import com.aspectran.core.activity.InstantActivitySupport;
import com.aspectran.core.component.bean.ablility.DisposableBean;
import com.aspectran.core.component.bean.ablility.InitializableFactoryBean;
import com.aspectran.jpa.auditing.AuditingEntityListener;
import com.aspectran.jpa.auditing.AuditingHandler;
import com.aspectran.jpa.auditing.AuditorAware;
import com.aspectran.jpa.auditing.DateTimeProvider;
import com.aspectran.jpa.metrics.EclipseLinkQueryMonitorListener;
import com.aspectran.jpa.metrics.JpaQueryMonitor;
import com.aspectran.jpa.routing.TenantContext;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassScanner;
import com.aspectran.utils.ClassUtils;
import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.spi.PersistenceProvider;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@link com.aspectran.core.component.bean.ablility.FactoryBean} that creates
 * a Jakarta Persistence {@link EntityManagerFactory}.
 *
 * <p>This is the standard way to configure a shared JPA {@code EntityManagerFactory}
 * within an Aspectran application context. It automatically scans for managed JPA
 * classes annotated with {@link Entity}, {@link MappedSuperclass}, {@link Embeddable},
 * or {@link Converter} within {@link #setPackagesToScan(String...) packagesToScan}
 * (or the bean registry's base packages by default).</p>
 *
 * <p>For advanced customization, subclasses can override the following methods:</p>
 * <ul>
 *   <li>{@link #configuration()}: Provide a custom {@link PersistenceConfiguration} instance.</li>
 *   <li>{@link #preConfigure(Map)}: Modify persistence properties before they are applied.</li>
 *   <li>{@link #preConfigure(PersistenceConfiguration)}: Further customize the configuration object.</li>
 *   <li>{@link #postConfigure(EntityManagerFactory)}: Perform actions after the factory is created.</li>
 * </ul>
 *
 * <p>Created: 2025-04-24</p>
 */
public class EntityManagerFactoryBean extends InstantActivitySupport
        implements InitializableFactoryBean<EntityManagerFactory>, DisposableBean {

    private static final Logger logger = LoggerFactory.getLogger(EntityManagerFactoryBean.class);

    private static final String JAKARTA_NON_JTA_DATASOURCE = "jakarta.persistence.nonJtaDataSource";

    private static final String JAKARTA_JTA_DATASOURCE = "jakarta.persistence.jtaDataSource";

    private static final String HIBERNATE_PROVIDER = "org.hibernate.jpa.HibernatePersistenceProvider";

    private static final String ECLIPSELINK_PROVIDER = "org.eclipse.persistence.jpa.PersistenceProvider";

    private static final String HIBERNATE_CLASSLOADERS = "hibernate.classLoaders";

    private static final String HIBERNATE_TENANT_RESOLVER = "hibernate.multi_tenant_identifier_resolver";

    private static final String HIBERNATE_STATEMENT_INSPECTOR = "hibernate.session_factory.statement_inspector";

    private static final String ECLIPSELINK_SESSION_EVENT_LISTENER = "eclipselink.session-event-listener";

    private static final String BEAN_VALIDATION_FACTORY_CLASS = "jakarta.validation.ValidatorFactory";

    private String persistenceUnitName;

    private boolean usePersistenceXml;

    private String provider;

    private PersistenceUnitTransactionType transactionType;

    private DataSource nonJtaDataSource;

    private String nonJtaDataSourceName;

    private DataSource jtaDataSource;

    private String jtaDataSourceName;

    private SharedCacheMode sharedCacheMode;

    private ValidationMode validationMode;

    private Object validationFactory;

    private boolean autoDetectValidationFactory = true;

    private boolean autoConfigureHibernateClassLoader = true;

    private boolean useTenantContext;

    private String defaultTenant;

    private boolean queryMonitorEnabled;

    private AuditingHandler auditingHandler;

    private AuditorAware<?> auditorAware;

    private DateTimeProvider dateTimeProvider;

    private AuditingHandler registeredAuditingHandler;

    private String[] packagesToScan;

    private Class<?>[] managedClasses;

    private String[] mappingFiles;

    private Map<String, Object> properties;

    private EntityManagerFactory entityManagerFactory;

    /**
     * Instantiates a new {@code EntityManagerFactoryBean}.
     * Use {@link #setPersistenceUnitName(String)} to specify the persistence unit name.
     */
    public EntityManagerFactoryBean() {
    }

    /**
     * Instantiates a new {@code EntityManagerFactoryBean}.
     * @param persistenceUnitName the name of the persistence unit
     */
    public EntityManagerFactoryBean(String persistenceUnitName) {
        this.persistenceUnitName = persistenceUnitName;
    }

    /**
     * Returns the name of the persistence unit.
     * @return the persistence unit name
     */
    public String getPersistenceUnitName() {
        return persistenceUnitName;
    }

    /**
     * Sets the name of the persistence unit.
     * @param persistenceUnitName the persistence unit name
     */
    public void setPersistenceUnitName(String persistenceUnitName) {
        checkNotInitialized();
        this.persistenceUnitName = persistenceUnitName;
    }

    /**
     * Returns whether to bootstrap from {@code META-INF/persistence.xml} instead of
     * building a programmatic {@link PersistenceConfiguration}.
     * @return {@code true} if {@code persistence.xml} bootstrap is enabled
     */
    public boolean isUsePersistenceXml() {
        return usePersistenceXml;
    }

    /**
     * Sets whether to bootstrap from {@code META-INF/persistence.xml} via
     * {@link Persistence#createEntityManagerFactory(String, Map)}.
     * @param usePersistenceXml {@code true} to load from {@code persistence.xml}, {@code false} otherwise
     */
    public void setUsePersistenceXml(boolean usePersistenceXml) {
        checkNotInitialized();
        this.usePersistenceXml = usePersistenceXml;
    }

    /**
     * Returns the fully qualified name of the persistence provider class.
     * @return the persistence provider class name
     */
    public String getProvider() {
        return provider;
    }

    /**
     * Sets the fully qualified name of the persistence provider class.
     * @param provider the persistence provider class name
     */
    public void setProvider(String provider) {
        checkNotInitialized();
        this.provider = provider;
    }

    /**
     * Sets the persistence provider class.
     * @param providerClass the persistence provider class
     */
    public void setProviderClass(@NonNull Class<? extends PersistenceProvider> providerClass) {
        checkNotInitialized();
        this.provider = providerClass.getName();
    }

    /**
     * Returns the transaction type for the persistence unit.
     * @return the transaction type
     */
    public PersistenceUnitTransactionType getTransactionType() {
        return transactionType;
    }

    /**
     * Sets the transaction type for the persistence unit.
     * @param transactionType the transaction type
     */
    public void setTransactionType(PersistenceUnitTransactionType transactionType) {
        checkNotInitialized();
        this.transactionType = transactionType;
    }

    /**
     * Sets the transaction type for the persistence unit by name
     * (for example, {@code "RESOURCE_LOCAL"} or {@code "JTA"}).
     * @param transactionType the transaction type name
     */
    public void setTransactionType(String transactionType) {
        checkNotInitialized();
        this.transactionType = (transactionType != null ?
                PersistenceUnitTransactionType.valueOf(transactionType.trim().toUpperCase(Locale.ROOT)) : null);
    }

    /**
     * Returns the non-JTA {@link DataSource} configured on this factory bean.
     * @return the non-JTA data source
     */
    public DataSource getNonJtaDataSource() {
        return nonJtaDataSource;
    }

    /**
     * Sets the non-JTA {@link DataSource} to be used by the persistence provider.
     * @param nonJtaDataSource the non-JTA data source
     */
    public void setNonJtaDataSource(DataSource nonJtaDataSource) {
        checkNotInitialized();
        this.nonJtaDataSource = nonJtaDataSource;
    }

    /**
     * Returns the JNDI name of the non-JTA data source.
     * @return the non-JTA data source JNDI name
     */
    public String getNonJtaDataSourceName() {
        return nonJtaDataSourceName;
    }

    /**
     * Sets the JNDI name of the non-JTA data source.
     * @param nonJtaDataSourceName the non-JTA data source JNDI name
     */
    public void setNonJtaDataSourceName(String nonJtaDataSourceName) {
        checkNotInitialized();
        this.nonJtaDataSourceName = nonJtaDataSourceName;
    }

    /**
     * Returns the JTA {@link DataSource} configured on this factory bean.
     * @return the JTA data source
     */
    public DataSource getJtaDataSource() {
        return jtaDataSource;
    }

    /**
     * Sets the JTA {@link DataSource} to be used by the persistence provider.
     * @param jtaDataSource the JTA data source
     */
    public void setJtaDataSource(DataSource jtaDataSource) {
        checkNotInitialized();
        this.jtaDataSource = jtaDataSource;
    }

    /**
     * Returns the JNDI name of the JTA data source.
     * @return the JTA data source JNDI name
     */
    public String getJtaDataSourceName() {
        return jtaDataSourceName;
    }

    /**
     * Sets the JNDI name of the JTA data source.
     * @param jtaDataSourceName the JTA data source JNDI name
     */
    public void setJtaDataSourceName(String jtaDataSourceName) {
        checkNotInitialized();
        this.jtaDataSourceName = jtaDataSourceName;
    }

    /**
     * Returns the shared cache mode for the persistence unit.
     * @return the shared cache mode
     */
    public SharedCacheMode getSharedCacheMode() {
        return sharedCacheMode;
    }

    /**
     * Sets the shared cache mode for the persistence unit.
     * @param sharedCacheMode the shared cache mode
     */
    public void setSharedCacheMode(SharedCacheMode sharedCacheMode) {
        checkNotInitialized();
        this.sharedCacheMode = sharedCacheMode;
    }

    /**
     * Sets the shared cache mode for the persistence unit by name.
     * @param sharedCacheMode the shared cache mode name
     */
    public void setSharedCacheMode(String sharedCacheMode) {
        checkNotInitialized();
        this.sharedCacheMode = (sharedCacheMode != null ?
                SharedCacheMode.valueOf(sharedCacheMode.trim().toUpperCase(Locale.ROOT)) : null);
    }

    /**
     * Returns the validation mode for the persistence unit.
     * @return the validation mode
     */
    public ValidationMode getValidationMode() {
        return validationMode;
    }

    /**
     * Sets the validation mode for the persistence unit.
     * @param validationMode the validation mode
     */
    public void setValidationMode(ValidationMode validationMode) {
        checkNotInitialized();
        this.validationMode = validationMode;
    }

    /**
     * Sets the validation mode for the persistence unit by name.
     * @param validationMode the validation mode name
     */
    public void setValidationMode(String validationMode) {
        checkNotInitialized();
        this.validationMode = (validationMode != null ?
                ValidationMode.valueOf(validationMode.trim().toUpperCase(Locale.ROOT)) : null);
    }

    /**
     * Returns the Bean Validation {@code ValidatorFactory} configured on this factory bean.
     * @return the validation factory, or {@code null}
     */
    public Object getValidationFactory() {
        return validationFactory;
    }

    /**
     * Sets the Jakarta Bean Validation {@code ValidatorFactory} to pass as
     * {@link PersistenceConfiguration#VALIDATION_FACTORY}.
     * @param validationFactory the {@code jakarta.validation.ValidatorFactory} instance
     */
    public void setValidationFactory(Object validationFactory) {
        checkNotInitialized();
        this.validationFactory = validationFactory;
    }

    /**
     * Returns whether to automatically detect a unique {@code jakarta.validation.ValidatorFactory}
     * bean from the bean registry when {@link #getValidationFactory()} is not explicitly set.
     * @return {@code true} if auto-detection is enabled (default), {@code false} otherwise
     */
    public boolean isAutoDetectValidationFactory() {
        return autoDetectValidationFactory;
    }

    /**
     * Sets whether to automatically detect a unique {@code jakarta.validation.ValidatorFactory}
     * bean from the bean registry.
     * @param autoDetectValidationFactory {@code true} to auto-detect, {@code false} to disable
     */
    public void setAutoDetectValidationFactory(boolean autoDetectValidationFactory) {
        checkNotInitialized();
        this.autoDetectValidationFactory = autoDetectValidationFactory;
    }

    /**
     * Returns whether to automatically pass the Aspectran {@link ClassLoader} to
     * Hibernate via {@code hibernate.classLoaders} when not explicitly configured.
     * @return {@code true} if automatic Hibernate classloader setup is enabled (default)
     */
    public boolean isAutoConfigureHibernateClassLoader() {
        return autoConfigureHibernateClassLoader;
    }

    /**
     * Sets whether to automatically pass the Aspectran {@link ClassLoader} to
     * Hibernate via {@code hibernate.classLoaders}.
     * @param autoConfigureHibernateClassLoader {@code true} to auto-configure, {@code false} to disable
     */
    public void setAutoConfigureHibernateClassLoader(boolean autoConfigureHibernateClassLoader) {
        checkNotInitialized();
        this.autoConfigureHibernateClassLoader = autoConfigureHibernateClassLoader;
    }

    /**
     * Returns whether {@link TenantContext} is wired to Hibernate's
     * {@code CurrentTenantIdentifierResolver}.
     * @return {@code true} if tenant context resolution is enabled
     */
    public boolean isUseTenantContext() {
        return useTenantContext;
    }

    /**
     * Sets whether to automatically bind {@link TenantContext} to Hibernate's
     * {@code hibernate.multi_tenant_identifier_resolver}.
     * @param useTenantContext {@code true} to enable tenant resolver wiring
     */
    public void setUseTenantContext(boolean useTenantContext) {
        checkNotInitialized();
        this.useTenantContext = useTenantContext;
    }

    /**
     * Returns the default tenant identifier used when {@link TenantContext#getCurrentTenant()}
     * returns {@code null}.
     * @return the default tenant identifier
     */
    public String getDefaultTenant() {
        return defaultTenant;
    }

    /**
     * Sets the default tenant identifier used when {@link TenantContext#getCurrentTenant()}
     * returns {@code null}.
     * @param defaultTenant the default tenant identifier
     */
    public void setDefaultTenant(String defaultTenant) {
        checkNotInitialized();
        this.defaultTenant = defaultTenant;
    }

    /**
     * Returns whether {@link JpaQueryMonitor} SQL inspection is enabled on this factory.
     * @return {@code true} if query monitoring is enabled
     */
    public boolean isQueryMonitorEnabled() {
        return queryMonitorEnabled;
    }

    /**
     * Sets whether to register Hibernate/EclipseLink SQL query monitoring hooks for
     * {@link JpaQueryMonitor}.
     * @param queryMonitorEnabled {@code true} to enable query monitoring
     */
    public void setQueryMonitorEnabled(boolean queryMonitorEnabled) {
        checkNotInitialized();
        this.queryMonitorEnabled = queryMonitorEnabled;
    }

    /**
     * Returns the {@link AuditingHandler} configured on this factory bean, if any.
     * @return the auditing handler
     */
    public AuditingHandler getAuditingHandler() {
        return auditingHandler;
    }

    /**
     * Sets the {@link AuditingHandler} to bind to {@link AuditingEntityListener}.
     * @param auditingHandler the auditing handler
     */
    public void setAuditingHandler(AuditingHandler auditingHandler) {
        checkNotInitialized();
        this.auditingHandler = auditingHandler;
    }

    /**
     * Sets the {@link AuditorAware} strategy used when creating a default {@link AuditingHandler}.
     * @param auditorAware the auditor aware strategy
     */
    public void setAuditorAware(AuditorAware<?> auditorAware) {
        checkNotInitialized();
        this.auditorAware = auditorAware;
    }

    /**
     * Sets the {@link DateTimeProvider} strategy used when creating a default {@link AuditingHandler}.
     * @param dateTimeProvider the date time provider
     */
    public void setDateTimeProvider(DateTimeProvider dateTimeProvider) {
        checkNotInitialized();
        this.dateTimeProvider = dateTimeProvider;
    }

    /**
     * Returns the base packages to scan for JPA managed classes.
     * @return the packages to scan, or {@code null} to fall back to the bean registry's base packages
     */
    public String[] getPackagesToScan() {
        return (packagesToScan != null ? packagesToScan.clone() : null);
    }

    /**
     * Sets the base packages to scan for JPA managed classes.
     * @param packagesToScan the packages to scan
     */
    public void setPackagesToScan(String... packagesToScan) {
        checkNotInitialized();
        this.packagesToScan = (packagesToScan != null ? packagesToScan.clone() : null);
    }

    /**
     * Returns explicitly registered JPA managed classes.
     * @return the managed classes, or {@code null}
     */
    public Class<?>[] getManagedClasses() {
        return (managedClasses != null ? managedClasses.clone() : null);
    }

    /**
     * Sets explicit JPA managed classes to register on the persistence configuration.
     * @param managedClasses the managed classes
     */
    public void setManagedClasses(Class<?>... managedClasses) {
        checkNotInitialized();
        this.managedClasses = (managedClasses != null ? managedClasses.clone() : null);
    }

    /**
     * Returns the object/relational mapping files configured for the persistence unit.
     * @return the mapping files, or {@code null}
     */
    public String[] getMappingFiles() {
        return (mappingFiles != null ? mappingFiles.clone() : null);
    }

    /**
     * Sets the object/relational mapping files for the persistence unit.
     * @param mappingFiles the mapping files
     */
    public void setMappingFiles(String... mappingFiles) {
        checkNotInitialized();
        this.mappingFiles = (mappingFiles != null ? mappingFiles.clone() : null);
    }

    /**
     * Returns an unmodifiable view of the persistence properties configured on this factory bean.
     * @return the persistence properties map
     */
    public Map<String, Object> getProperties() {
        return (properties != null ? Collections.unmodifiableMap(properties) : Collections.emptyMap());
    }

    /**
     * Sets the properties to be passed to the persistence provider.
     * @param properties a map of persistence properties
     */
    public void setProperties(Map<String, ?> properties) {
        checkNotInitialized();
        this.properties = (properties != null ? new HashMap<>(properties) : null);
    }

    /**
     * Sets a single property to be passed to the persistence provider.
     * @param name the name of the property
     * @param value the value of the property
     */
    public void setProperty(String name, Object value) {
        checkNotInitialized();
        if (properties == null) {
            properties = new HashMap<>();
        }
        properties.put(name, value);
    }

    /**
     * Provides a custom {@link PersistenceConfiguration} instance.
     * Subclasses can override this to take full control over the configuration process.
     * @return a {@link PersistenceConfiguration} instance, or {@code null} to use the default
     */
    protected PersistenceConfiguration configuration() {
        return null;
    }

    /**
     * A hook for modifying the persistence properties before the {@link EntityManagerFactory} is created.
     * Subclasses can override this to add, remove, or change properties.
     * @param properties the mutable map of properties to be passed to the persistence provider
     */
    protected void preConfigure(Map<String, Object> properties) {
    }

    /**
     * A hook for customizing the {@link PersistenceConfiguration} before the {@link EntityManagerFactory} is created.
     * @param configuration the {@code PersistenceConfiguration} to be customized
     */
    protected void preConfigure(PersistenceConfiguration configuration) {
    }

    /**
     * A hook for performing actions after the {@link EntityManagerFactory} has been created.
     * Subclasses can override this to implement custom initialization logic.
     * @param entityManagerFactory the newly created {@link EntityManagerFactory}
     */
    protected void postConfigure(EntityManagerFactory entityManagerFactory) {
    }

    /**
     * {@inheritDoc}
     * <p>This method orchestrates the creation of the {@link EntityManagerFactory}, including
     * applying properties, scanning for entity classes, and invoking customization hooks.</p>
     */
    @Override
    public void initialize() throws Exception {
        if (entityManagerFactory == null) {
            Assert.hasText(persistenceUnitName, "persistenceUnitName must not be null or empty");

            Map<String, Object> propertiesToUse = buildInitialProperties();

            PersistenceConfiguration configuration = configuration();
            if (configuration == null && usePersistenceXml) {
                preConfigure(propertiesToUse);
                applyProviderEnhancements(provider, propertiesToUse);
                configureAuditing();
                entityManagerFactory = Persistence.createEntityManagerFactory(persistenceUnitName, propertiesToUse);
                postConfigure(entityManagerFactory);
                return;
            }

            if (configuration == null) {
                configuration = new PersistenceConfiguration(persistenceUnitName);
            }

            applyConfigurationSettings(configuration);

            preConfigure(propertiesToUse);
            configuration.properties(propertiesToUse);

            // Find all managed classes
            scanManagedClasses(configuration);

            preConfigure(configuration);
            applyProviderEnhancements(configuration);
            configureAuditing();

            entityManagerFactory = configuration.createEntityManagerFactory();
            postConfigure(entityManagerFactory);
        }
    }

    private @NonNull Map<String, Object> buildInitialProperties() {
        Map<String, Object> propertiesToUse = new HashMap<>();
        if (nonJtaDataSource != null) {
            propertiesToUse.put(JAKARTA_NON_JTA_DATASOURCE, nonJtaDataSource);
        }
        if (jtaDataSource != null) {
            propertiesToUse.put(JAKARTA_JTA_DATASOURCE, jtaDataSource);
        }
        if (properties != null) {
            propertiesToUse.putAll(properties);
        }
        if (validationFactory != null) {
            propertiesToUse.putIfAbsent(PersistenceConfiguration.VALIDATION_FACTORY, validationFactory);
        } else if (autoDetectValidationFactory &&
                validationMode != ValidationMode.NONE &&
                !propertiesToUse.containsKey(PersistenceConfiguration.VALIDATION_FACTORY)) {
            Object detected = detectValidationFactory();
            if (detected != null) {
                propertiesToUse.put(PersistenceConfiguration.VALIDATION_FACTORY, detected);
            }
        }
        return propertiesToUse;
    }

    private void applyConfigurationSettings(@NonNull PersistenceConfiguration configuration) {
        if (provider != null) {
            configuration.provider(provider);
        }
        if (transactionType != null) {
            configuration.transactionType(transactionType);
        }
        if (nonJtaDataSourceName != null) {
            configuration.nonJtaDataSource(nonJtaDataSourceName);
        }
        if (jtaDataSourceName != null) {
            configuration.jtaDataSource(jtaDataSourceName);
        }
        if (sharedCacheMode != null) {
            configuration.sharedCacheMode(sharedCacheMode);
        }
        if (validationMode != null) {
            configuration.validationMode(validationMode);
        }
        if (mappingFiles != null) {
            for (String mappingFile : mappingFiles) {
                if (mappingFile != null) {
                    configuration.mappingFile(mappingFile);
                }
            }
        }
        if (managedClasses != null) {
            for (Class<?> managedClass : managedClasses) {
                if (managedClass != null && !configuration.managedClasses().contains(managedClass)) {
                    configuration.managedClass(managedClass);
                }
            }
        }
    }

    @Nullable
    private Object detectValidationFactory() {
        ClassLoader classLoader = getActivityContext().getClassLoader();
        if (!ClassUtils.isPresent(BEAN_VALIDATION_FACTORY_CLASS, classLoader)) {
            return null;
        }
        try {
            Class<?> vfClass = ClassUtils.classForName(BEAN_VALIDATION_FACTORY_CLASS, false, classLoader);
            Object[] beans = getBeanRegistry().getBeansOfType(vfClass);
            if (beans != null && beans.length == 1) {
                return beans[0];
            }
        } catch (Exception e) {
            if (logger.isDebugEnabled()) {
                logger.debug("Skipping ValidatorFactory auto-detection: {}", e.getMessage());
            }
        }
        return null;
    }

    private void applyProviderEnhancements(@NonNull PersistenceConfiguration configuration) {
        Map<String, Object> extraProps = new HashMap<>();
        applyProviderEnhancements(configuration.provider(), configuration.properties(), extraProps);
        if (!extraProps.isEmpty()) {
            configuration.properties(extraProps);
        }
    }

    private void applyProviderEnhancements(String explicitProvider, @NonNull Map<String, Object> properties) {
        applyProviderEnhancements(explicitProvider, properties, properties);
    }

    private void applyProviderEnhancements(String explicitProvider,
                                           @NonNull Map<String, Object> existingProps,
                                           @NonNull Map<String, Object> targetProps) {
        ClassLoader classLoader = getActivityContext().getClassLoader();
        if (isHibernateProvider(explicitProvider)) {
            if (autoConfigureHibernateClassLoader &&
                    !existingProps.containsKey(HIBERNATE_CLASSLOADERS) &&
                    classLoader != null) {
                targetProps.put(HIBERNATE_CLASSLOADERS, classLoader);
            }
            if (useTenantContext && !existingProps.containsKey(HIBERNATE_TENANT_RESOLVER)) {
                Object resolver = TenantContext.createHibernateTenantIdentifierResolver(defaultTenant, classLoader);
                if (resolver != null) {
                    targetProps.put(HIBERNATE_TENANT_RESOLVER, resolver);
                }
            }
            if (queryMonitorEnabled && !existingProps.containsKey(HIBERNATE_STATEMENT_INSPECTOR)) {
                Object inspector = JpaQueryMonitor.createHibernateStatementInspector(classLoader);
                if (inspector != null) {
                    targetProps.put(HIBERNATE_STATEMENT_INSPECTOR, inspector);
                }
            }
        } else if (isEclipseLinkProvider(explicitProvider)) {
            if (queryMonitorEnabled && !existingProps.containsKey(ECLIPSELINK_SESSION_EVENT_LISTENER)) {
                targetProps.put(ECLIPSELINK_SESSION_EVENT_LISTENER, EclipseLinkQueryMonitorListener.class.getName());
            }
        }
    }

    private boolean isHibernateProvider(String providerName) {
        if (HIBERNATE_PROVIDER.equals(providerName)) {
            return true;
        }
        if (providerName != null) {
            return false;
        }
        ClassLoader classLoader = getActivityContext().getClassLoader();
        return (ClassUtils.isPresent(HIBERNATE_PROVIDER, classLoader) &&
                !ClassUtils.isPresent(ECLIPSELINK_PROVIDER, classLoader));
    }

    private boolean isEclipseLinkProvider(String providerName) {
        if (ECLIPSELINK_PROVIDER.equals(providerName)) {
            return true;
        }
        if (providerName != null) {
            return false;
        }
        ClassLoader classLoader = getActivityContext().getClassLoader();
        return (ClassUtils.isPresent(ECLIPSELINK_PROVIDER, classLoader) &&
                !ClassUtils.isPresent(HIBERNATE_PROVIDER, classLoader));
    }

    /**
     * {@inheritDoc}
     * @return the created {@link EntityManagerFactory} instance.
     */
    @Override
    public EntityManagerFactory getObject() throws Exception {
        return entityManagerFactory;
    }

    /**
     * {@inheritDoc}
     * <p>Closes the {@link EntityManagerFactory} to release its resources.</p>
     */
    @Override
    public void destroy() throws Exception {
        if (registeredAuditingHandler != null) {
            AuditingEntityListener.unregisterHandler(getActivityContext().getClassLoader(), registeredAuditingHandler);
            registeredAuditingHandler = null;
        }
        if (entityManagerFactory != null) {
            if (entityManagerFactory.isOpen()) {
                entityManagerFactory.close();
            }
            entityManagerFactory = null;
        }
    }

    private void configureAuditing() {
        AuditingHandler handlerToUse = this.auditingHandler;
        if (handlerToUse == null) {
            handlerToUse = detectBean(AuditingHandler.class);
        }
        if (handlerToUse == null) {
            AuditorAware<?> resolvedAuditorAware = (this.auditorAware != null ?
                    this.auditorAware : detectBean(AuditorAware.class));
            DateTimeProvider resolvedDateTimeProvider = (this.dateTimeProvider != null ?
                    this.dateTimeProvider : detectBean(DateTimeProvider.class));
            if (resolvedAuditorAware != null || resolvedDateTimeProvider != null) {
                handlerToUse = new AuditingHandler();
                if (resolvedAuditorAware != null) {
                    handlerToUse.setAuditorAware(resolvedAuditorAware);
                }
                if (resolvedDateTimeProvider != null) {
                    handlerToUse.setDateTimeProvider(resolvedDateTimeProvider);
                }
            }
        } else {
            if (this.auditorAware != null && handlerToUse.getAuditorAware() == null) {
                handlerToUse.setAuditorAware(this.auditorAware);
            }
            if (this.dateTimeProvider != null) {
                handlerToUse.setDateTimeProvider(this.dateTimeProvider);
            }
        }
        if (handlerToUse != null) {
            AuditingEntityListener.registerHandler(getActivityContext().getClassLoader(), handlerToUse);
            this.registeredAuditingHandler = handlerToUse;
        }
    }

    @Nullable
    private <T> T detectBean(Class<T> type) {
        try {
            T[] beans = getBeanRegistry().getBeansOfType(type);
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

    /**
     * Scans the configured packages (or the bean registry's base packages) for JPA managed
     * classes annotated with {@link Entity}, {@link MappedSuperclass}, {@link Embeddable},
     * or {@link Converter} and adds them to the persistence configuration.
     * @param configuration the persistence configuration to update
     * @throws IOException if an I/O error occurs during classpath scanning
     */
    private void scanManagedClasses(@NonNull PersistenceConfiguration configuration) throws IOException {
        Collection<String> packages;
        if (packagesToScan != null) {
            packages = new LinkedHashSet<>();
            for (String pkg : packagesToScan) {
                if (pkg != null && !pkg.isEmpty()) {
                    packages.add(pkg);
                }
            }
        } else {
            packages = getBeanRegistry().getBasePackages();
        }
        if (packages.isEmpty()) {
            return;
        }

        Set<Class<?>> discovered = new LinkedHashSet<>(configuration.managedClasses());
        ClassScanner scanner = new ClassScanner(getActivityContext().getClassLoader());
        for (String basePackage : packages) {
            scanner.scan(basePackage + ".**", (resourceName, targetClass) -> {
                if (isManagedClass(targetClass) && discovered.add(targetClass)) {
                    configuration.managedClass(targetClass);
                }
            });
        }
    }

    /**
     * Determines whether the given class is a JPA managed class.
     * @param targetClass the class to inspect
     * @return {@code true} if the class carries a JPA managed type annotation, {@code false} otherwise
     */
    protected boolean isManagedClass(@NonNull Class<?> targetClass) {
        if (targetClass.isInterface() || targetClass.isAnnotation()) {
            return false;
        }
        return (targetClass.isAnnotationPresent(Entity.class) ||
                targetClass.isAnnotationPresent(MappedSuperclass.class) ||
                targetClass.isAnnotationPresent(Embeddable.class) ||
                targetClass.isAnnotationPresent(Converter.class));
    }

    /**
     * Ensures that the {@link EntityManagerFactory} has not already been initialized.
     * @throws IllegalStateException if already initialized
     */
    protected void checkNotInitialized() {
        Assert.state(entityManagerFactory == null,
                getClass().getSimpleName() + " has already been initialized and cannot be modified");
    }

}
