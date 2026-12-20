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
package com.aspectran.mybatis.mapper;

import com.aspectran.core.component.bean.NoSuchBeanException;
import com.aspectran.core.component.bean.NoUniqueBeanException;
import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.core.component.bean.aware.ActivityContextAware;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.mybatis.SqlSessionProvider;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassScanner;
import org.apache.ibatis.session.Configuration;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Package scanner and registry for MyBatis mapper interfaces.
 *
 * <p>Scans configured {@link #setBasePackages(String...) basePackages} for mapper
 * interfaces (optionally filtered by {@link Mapper} or a custom annotation),
 * ensures they are registered in MyBatis {@link Configuration}, and caches
 * Aspectran-advised mapper proxies backed by {@link SqlSessionProvider}.</p>
 */
public class MapperScanner implements ActivityContextAware, InitializableBean {

    private ActivityContext activityContext;

    private SqlSessionProvider sqlSessionProvider;

    private String sqlSessionProviderBeanId;

    private String[] basePackages;

    @Nullable
    private Class<? extends Annotation> annotationClass = Mapper.class;

    private boolean addToConfig = true;

    private final Map<Class<?>, Object> mappers = new LinkedHashMap<>();

    @Override
    public void setActivityContext(@NonNull ActivityContext activityContext) {
        this.activityContext = activityContext;
    }

    /**
     * Returns the {@link SqlSessionProvider} backing scanned mappers.
     * @return the sql session provider
     */
    public SqlSessionProvider getSqlSessionProvider() {
        return sqlSessionProvider;
    }

    /**
     * Sets the {@link SqlSessionProvider} backing scanned mappers.
     * @param sqlSessionProvider the sql session provider
     */
    public void setSqlSessionProvider(SqlSessionProvider sqlSessionProvider) {
        this.sqlSessionProvider = sqlSessionProvider;
    }

    /**
     * Returns the bean ID of the {@link SqlSessionProvider} to resolve from the registry.
     * @return the sql session provider bean ID
     */
    public String getSqlSessionProviderBeanId() {
        return sqlSessionProviderBeanId;
    }

    /**
     * Sets the bean ID of the {@link SqlSessionProvider} to resolve when
     * {@link #setSqlSessionProvider(SqlSessionProvider)} is not called directly.
     * @param sqlSessionProviderBeanId the sql session provider bean ID
     */
    public void setSqlSessionProviderBeanId(String sqlSessionProviderBeanId) {
        this.sqlSessionProviderBeanId = sqlSessionProviderBeanId;
    }

    /**
     * Returns the base packages scanned for mapper interfaces.
     * @return the base packages
     */
    public String[] getBasePackages() {
        return (basePackages != null ? basePackages.clone() : null);
    }

    /**
     * Sets the base packages to scan for MyBatis mapper interfaces.
     * @param basePackages the base package names
     */
    public void setBasePackages(String... basePackages) {
        this.basePackages = (basePackages != null ? basePackages.clone() : null);
    }

    /**
     * Returns the marker annotation required on scanned mapper interfaces, or {@code null}
     * if all interfaces in {@code basePackages} are included.
     * @return the marker annotation class, or {@code null}
     */
    @Nullable
    public Class<? extends Annotation> getAnnotationClass() {
        return annotationClass;
    }

    /**
     * Sets the marker annotation required on scanned mapper interfaces (defaults to
     * {@link Mapper}). Pass {@code null} to include all interfaces in {@code basePackages}.
     * @param annotationClass the marker annotation class, or {@code null}
     */
    public void setAnnotationClass(@Nullable Class<? extends Annotation> annotationClass) {
        this.annotationClass = annotationClass;
    }

    /**
     * Returns whether discovered mapper interfaces are automatically registered with
     * MyBatis {@link Configuration}.
     * @return {@code true} if added automatically (default), {@code false} otherwise
     */
    public boolean isAddToConfig() {
        return addToConfig;
    }

    /**
     * Sets whether discovered mapper interfaces are automatically registered with
     * MyBatis {@link Configuration}.
     * @param addToConfig {@code true} to register automatically, {@code false} otherwise
     */
    public void setAddToConfig(boolean addToConfig) {
        this.addToConfig = addToConfig;
    }

    @Override
    public void initialize() throws Exception {
        Assert.state(activityContext != null, "No ActivityContext injected");
        if (sqlSessionProvider == null) {
            sqlSessionProvider = resolveSqlSessionProvider();
        }
        Assert.notEmpty(basePackages, "basePackages must not be null or empty");

        Set<Class<?>> discovered = scanMapperInterfaces(activityContext.getClassLoader(), basePackages, annotationClass);
        for (Class<?> mapperType : discovered) {
            Object proxy = MapperFactoryBean.getMapper(sqlSessionProvider, mapperType, addToConfig);
            mappers.put(mapperType, proxy);
        }
    }

    /**
     * Returns the cached AOP-advised mapper proxy for the given interface.
     * @param <T> the mapper interface type
     * @param mapperType the mapper interface class
     * @return the mapper proxy
     * @throws IllegalArgumentException if {@code mapperType} was not discovered by this scanner
     */
    @SuppressWarnings("unchecked")
    public <T> T getMapper(@NonNull Class<T> mapperType) {
        Assert.notNull(mapperType, "mapperType must not be null");
        Object proxy = mappers.get(mapperType);
        if (proxy == null) {
            throw new IllegalArgumentException("No scanned mapper found for type: " + mapperType.getName());
        }
        return (T) proxy;
    }

    /**
     * Returns whether a mapper of the given interface type was scanned and registered.
     * @param mapperType the mapper interface class
     * @return {@code true} if present, {@code false} otherwise
     */
    public boolean hasMapper(@Nullable Class<?> mapperType) {
        return (mapperType != null && mappers.containsKey(mapperType));
    }

    /**
     * Returns an unmodifiable set of all discovered mapper interface classes.
     * @return the set of mapper interfaces
     */
    public Set<Class<?>> getMapperTypes() {
        return Collections.unmodifiableSet(mappers.keySet());
    }

    /**
     * Returns the number of discovered and registered mappers.
     * @return the mapper count
     */
    public int getMapperCount() {
        return mappers.size();
    }

    /**
     * Scans the specified packages for mapper interfaces matching the optional marker annotation.
     * @param classLoader the class loader to scan with
     * @param packages the base packages to scan
     * @param markerAnnotation optional marker annotation, or {@code null} for all interfaces
     * @return set of matching mapper interfaces
     * @throws IOException if an I/O error occurs during classpath scanning
     */
    public static @NonNull Set<Class<?>> scanMapperInterfaces(@NonNull ClassLoader classLoader,
                                                              String @NonNull [] packages,
                                                              @Nullable Class<? extends Annotation> markerAnnotation)
            throws IOException {
        Set<Class<?>> result = new LinkedHashSet<>();
        ClassScanner scanner = new ClassScanner(classLoader);
        for (String basePackage : packages) {
            if (basePackage == null || basePackage.isEmpty()) {
                continue;
            }
            scanner.scan(basePackage + ".**", (resourceName, targetClass) -> {
                if (targetClass.isInterface() && !targetClass.isAnnotation() &&
                        (markerAnnotation == null || targetClass.isAnnotationPresent(markerAnnotation))) {
                    result.add(targetClass);
                }
            });
        }
        return result;
    }

    private @NonNull SqlSessionProvider resolveSqlSessionProvider() {
        try {
            return activityContext.getBeanRegistry().getBean(SqlSessionProvider.class, sqlSessionProviderBeanId);
        } catch (NoSuchBeanException e) {
            if (sqlSessionProviderBeanId != null) {
                throw new IllegalStateException("Cannot resolve SqlSessionProvider with bean id '" +
                        sqlSessionProviderBeanId + "'", e);
            }
            throw new IllegalStateException("No SqlSessionProvider bean found", e);
        } catch (NoUniqueBeanException e) {
            throw new IllegalStateException("No unique SqlSessionProvider bean found; " +
                    "please specify sqlSessionProvider or sqlSessionProviderBeanId", e);
        }
    }

}
