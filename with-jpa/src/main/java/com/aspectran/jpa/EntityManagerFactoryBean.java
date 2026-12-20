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
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassScanner;
import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.spi.PersistenceProvider;
import org.jspecify.annotations.NonNull;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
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

    private static final String JAKARTA_NON_JTA_DATASOURCE = "jakarta.persistence.nonJtaDataSource";

    private static final String JAKARTA_JTA_DATASOURCE = "jakarta.persistence.jtaDataSource";

    private String persistenceUnitName;

    private String provider;

    private PersistenceUnitTransactionType transactionType;

    private DataSource nonJtaDataSource;

    private String nonJtaDataSourceName;

    private DataSource jtaDataSource;

    private String jtaDataSourceName;

    private SharedCacheMode sharedCacheMode;

    private ValidationMode validationMode;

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
            PersistenceConfiguration configuration = configuration();
            if (configuration == null) {
                Assert.hasText(persistenceUnitName, "persistenceUnitName must not be null or empty");
                configuration = new PersistenceConfiguration(persistenceUnitName);
            }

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
            preConfigure(propertiesToUse);
            configuration.properties(propertiesToUse);

            // Find all managed classes
            scanManagedClasses(configuration);

            preConfigure(configuration);

            entityManagerFactory = configuration.createEntityManagerFactory();
            postConfigure(entityManagerFactory);
        }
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
        if (entityManagerFactory != null) {
            if (entityManagerFactory.isOpen()) {
                entityManagerFactory.close();
            }
            entityManagerFactory = null;
        }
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
