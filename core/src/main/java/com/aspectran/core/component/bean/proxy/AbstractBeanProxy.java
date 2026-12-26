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
package com.aspectran.core.component.bean.proxy;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.activity.ProxyActivity;
import com.aspectran.core.activity.aspect.AdviceConstraintViolationException;
import com.aspectran.core.activity.aspect.AdviceException;
import com.aspectran.core.component.aspect.AdviceRuleRegistry;
import com.aspectran.core.component.aspect.AspectRuleRegistry;
import com.aspectran.core.component.aspect.RelevantAspectRuleHolder;
import com.aspectran.core.component.aspect.pointcut.PointcutPattern;
import com.aspectran.core.component.bean.annotation.Advisable;
import com.aspectran.core.component.bean.annotation.Async;
import com.aspectran.core.component.bean.async.AsyncExecutionException;
import com.aspectran.core.component.bean.async.AsyncTaskExecutor;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.NoActivityStateException;
import com.aspectran.core.context.rule.AdviceRule;
import com.aspectran.core.context.rule.AspectRule;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.ExceptionRule;
import com.aspectran.core.context.rule.SettingsAdviceRule;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.thread.ThreadContextHelper;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;

/**
 * Base support class for bean proxies that apply Aspectran AOP advice.
 * <p>This class handles the core logic of intercepting method invocations,
 * applying relevant advice (before, after, thrown, finally), and managing
 * synchronous and asynchronous executions.</p>
 *
 * <p>Created: 2017. 1. 27.</p>
 */
public abstract class AbstractBeanProxy {

    private static final Logger logger = LoggerFactory.getLogger(AbstractBeanProxy.class);

    private final ActivityContext context;

    private final AspectRuleRegistry aspectRuleRegistry;

    @Nullable
    private final Map<Method, List<HintParameters>> methodHints;

    private final ConcurrentMap<Method, MethodProfile> methodProfileCache = new ConcurrentHashMap<>();

    /**
     * Creates a new AbstractBeanProxy.
     * @param context the activity context
     */
    public AbstractBeanProxy(@NonNull ActivityContext context) {
        this(context, null);
    }

    /**
     * Creates a new AbstractBeanProxy with pre-scanned method hints.
     * @param context the activity context
     * @param methodHints the map of method hints, or {@code null} if none
     */
    public AbstractBeanProxy(@NonNull ActivityContext context,
                             @Nullable Map<Method, List<HintParameters>> methodHints) {
        this.context = context;
        this.aspectRuleRegistry = context.getAspectRuleRegistry();
        this.methodHints = (methodHints != null && !methodHints.isEmpty() ? methodHints : null);
    }

    /**
     * Returns the {@code BeanRule} for the bean being proxied.
     * @return the bean rule
     */
    protected abstract BeanRule getBeanRule();

    /**
     * Intercepts a method invocation. If the method is advisable (annotated with
     * {@link Advisable} or {@link Async}), it applies AOP advice. Otherwise,
     * it invokes the original method directly.
     * @param method the method being invoked
     * @param args the arguments to the method
     * @param superInvoker a callback to invoke the original (super) method
     * @return the result of the method invocation
     * @throws Exception if the invocation fails
     */
    protected Object invoke(@NonNull Method method, Object[] args, @NonNull SuperInvoker superInvoker)
            throws Exception {
        return invoke(this, method, args, superInvoker);
    }

    /**
     * Intercepts a method invocation, applying registered {@link BeanMethodInterceptor}s,
     * AOP advice (for {@link Advisable} or {@link Async} methods), and method hints.
     * @param target the target bean or proxy instance
     * @param method the method being invoked
     * @param args the arguments to the method
     * @param superInvoker a callback to invoke the original (super) method
     * @return the result of the method invocation
     * @throws Exception if the invocation fails
     */
    protected Object invoke(
            @NonNull Object target, @NonNull Method method, Object[] args,
            @NonNull SuperInvoker superInvoker) throws Exception {
        MethodProfile profile = resolveMethodProfile(method);
        List<BeanMethodInterceptor> interceptors = profile.interceptors();
        if (interceptors.isEmpty()) {
            return invokeCore(method, args, superInvoker, profile, true);
        }

        List<HintParameters> hints = profile.hints();
        Activity hintActivity = null;
        int pushedCount = 0;
        if (hints != null && context.hasCurrentActivity()) {
            hintActivity = context.getCurrentActivity();
            pushedCount = hintActivity.pushHint(hints);
        }
        try {
            Class<?> targetClass = getBeanRule().getTargetBeanClass();
            MethodInvocation chain = new InterceptorChain(
                    this, context, getBeanRule(), target, targetClass, method, args,
                    profile, superInvoker, interceptors, pushedCount == 0);
            return chain.proceed();
        } finally {
            if (pushedCount > 0) {
                hintActivity.popHint(pushedCount);
            }
        }
    }

