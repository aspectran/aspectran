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
package com.aspectran.core.component.bean;

import com.aspectran.core.activity.Translet;
import com.aspectran.core.component.bean.ablility.FactoryBean;
import com.aspectran.core.component.bean.annotation.Advisable;
import com.aspectran.core.component.bean.annotation.Async;
import com.aspectran.core.component.bean.annotation.Hint;
import com.aspectran.core.component.bean.annotation.Hints;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.ItemRuleMap;
import com.aspectran.utils.MethodUtils;
import com.aspectran.utils.cache.Cache;
import com.aspectran.utils.cache.ConcurrentReferenceCache;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Analyzes {@link com.aspectran.core.context.rule.BeanRule} metadata to
 * determine target bean classes, lifecycle methods, and proxying hints.
 * <p>
 * Resolves factory targets, init/destroy methods, and collects
 * {@link com.aspectran.core.component.bean.annotation.Advisable} methods
 * with lightweight caching to aid container setup.
 * </p>
 */
public class BeanRuleAnalyzer {

    public static final Class<?>[] TRANSLET_ACTION_PARAMETER_TYPES = { Translet.class };

    private static final Cache<Class<?>, ClassProxyInfo> classProxyInfoCache =
            new ConcurrentReferenceCache<>(BeanRuleAnalyzer::resolveClassProxyInfo);

    private static final Cache<Class<? extends Annotation>, Boolean> advisableMetaCache =
            new ConcurrentReferenceCache<>(annType -> annType.isAnnotationPresent(Advisable.class));

    @Nullable
    static Class<?> resolveBeanClass(@NonNull BeanRule beanRule) throws BeanRuleException {
        Class<?> initialBeanClass = beanRule.getBeanClass();
        Class<?> targetBeanClass; // This will eventually hold the product class

        // Determine the class against which init/destroy methods should be resolved
        Class<?> lifecycleTargetClass;

        if (beanRule.isFactoryOffered()) { // Style A: factoryBean="..."
            lifecycleTargetClass = beanRule.getFactoryBeanClass(); // This is the factory class
            if (lifecycleTargetClass == null) {
                return null; // Will be post-processed
            }
            targetBeanClass = resolveTargetBeanClassForFactoryMethod(beanRule, lifecycleTargetClass); // targetBeanClass is product
            lifecycleTargetClass = targetBeanClass; // For Style A, init/destroy apply to product
        } else { // Style B: class="..." factoryMethod="..." OR Style C: class="..." implements FactoryBean
            lifecycleTargetClass = initialBeanClass; // init/destroy apply to factory
            if (lifecycleTargetClass == null) {
                throw new BeanRuleException(beanRule);
            }
            targetBeanClass = initialBeanClass; // Start with initial bean class for product determination

            if (beanRule.isFactoryBean()) { // Style C
                targetBeanClass = resolveTargetBeanClassForFactoryBean(beanRule, targetBeanClass); // targetBeanClass is product
            } else if (beanRule.getFactoryMethodName() != null) { // Style B
                targetBeanClass = resolveTargetBeanClassForFactoryMethod(beanRule, targetBeanClass); // targetBeanClass is product
            }
        }

        // Resolve init/destroy methods against the determined lifecycleTargetClass
        if (beanRule.getInitMethodName() != null && beanRule.getInitMethod() == null) {
            resolveInitMethod(beanRule, lifecycleTargetClass);
        }
        if (beanRule.getDestroyMethodName() != null && beanRule.getDestroyMethod() == null) {
            resolveDestroyMethod(beanRule, lifecycleTargetClass);
        }

        return targetBeanClass;
    }

    @NonNull
    private static Class<?> resolveTargetBeanClassForFactoryBean(BeanRule beanRule, Class<?> beanClass)
            throws BeanRuleException {
        try {
            Method m = MethodUtils.getAccessibleMethod(beanClass, FactoryBean.FACTORY_METHOD_NAME);
            Class<?> targetBeanClass = m.getReturnType();
            beanRule.setTargetBeanClass(targetBeanClass);
            return targetBeanClass;
        } catch (Exception e) {
            throw new BeanRuleException(beanRule, e);
        }
    }

