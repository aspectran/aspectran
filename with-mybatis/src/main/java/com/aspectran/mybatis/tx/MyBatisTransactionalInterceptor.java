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
package com.aspectran.mybatis.tx;

import com.aspectran.core.component.bean.proxy.BeanMethodInterceptor;
import com.aspectran.core.component.bean.proxy.MethodInvocation;
import com.aspectran.core.context.ActivityContext;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.lang.reflect.Method;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@link BeanMethodInterceptor} that applies MyBatis transaction boundaries
 * for beans and methods annotated with {@link Transactional}.
 */
public class MyBatisTransactionalInterceptor implements BeanMethodInterceptor {

    private final SqlSessionTransactionTemplate transactionTemplate;

    /**
     * Instantiates a new {@code MyBatisTransactionalInterceptor} for the given context.
     * @param activityContext the activity context
     */
    public MyBatisTransactionalInterceptor(@NonNull ActivityContext activityContext) {
        this.transactionTemplate = new SqlSessionTransactionTemplate();
        this.transactionTemplate.setActivityContext(activityContext);
    }

    /**
     * Registers a {@code MyBatisTransactionalInterceptor} on the given context if one
     * is not already registered.
     * @param activityContext the activity context
     */
    public static void registerIfAbsent(@NonNull ActivityContext activityContext) {
        for (BeanMethodInterceptor existing : activityContext.getBeanMethodInterceptors()) {
            if (existing instanceof MyBatisTransactionalInterceptor) {
                return;
            }
        }
        activityContext.addBeanMethodInterceptor(new MyBatisTransactionalInterceptor(activityContext));
    }

    @Override
    public boolean supports(@NonNull Class<?> targetClass, @NonNull Method method) {
        if (method.getDeclaringClass() == Object.class) {
            return false;
        }
        return (findTransactionalAnnotation(targetClass, method) != null);
    }

    @Override
    public Object invoke(@NonNull MethodInvocation invocation) throws Exception {
        Transactional tx = findTransactionalAnnotation(invocation.getTargetClass(), invocation.getMethod());
        if (tx == null) {
            return invocation.proceed();
        }
        TransactionDefinition definition = buildDefinition(tx);
        AtomicReference<Exception> checkedException = new AtomicReference<>();
        try {
            return transactionTemplate.execute(definition, status -> {
                try {
                    return invocation.proceed();
                } catch (RuntimeException | Error ex) {
                    throw ex;
                } catch (Exception ex) {
                    checkedException.set(ex);
                    throw new CheckedExceptionWrapper(ex);
                }
            });
        } catch (CheckedExceptionWrapper wrapper) {
            throw wrapper.getCause();
        } catch (UndeclaredThrowableException ex) {
            if (checkedException.get() != null) {
                throw checkedException.get();
            }
            if (ex.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw ex;
        }
    }

    @Nullable
    private static Transactional findTransactionalAnnotation(@NonNull Class<?> targetClass, @NonNull Method method) {
        Transactional ann = method.getAnnotation(Transactional.class);
        if (ann != null) {
            return ann;
        }
        try {
            Method targetMethod = targetClass.getMethod(method.getName(), method.getParameterTypes());
            ann = targetMethod.getAnnotation(Transactional.class);
            if (ann != null) {
                return ann;
            }
        } catch (NoSuchMethodException ignored) {
            // Fall through to class-level lookup
        }
        ann = targetClass.getAnnotation(Transactional.class);
        if (ann != null) {
            return ann;
        }
        return method.getDeclaringClass().getAnnotation(Transactional.class);
    }

    @NonNull
    private static TransactionDefinition buildDefinition(@NonNull Transactional tx) {
        TransactionDefinition.Builder builder = TransactionDefinition.builder()
                .propagation(tx.propagation())
                .readOnly(tx.readOnly())
                .timeoutSeconds(tx.timeoutSeconds());
        if (tx.executorType().length > 0) {
            builder.executorType(tx.executorType()[0]);
        }
        if (tx.isolationLevel().length > 0) {
            builder.isolationLevel(tx.isolationLevel()[0]);
        }
        if (tx.rollbackFor().length > 0) {
            builder.rollbackFor(tx.rollbackFor());
        }
        if (tx.noRollbackFor().length > 0) {
            builder.noRollbackFor(tx.noRollbackFor());
        }
        return builder.build();
    }

    private static final class CheckedExceptionWrapper extends RuntimeException {

        @Serial
        private static final long serialVersionUID = -356634686285341564L;

        CheckedExceptionWrapper(@NonNull Exception cause) {
            super(cause);
        }

        @Override
        public synchronized Exception getCause() {
            return (Exception) super.getCause();
        }

    }

}