    private Object invokeCore(
            @NonNull Method method, Object[] args, @NonNull SuperInvoker superInvoker,
            @NonNull MethodProfile profile, boolean applyMethodHints) throws Exception {
        if (profile.advisable()) {
            Activity activity = (context.hasCurrentActivity() ? context.getCurrentActivity() : null);
            Async async = profile.async();
            if (activity == null && async == null) {
                String beanId = getBeanRule().getId();
                String className = getBeanRule().getClassName();
                String methodName = method.getName();
                AdviceRuleRegistry adviceRuleRegistry = retrieveAdviceRuleRegistry(null, beanId, className, methodName);
                if (adviceRuleRegistry != null) {
                    throw new NoActivityStateException();
                }
            }
            if (async != null) {
                return invokeAsync(method, args, superInvoker, profile, async, activity);
            } else {
                return invokeSync(method, superInvoker, profile, activity, null, applyMethodHints);
            }
        }
        if (applyMethodHints && profile.hints() != null) {
            Activity activity = (context.hasCurrentActivity() ? context.getCurrentActivity() : null);
            if (activity != null) {
                int pushedCount = activity.pushHint(profile.hints());
                try {
                    return superInvoker.invoke();
                } finally {
                    activity.popHint(pushedCount);
                }
            }
        }
        return superInvoker.invoke();
    }

    @NonNull
    private MethodProfile resolveMethodProfile(@NonNull Method method) {
        List<BeanMethodInterceptor> all = context.getBeanMethodInterceptors();
        MethodProfile cached = methodProfileCache.get(method);
        if (cached != null && cached.sourceInterceptors() == all) {
            return cached;
        }
        Async async;
        boolean advisable;
        List<HintParameters> hints;
        if (cached != null) {
            async = cached.async();
            advisable = cached.advisable();
            hints = cached.hints();
        } else {
            async = method.getAnnotation(Async.class);
            advisable = (async != null || method.isAnnotationPresent(Advisable.class));
            hints = (methodHints != null ? methodHints.get(method) : null);
        }
        List<BeanMethodInterceptor> interceptors = matchInterceptors(method, all);
        MethodProfile profile = new MethodProfile(advisable, async, hints, all, interceptors);
        methodProfileCache.put(method, profile);
        return profile;
    }

    @NonNull
    private List<BeanMethodInterceptor> matchInterceptors(
            @NonNull Method method,
            @NonNull List<BeanMethodInterceptor> all) {
        if (all.isEmpty()) {
            return Collections.emptyList();
        }
        Class<?> targetClass = getBeanRule().getTargetBeanClass();
        List<BeanMethodInterceptor> matched = null;
        for (BeanMethodInterceptor interceptor : all) {
            if (interceptor.supports(targetClass, method)) {
                if (matched == null) {
                    matched = new ArrayList<>(2);
                }
                matched.add(interceptor);
            }
        }
        return (matched != null ? Collections.unmodifiableList(matched) : Collections.emptyList());
    }

    private record MethodProfile(
            boolean advisable,
            @Nullable Async async,
            @Nullable List<HintParameters> hints,
            List<BeanMethodInterceptor> sourceInterceptors,
            List<BeanMethodInterceptor> interceptors) {
    }

    private static final class InterceptorChain implements MethodInvocation {

        private final AbstractBeanProxy proxy;
        private final ActivityContext activityContext;
        private final BeanRule beanRule;
        private final Object target;
        private final Class<?> targetClass;
        private final Method method;
        private final Object[] arguments;
        private final MethodProfile profile;
        private final SuperInvoker superInvoker;
        private final List<BeanMethodInterceptor> interceptors;
        private final boolean applyMethodHints;
        private int index;

