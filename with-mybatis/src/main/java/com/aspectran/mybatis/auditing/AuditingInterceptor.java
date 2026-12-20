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
package com.aspectran.mybatis.auditing;

import com.aspectran.utils.Assert;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * MyBatis {@link Interceptor} that intercepts {@code Executor.update(MappedStatement, Object)}
 * and delegates to {@link AuditingHandler} to automatically populate {@link CreatedDate},
 * {@link LastModifiedDate}, {@link CreatedBy}, and {@link LastModifiedBy} fields on
 * parameter objects before statement execution.
 *
 * <p>Supports single parameter POJOs as well as collections, arrays, and MyBatis
 * {@code @Param} parameter maps (deduplicating alias entries such as {@code param1}).</p>
 */
@Intercepts({
    @Signature(
        type = Executor.class,
        method = "update",
        args = { MappedStatement.class, Object.class }
    )
})
public class AuditingInterceptor implements Interceptor {

    private AuditingHandler auditingHandler;

    /**
     * Constructs an {@code AuditingInterceptor} with a default {@link AuditingHandler}.
     */
    public AuditingInterceptor() {
        this.auditingHandler = new AuditingHandler();
    }

    /**
     * Constructs an {@code AuditingInterceptor} backed by the given {@link AuditingHandler}.
     * @param auditingHandler the auditing handler
     */
    public AuditingInterceptor(@NonNull AuditingHandler auditingHandler) {
        Assert.notNull(auditingHandler, "auditingHandler must not be null");
        this.auditingHandler = auditingHandler;
    }

    /**
     * Returns the {@link AuditingHandler} used by this interceptor.
     * @return the auditing handler
     */
    public AuditingHandler getAuditingHandler() {
        return auditingHandler;
    }

    /**
     * Sets the {@link AuditingHandler} used by this interceptor.
     * @param auditingHandler the auditing handler
     */
    public void setAuditingHandler(@NonNull AuditingHandler auditingHandler) {
        Assert.notNull(auditingHandler, "auditingHandler must not be null");
        this.auditingHandler = auditingHandler;
    }

    @Override
    public Object intercept(@NonNull Invocation invocation) throws Throwable {
        Object[] args = invocation.getArgs();
        if (args != null && args.length >= 2 && args[0] instanceof MappedStatement ms) {
            SqlCommandType commandType = ms.getSqlCommandType();
            Object parameter = args[1];
            if (parameter != null &&
                    (commandType == SqlCommandType.INSERT || commandType == SqlCommandType.UPDATE)) {
                boolean isInsert = (commandType == SqlCommandType.INSERT);
                Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                applyAuditing(parameter, isInsert, visited);
            }
        }
        return invocation.proceed();
    }

    private void applyAuditing(@Nullable Object candidate, boolean isInsert, @NonNull Set<Object> visited) {
        if (candidate == null || !visited.add(candidate)) {
            return;
        }
        if (candidate instanceof Map<?, ?> map) {
            for (Object value : map.values()) {
                applyAuditing(value, isInsert, visited);
            }
        } else if (candidate instanceof Iterable<?> iterable) {
            for (Object element : iterable) {
                applyAuditing(element, isInsert, visited);
            }
        } else if (candidate instanceof Object[] array) {
            for (Object element : array) {
                applyAuditing(element, isInsert, visited);
            }
        } else {
            Class<?> type = candidate.getClass();
            String pkgName = type.getPackageName();
            if (pkgName.startsWith("java.") || pkgName.startsWith("javax.") || type.isPrimitive()) {
                return;
            }
            if (isInsert) {
                auditingHandler.markCreated(candidate);
            } else {
                auditingHandler.markModified(candidate);
            }
        }
    }

}
