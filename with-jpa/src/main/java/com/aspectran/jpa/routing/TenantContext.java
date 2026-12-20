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
package com.aspectran.jpa.routing;

import com.aspectran.utils.Assert;
import com.aspectran.utils.ClassUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Proxy;
import java.util.function.Supplier;

/**
 * Thread-bound holder for the current tenant identifier in multi-tenant
 * JPA applications.
 *
 * <p>Can be used both with {@link MultiDataSourceEntityManagerAgent} (database-per-tenant)
 * and with Hibernate's {@code CurrentTenantIdentifierResolver} (schema-per-tenant or
 * discriminator-column multi-tenancy) via {@link #createHibernateTenantIdentifierResolver}.</p>
 */
public final class TenantContext {

    private static final String HIBERNATE_TENANT_RESOLVER =
            "org.hibernate.context.spi.CurrentTenantIdentifierResolver";

    private static final ThreadLocal<String> currentTenant = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * Returns the tenant identifier bound to the current thread, or {@code null}.
     * @return the current tenant identifier
     */
    @Nullable
    public static String getCurrentTenant() {
        return currentTenant.get();
    }

    /**
     * Binds the given tenant identifier to the current thread.
     * Passing {@code null} clears the binding.
     * @param tenantId the tenant identifier
     */
    public static void setCurrentTenant(@Nullable String tenantId) {
        if (tenantId == null) {
            currentTenant.remove();
        } else {
            currentTenant.set(tenantId);
        }
    }

    /**
     * Clears the tenant identifier bound to the current thread.
     */
    public static void clear() {
        currentTenant.remove();
    }

    /**
     * Executes the given {@link Supplier} with the specified tenant bound to the
     * current thread, restoring any previous tenant binding afterward.
     * @param <T> the result type
     * @param tenantId the tenant identifier to bind
     * @param action the action to execute
     * @return the result returned by {@code action}
     */
    public static <T> T executeWithTenant(@Nullable String tenantId, @NonNull Supplier<T> action) {
        Assert.notNull(action, "action must not be null");
        String previous = currentTenant.get();
        setCurrentTenant(tenantId);
        try {
            return action.get();
        } finally {
            setCurrentTenant(previous);
        }
    }

    /**
     * Executes the given {@link Runnable} with the specified tenant bound to the
     * current thread, restoring any previous tenant binding afterward.
     * @param tenantId the tenant identifier to bind
     * @param action the action to execute
     */
    public static void runWithTenant(@Nullable String tenantId, @NonNull Runnable action) {
        Assert.notNull(action, "action must not be null");
        executeWithTenant(tenantId, () -> {
            action.run();
            return null;
        });
    }

    /**
     * Creates a dynamic proxy implementing Hibernate's
     * {@code org.hibernate.context.spi.CurrentTenantIdentifierResolver} backed by
     * {@link #getCurrentTenant()}, falling back to {@code defaultTenant} when unset.
     * @param defaultTenant fallback tenant identifier when {@link #getCurrentTenant()} is null
     * @param classLoader the class loader used to load Hibernate interfaces
     * @return the resolver instance, or {@code null} if Hibernate is not present
     */
    @Nullable
    public static Object createHibernateTenantIdentifierResolver(@Nullable String defaultTenant,
                                                                 @Nullable ClassLoader classLoader) {
        return createHibernateTenantIdentifierResolver(TenantContext::getCurrentTenant, defaultTenant, classLoader);
    }

    /**
     * Creates a dynamic proxy implementing Hibernate's
     * {@code org.hibernate.context.spi.CurrentTenantIdentifierResolver} backed by
     * the given supplier, falling back to {@code defaultTenant} when the supplier returns null.
     * @param tenantSupplier the supplier resolving the current tenant identifier
     * @param defaultTenant fallback tenant identifier
     * @param classLoader the class loader used to load Hibernate interfaces
     * @return the resolver instance, or {@code null} if Hibernate is not present
     */
    @Nullable
    public static Object createHibernateTenantIdentifierResolver(@NonNull Supplier<String> tenantSupplier,
                                                                 @Nullable String defaultTenant,
                                                                 @Nullable ClassLoader classLoader) {
        Assert.notNull(tenantSupplier, "tenantSupplier must not be null");
        ClassLoader cl = (classLoader != null ? classLoader : TenantContext.class.getClassLoader());
        if (!ClassUtils.isPresent(HIBERNATE_TENANT_RESOLVER, cl)) {
            return null;
        }
        try {
            Class<?> resolverInterface = ClassUtils.classForName(HIBERNATE_TENANT_RESOLVER, false, cl);
            return Proxy.newProxyInstance(cl, new Class<?>[] { resolverInterface }, (proxy, method, args) -> {
                String name = method.getName();
                if ("resolveCurrentTenantIdentifier".equals(name)) {
                    String tenant = tenantSupplier.get();
                    return (tenant != null ? tenant : defaultTenant);
                }
                if ("validateExistingCurrentSessions".equals(name)) {
                    return Boolean.TRUE;
                }
                if ("isRoot".equals(name)) {
                    return Boolean.FALSE;
                }
                if ("toString".equals(name)) {
                    return "AspectranHibernateTenantIdentifierResolver[default=" + defaultTenant + "]";
                }
                if ("hashCode".equals(name)) {
                    return System.identityHashCode(proxy);
                }
                if ("equals".equals(name)) {
                    return (proxy == args[0]);
                }
                return null;
            });
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

}