        private InterceptorChain(AbstractBeanProxy proxy,
                                 ActivityContext activityContext,
                                 BeanRule beanRule,
                                 Object target,
                                 Class<?> targetClass,
                                 Method method,
                                 Object[] arguments,
                                 MethodProfile profile,
                                 SuperInvoker superInvoker,
                                 List<BeanMethodInterceptor> interceptors,
                                 boolean applyMethodHints) {
            this.proxy = proxy;
            this.activityContext = activityContext;
            this.beanRule = beanRule;
            this.target = target;
            this.targetClass = targetClass;
            this.method = method;
            this.arguments = arguments;
            this.profile = profile;
            this.superInvoker = superInvoker;
            this.interceptors = interceptors;
            this.applyMethodHints = applyMethodHints;
        }

        @Override
        @NonNull
        public ActivityContext getActivityContext() {
            return activityContext;
        }

        @Override
        @NonNull
        public BeanRule getBeanRule() {
            return beanRule;
        }

        @Override
        @NonNull
        public Object getTarget() {
            return target;
        }

        @Override
        @NonNull
        public Class<?> getTargetClass() {
            return targetClass;
        }

        @Override
        @NonNull
        public Method getMethod() {
            return method;
        }

        @Override
        public Object[] getArguments() {
            return arguments;
        }

        @Override
        public Object proceed() throws Exception {
            if (index < interceptors.size()) {
                return interceptors.get(index++).invoke(this);
            }
            return proxy.invokeCore(method, arguments, superInvoker, profile, applyMethodHints);
        }

    }