    @NonNull
    static Class<?> resolveTargetBeanClassForFactoryMethod(@NonNull BeanRule beanRule, @NonNull Class<?> factoryBeanClass)
            throws BeanRuleException {
        Class<?> targetBeanClass;
        String factoryMethodName;
        if (beanRule.getFactoryMethod() != null) {
            Method factoryMethod = beanRule.getFactoryMethod();
            targetBeanClass = factoryMethod.getReturnType();
            factoryMethodName = factoryMethod.getName();
        } else {
            factoryMethodName = beanRule.getFactoryMethodName();
            Method m1 = MethodUtils.getAccessibleMethod(factoryBeanClass, factoryMethodName, TRANSLET_ACTION_PARAMETER_TYPES);
            if (m1 != null) {
                beanRule.setFactoryMethod(m1);
                beanRule.setFactoryMethodParameterBindingRules(AnnotatedConfigParser.createParameterBindingRules(m1));
                targetBeanClass = m1.getReturnType();
            } else {
                Method m2 = MethodUtils.getAccessibleMethod(factoryBeanClass, factoryMethodName);
                if (m2 == null) {
                    throw new BeanRuleException("No such factory method " + factoryMethodName +
                            "() on bean class [" + factoryBeanClass.getName() + "]", beanRule);
                }
                beanRule.setFactoryMethod(m2);
                beanRule.setFactoryMethodParameterBindingRules(AnnotatedConfigParser.createParameterBindingRules(m2));
                targetBeanClass = m2.getReturnType();
            }
        }
        if (targetBeanClass == void.class || targetBeanClass == Void.class) {
            throw new BeanRuleException("Factory method '" + factoryMethodName + "' on bean class [" +
                    factoryBeanClass.getName() + "] must not have a void return type", beanRule);
        }
        beanRule.setTargetBeanClass(targetBeanClass);
        return targetBeanClass;
    }

    public static void resolveInitMethod(@NonNull BeanRule beanRule, @NonNull Class<?> beanClass) throws BeanRuleException {
        if (beanRule.isInitializableBean()) {
            throw new BeanRuleException("Bean initialization method is duplicated; " +
                    "Already implemented the InitializableBean", beanRule);
        }

        String initMethodName = beanRule.getInitMethodName();
        Method initMethod = MethodUtils.getAccessibleMethod(beanClass, initMethodName, TRANSLET_ACTION_PARAMETER_TYPES);
        if (initMethod == null) {
            initMethod = MethodUtils.getAccessibleMethod(beanClass, initMethodName);
        }
        if (initMethod == null) {
            throw new BeanRuleException("No such initialization method " +
                    initMethodName + "() on bean class [" + beanClass.getName() + "]", beanRule);
        }

        if (Modifier.isStatic(initMethod.getModifiers())) {
            throw new BeanRuleException("Initialization method '" + initMethodName + "' on bean class [" +
                    beanClass.getName() + "] must not be static", beanRule);
        }

        beanRule.setInitMethod(initMethod);
        beanRule.setInitMethodParameterBindingRules(AnnotatedConfigParser.createParameterBindingRules(initMethod));
    }

    public static void resolveDestroyMethod(@NonNull BeanRule beanRule, @NonNull Class<?> beanClass)
            throws BeanRuleException {
        if (beanRule.isDisposableBean()) {
            throw new BeanRuleException("Bean destroy method is duplicated; " +
                    "Already implemented the DisposableBean", beanRule);
        }

        String destroyMethodName = beanRule.getDestroyMethodName();
        Method m = MethodUtils.getAccessibleMethod(beanClass, destroyMethodName);
        if (m == null) {
            throw new BeanRuleException("No such destroy method " +
                    destroyMethodName + "() on bean class [" + beanClass.getName() + "]", beanRule);
        }

        if (Modifier.isStatic(m.getModifiers())) {
            throw new BeanRuleException("Destroy method '" + destroyMethodName + "' on bean class [" +
                    beanClass.getName() + "] must not be static", beanRule);
        }

        beanRule.setDestroyMethod(m);
    }

    static void checkRequiredProperty(@NonNull BeanRule beanRule, @NonNull Method method) throws BeanRuleException {
        // Only setters are checked for required properties; this prevents
        // misinterpreting non-null getters or business methods as mandatory
        // bean properties.
        if (method.getName().startsWith("set") && method.getParameterCount() == 1) {
            String propertyName = dropCase(method.getName());
            ItemRuleMap propertyItemRuleMap = beanRule.getPropertyItemRuleMap();
            if (propertyItemRuleMap != null) {
                if (propertyItemRuleMap.containsKey(propertyName)) {
                    return;
                }
            }
            throw new BeanRuleException("Property '" + propertyName + "' is required", beanRule);
        }
    }

    @NonNull
    private static String dropCase(@NonNull String name) {
        if (name.startsWith("set")) {
            name = name.substring(3);
        }
        if (name.length() == 1 || (name.length() > 1 && !Character.isUpperCase(name.charAt(1)))) {
            name = name.substring(0, 1).toLowerCase(Locale.US) + name.substring(1);
        }
        return name;
    }

    /**
     * Determines whether the bean should be proxied.
     * @param beanRule the bean rule
     */
    public static void determineProxyBean(@NonNull BeanRule beanRule) {
        if (beanRule.getProxied() == null) {
            Class<?> targetClass = beanRule.getTargetBeanClass();
            if (targetClass != null) {
                ClassProxyInfo info = classProxyInfoCache.get(targetClass);
                if (info.hasMethodHintsOrAsync() ||
                        (!beanRule.isFactoryable() && info.interceptable())) {
                    beanRule.setProxied(true);
                }
            }
        }
    }