    /**
     * Handles the asynchronous invocation of a method.
     * It submits the task to an {@link AsyncTaskExecutor} and returns a {@link Future}
     * if the method has a return value, otherwise returns null.
     * @param method the method to invoke asynchronously
     * @param args the method arguments
     * @param superInvoker a callback to invoke the original method
     * @param profile the cached method profile
     * @param async the {@link Async} annotation instance
     * @param activity the current activity
     * @return a {@link Future} representing the result of the async computation, or null for void methods
     * @throws Exception if submitting the task fails
     */
    @Nullable
    private Object invokeAsync(
            @NonNull Method method, Object[] args, SuperInvoker superInvoker,
            @NonNull MethodProfile profile, Async async, @Nullable Activity activity) throws Exception {
        AsyncTaskExecutor executor = findAsyncExecutor(async);
        if (method.getReturnType() != Void.TYPE && !Future.class.isAssignableFrom(method.getReturnType())) {
            throw new AsyncExecutionException("Cannot use @Async on a method that does not return void or Future: " + method);
        }
        if (method.getReturnType() == Void.TYPE) {
            executor.execute(() -> {
                try {
                    invokeAsync(method, args, superInvoker, profile, activity, executor);
                } catch (Exception e) {
                    // The exception is handled by the uncaught exception handler, so no need to rethrow.
                }
            });
            return null;
        } else {
            return executor.submit(() -> {
                try {
                    return invokeAsync(method, args, superInvoker, profile, activity, executor);
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            });
        }
    }

    /**
     * The core logic for an asynchronous method invocation, executed within a worker thread.
     * It sets up a {@link ProxyActivity} to ensure the activity context is available
     * and then proceeds with a synchronous-style advice execution.
     * @param method the method to invoke
     * @param args the method arguments
     * @param superInvoker a callback to invoke the original method
     * @param profile the cached method profile
     * @param activity the original activity from the calling thread
     * @param executor the async task executor
     * @return the result of the method invocation
     * @throws Exception if the invocation fails
     */
    private Object invokeAsync(
            @NonNull Method method, Object[] args, SuperInvoker superInvoker,
            @NonNull MethodProfile profile, @Nullable Activity activity,
            AsyncTaskExecutor executor) throws Exception {
        return ThreadContextHelper.call(context.getClassLoader(), () -> {
            try {
                final Activity proxyActivity;
                Object result;
                if (activity == null) {
                    // When there is no parent activity, the proxy activity itself becomes the execution subject.
                    proxyActivity = new ProxyActivity(context);
                    result = proxyActivity.perform(() -> invokeSync(method, superInvoker, profile, proxyActivity, null, true));
                } else {
                    // The proxy activity serves only as a wrapper, and the actual execution subject is the parent activity.
                    proxyActivity = new ProxyActivity(activity);
                    result = proxyActivity.perform(() -> invokeSync(method, superInvoker, profile, activity, proxyActivity, true));
                }
                if (result instanceof Future<?> future) {
                    return future.get();
                } else {
                    return result;
                }
            } catch (Exception e) {
                if (executor.getAsyncUncaughtExceptionHandler() != null) {
                    Exception cause = e;
                    if (e instanceof ActivityPerformException && e.getCause() instanceof Exception ex) {
                        cause = ex;
                    }
                    executor.getAsyncUncaughtExceptionHandler().handleUncaughtException(cause, method, args);
                }
                throw e;
            }
        });
    }

    /**
     * Handles the synchronous invocation of a method, applying all relevant AOP advice.
     * This is the core of the AOP proxy, executing before, after, and finally advice,
     * as well as exception handling advice.
     * @param method the method to invoke
     * @param superInvoker a callback to invoke the original method
     * @param profile the cached method profile
     * @param activity the current activity
     * @param proxyActivity the wrapping proxy activity for async executions, or null
     * @param applyMethodHints whether method hints should be pushed onto the activity
     * @return the result of the method invocation
     * @throws Exception if the invocation or advice execution fails
     */
    @Nullable
    private Object invokeSync(
            @NonNull Method method, SuperInvoker superInvoker, @NonNull MethodProfile profile,
            @Nullable Activity activity, @Nullable Activity proxyActivity,
            boolean applyMethodHints) throws Exception {
        if (activity == null) {
            return superInvoker.invoke();
        }

        Activity activityToUse = (proxyActivity != null ? proxyActivity : activity);
        int pushedCount = (applyMethodHints ? activityToUse.pushHint(profile.hints()) : 0);

        try {
            String beanId = getBeanRule().getId();
            String className = getBeanRule().getClassName();
            String methodName = method.getName();

            AdviceRuleRegistry adviceRuleRegistry = retrieveAdviceRuleRegistry(activity, beanId, className, methodName);
            if (adviceRuleRegistry == null) {
                return superInvoker.invoke();
            }

            boolean handled = false;
            try {
                executeAdvice(adviceRuleRegistry.getBeforeAdviceRuleList(), activity);
                Object result = superInvoker.invoke();
                executeAdvice(adviceRuleRegistry.getAfterAdviceRuleList(), activity);
                return result;
            } catch (Exception e) {
                activity.setRaisedException(e);
                try {
                    handled = handleException(adviceRuleRegistry.getExceptionRuleList(), activity);
                } catch (Exception ex) {
                    logger.error("A new exception occurred while processing exception rules. " +
                            "The original exception will be preserved.", ex);
                }
                if (!handled) {
                    throw e;
                }
                return null;
            } finally {
                executeAdvice(adviceRuleRegistry.getFinallyAdviceRuleList(), activity);
            }
        } finally {
            activityToUse.popHint(pushedCount);
        }
    }

    /**
     * Retrieves the {@link AdviceRuleRegistry} for the current method invocation,
     * considering the current request, bean, and method details.
     * @param activity the current activity
     * @param beanId the ID of the bean
     * @param className the class name of the bean
     * @param methodName the name of the method being invoked
     * @return the relevant advice rule registry
     * @throws AdviceConstraintViolationException if advice constraints are violated
     * @throws AdviceException if there is an error in advice processing
     */
    private AdviceRuleRegistry retrieveAdviceRuleRegistry(
            @Nullable Activity activity, String beanId, String className, String methodName)
            throws AdviceConstraintViolationException, AdviceException {
        String requestName;
        boolean literalPattern;
        if (activity != null && activity.hasTranslet()) {
            requestName = activity.getTranslet().getRequestName();
            literalPattern = !activity.getTranslet().hasPathVariables();
        } else {
            requestName = null;
            literalPattern = true;
        }

        PointcutPattern pointcutPattern = new PointcutPattern(requestName, beanId, className, methodName);
        RelevantAspectRuleHolder holder;
        if (literalPattern) {
            holder = aspectRuleRegistry.retrieveFromSoftCache(pointcutPattern);
        } else {
            holder = aspectRuleRegistry.retrieveFromWeakCache(pointcutPattern);
        }

        AdviceRuleRegistry adviceRuleRegistry = holder.getAdviceRuleRegistry();
        if (activity != null) {
            if (adviceRuleRegistry != null && adviceRuleRegistry.getSettingsAdviceRuleList() != null) {
                for (SettingsAdviceRule sar : adviceRuleRegistry.getSettingsAdviceRuleList()) {
                    activity.registerSettingsAdviceRule(sar);
                }
            }
            if (holder.getDynamicAspectRuleList() != null) {
                for (AspectRule aspectRule : holder.getDynamicAspectRuleList()) {
                    // register dynamically
                    activity.registerAdviceRule(aspectRule);
                }
            }
        }
        return adviceRuleRegistry;
    }

    /**
     * Executes a list of advice rules.
     * @param adviceRuleList the list of advice rules to execute
     * @param activity the current activity
     * @throws AdviceException if an advice action fails
     */
    private void executeAdvice(@Nullable List<AdviceRule> adviceRuleList, @NonNull Activity activity)
            throws AdviceException {
        if (adviceRuleList != null) {
            for (AdviceRule adviceRule : adviceRuleList) {
                if (!isSameBean(getBeanRule(), adviceRule)) {
                    activity.executeAdvice(adviceRule);
                }
            }
        }
    }

    /**
     * Handles exceptions according to the defined exception handling rules.
     * @param exceptionRuleList the list of applicable exception rules
     * @param activity the current activity, which holds the raised exception
     * @return true if the exception was handled and a response is reserved, false otherwise
     */
    private boolean handleException(List<ExceptionRule> exceptionRuleList, @NonNull Activity activity) {
        if (exceptionRuleList != null) {
            activity.handleException(exceptionRuleList);
            return activity.isResponseReserved();
        }
        return false;
    }

    /**
     * Checks if the given bean rule is the same as the bean associated with the advice rule.
     * This is used to prevent an advice from advising itself if it's defined as a bean.
     * @param beanRule the bean rule of the advised bean
     * @param adviceRule the advice rule being considered
     * @return true if they refer to the same bean, false otherwise
     */
    private boolean isSameBean(@NonNull BeanRule beanRule, @NonNull AdviceRule adviceRule) {
        if (beanRule.getId() != null && beanRule.getId().equals(adviceRule.getAdviceBeanId())) {
            return true;
        }
        if (beanRule.getBeanClass() != null && adviceRule.getAdviceBeanClass() != null) {
            return (beanRule.getBeanClass() == adviceRule.getAdviceBeanClass());
        }
        return false;
    }

    /**
     * Finds the appropriate {@link AsyncTaskExecutor} for an async method.
     * If a specific executor is specified in the {@link Async} annotation (by bean ID or class),
     * it will be used. Otherwise, the default async task executor from the context is returned.
     * @param async the {@link Async} annotation from the method
     * @return the resolved {@link AsyncTaskExecutor}
     * @throws AsyncExecutionException if the specified executor cannot be found
     */
    private AsyncTaskExecutor findAsyncExecutor(@NonNull Async async) throws AsyncExecutionException {
        String beanId = StringUtils.emptyToNull(async.value());
        Class<? extends AsyncTaskExecutor> beanClass = async.executor();
        if (beanId == null && (beanClass == null || beanClass == AsyncTaskExecutor.class)) {
            return context.getAsyncTaskExecutor();
        }
        AsyncTaskExecutor executor;
        try {
            executor = context.getBeanRegistry().getBean(beanClass, beanId);
        } catch (Exception e) {
            if (beanId != null) {
                throw new AsyncExecutionException("No AsyncTaskExecutor found for beanId: " + beanId, e);
            } else {
                throw new AsyncExecutionException("No AsyncTaskExecutor found for beanClass: " + beanClass, e);
            }
        }
        return executor;
    }

}