    /**
     * Returns a list of advisable methods for the given bean rule.
     * @param beanRule the bean rule
     * @return a list of advisable methods
     */
    public static List<Method> getAdvisableMethods(@NonNull BeanRule beanRule) {
        Class<?> targetClass = beanRule.getTargetBeanClass();
        return (targetClass != null ? classProxyInfoCache.get(targetClass).advisableMethods() : Collections.emptyList());
    }

    @NonNull
    private static ClassProxyInfo resolveClassProxyInfo(@NonNull Class<?> beanClass) {
        if (isSystemClass(beanClass)) {
            return ClassProxyInfo.EMPTY;
        }

        List<Method> advisableMethods = null;
        boolean interceptable = false;
        boolean hasMethodHintsOrAsync = false;
        Deque<Class<?>> ifaceQueue = null;

        Class<?> currentClass = beanClass;
        while (currentClass != null && currentClass != Object.class && !isSystemClass(currentClass)) {
            if (!interceptable && hasAdvisableAnnotation(currentClass)) {
                interceptable = true;
            }
            for (Method method : currentClass.getDeclaredMethods()) {
                Annotation[] anns = method.getDeclaredAnnotations();
                for (Annotation ann : anns) {
                    Class<? extends Annotation> annType = ann.annotationType();
                    if (annType == Advisable.class) {
                        if (advisableMethods == null) {
                            advisableMethods = new ArrayList<>();
                        }
                        advisableMethods.add(method);
                        interceptable = true;
                    } else if (annType == Async.class || annType == Hint.class || annType == Hints.class) {
                        hasMethodHintsOrAsync = true;
                    } else if (!interceptable && Boolean.TRUE.equals(advisableMetaCache.get(annType))) {
                        interceptable = true;
                    }
                }
            }
            if (!interceptable || !hasMethodHintsOrAsync) {
                Class<?>[] ifaces = currentClass.getInterfaces();
                if (ifaces.length > 0) {
                    if (ifaceQueue == null) {
                        ifaceQueue = new ArrayDeque<>(ifaces.length);
                    }
                    Collections.addAll(ifaceQueue, ifaces);
                }
            }
            currentClass = currentClass.getSuperclass();
        }

        if (ifaceQueue != null && (!interceptable || !hasMethodHintsOrAsync)) {
            Set<Class<?>> visited = new HashSet<>();
            while (!ifaceQueue.isEmpty() && (!interceptable || !hasMethodHintsOrAsync)) {
                Class<?> iface = ifaceQueue.poll();
                if (!visited.add(iface) || isSystemClass(iface)) {
                    continue;
                }
                if (!interceptable && hasAdvisableAnnotation(iface)) {
                    interceptable = true;
                }
                for (Method method : iface.getDeclaredMethods()) {
                    Annotation[] anns = method.getDeclaredAnnotations();
                    if (anns.length == 0) {
                        continue;
                    }
                    for (Annotation ann : anns) {
                        Class<? extends Annotation> annType = ann.annotationType();
                        if (annType == Advisable.class) {
                            interceptable = true;
                        } else if (annType == Async.class || annType == Hint.class || annType == Hints.class) {
                            hasMethodHintsOrAsync = true;
                        } else if (!interceptable && Boolean.TRUE.equals(advisableMetaCache.get(annType))) {
                            interceptable = true;
                        }
                    }
                    if (interceptable && hasMethodHintsOrAsync) {
                        break;
                    }
                }
                Class<?>[] superIfaces = iface.getInterfaces();
                if (superIfaces.length > 0) {
                    Collections.addAll(ifaceQueue, superIfaces);
                }
            }
        }

        List<Method> methods = (advisableMethods != null ?
                Collections.unmodifiableList(advisableMethods) : Collections.emptyList());
        if (methods.isEmpty() && !interceptable && !hasMethodHintsOrAsync) {
            return ClassProxyInfo.EMPTY;
        }
        return new ClassProxyInfo(methods, interceptable, hasMethodHintsOrAsync);
    }

    private static boolean isSystemClass(@NonNull Class<?> type) {
        if (type.isPrimitive()) {
            return true;
        }
        String name = type.getName();
        return (name.startsWith("java.") || name.startsWith("javax.") ||
                name.startsWith("sun.") || name.startsWith("jdk."));
    }

    private static boolean hasAdvisableAnnotation(@NonNull AnnotatedElement element) {
        for (Annotation ann : element.getDeclaredAnnotations()) {
            Class<? extends Annotation> annType = ann.annotationType();
            if (annType == Advisable.class || Boolean.TRUE.equals(advisableMetaCache.get(annType))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Clears the advisable methods cache.
     */
    public static void clearAdvisableMethodsCache() {
        classProxyInfoCache.clear();
        advisableMetaCache.clear();
    }

    private record ClassProxyInfo(
            List<Method> advisableMethods,
            boolean interceptable,
            boolean hasMethodHintsOrAsync) {
        static final ClassProxyInfo EMPTY = new ClassProxyInfo(Collections.emptyList(), false, false);
    }

}
