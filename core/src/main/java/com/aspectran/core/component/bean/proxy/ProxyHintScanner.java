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

import com.aspectran.core.activity.HintParameters;
import com.aspectran.core.component.bean.annotation.Hint;
import com.aspectran.core.component.bean.annotation.Hints;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.utils.cache.Cache;
import com.aspectran.utils.cache.ConcurrentReferenceCache;
import org.jspecify.annotations.NonNull;

import java.io.Serial;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The ProxyHintScanner class is responsible for scanning {@link Hint} annotations
 * on bean methods and their corresponding interface methods.
 *
 * <p>Created: 2026. 4. 3.</p>
 */
public abstract class ProxyHintScanner {

    private static final Cache<Class<?>, Map<Method, List<HintParameters>>> methodHintsCache =
            new ConcurrentReferenceCache<>(ProxyHintScanner::scanClass);

    /**
     * Clears the cached hint scan results.
     */
    public static void clearCache() {
        methodHintsCache.clear();
    }

    @NonNull
    public static Map<Method, List<HintParameters>> scan(@NonNull BeanRule beanRule) {
        Class<?> beanClass = beanRule.getBeanClass();
        if (beanClass == null) {
            return Collections.emptyMap();
        }
        try {
            return methodHintsCache.get(beanClass);
        } catch (HintParseException e) {
            throw new BeanProxyException(beanRule, e.getMessage(), e.getCause());
        }
    }

    @NonNull
    private static Map<Method, List<HintParameters>> scanClass(@NonNull Class<?> beanClass) {
        Map<Method, List<HintParameters>> methodHints = new HashMap<>();
        Set<Class<?>> interfaces = getAllInterfaces(beanClass);
        // Scan the class itself
        for (Method method : beanClass.getMethods()) {
            List<HintParameters> hints = scanMethodHints(method);
            if (!hints.isEmpty()) {
                addMethodHints(methodHints, method, hints);
                // If it's an implementation of an interface method, also register for that interface method
                if (!interfaces.isEmpty()) {
                    registerInterfaceMethods(methodHints, interfaces, method, hints);
                }
            }
        }
        // Scan all interfaces
        for (Class<?> iface : interfaces) {
            for (Method method : iface.getMethods()) {
                List<HintParameters> hints = scanMethodHints(method);
                if (!hints.isEmpty()) {
                    addMethodHints(methodHints, method, hints);
                }
            }
        }
        if (methodHints.isEmpty()) {
            return Collections.emptyMap();
        }
        methodHints.replaceAll((method, list) -> Collections.unmodifiableList(list));
        return Collections.unmodifiableMap(methodHints);
    }

    /**
     * Scans a specific method for {@link Hint} or {@link Hints} annotations.
     * @param method the method to scan
     * @return a list of hints found on the method
     */
    @NonNull
    private static List<HintParameters> scanMethodHints(@NonNull Method method) {
        Hints hintsAnnotation = method.getAnnotation(Hints.class);
        if (hintsAnnotation != null) {
            Hint[] values = hintsAnnotation.value();
            List<HintParameters> hints = new ArrayList<>(values.length);
            for (Hint hint : values) {
                hints.add(parseHint(hint));
            }
            return hints;
        }
        Hint hintAnnotation = method.getAnnotation(Hint.class);
        if (hintAnnotation != null) {
            return Collections.singletonList(parseHint(hintAnnotation));
        }
        return Collections.emptyList();
    }

    /**
     * Adds the collected hints for a method to the cache.
     * @param methodHints the map of method hints
     * @param method the method to which the hints apply
     * @param hints the list of hints to add
     */
    private static void addMethodHints(
            @NonNull Map<Method, List<HintParameters>> methodHints,
            @NonNull Method method, @NonNull List<HintParameters> hints) {
        for (HintParameters hint : hints) {
            hint.setSource(method);
        }
        methodHints.computeIfAbsent(method, k -> new ArrayList<>()).addAll(hints);
    }

    /**
     * Registers implementation-level hints for all corresponding interface methods.
     * @param methodHints the map of method hints
     * @param interfaces the interfaces implemented by the bean class
     * @param implMethod the implementation method
     * @param hints the hints to register
     */
    private static void registerInterfaceMethods(
            Map<Method, List<HintParameters>> methodHints,
            @NonNull Set<Class<?>> interfaces,
            Method implMethod, List<HintParameters> hints) {
        for (Class<?> iface : interfaces) {
            try {
                Method ifaceMethod = iface.getMethod(implMethod.getName(), implMethod.getParameterTypes());
                addMethodHints(methodHints, ifaceMethod, hints);
            } catch (NoSuchMethodException e) {
                // ignore
            }
        }
    }

    /**
     * Returns all interfaces implemented by the given class and its superclasses.
     * @param clazz the class to inspect
     * @return a set of all implemented interfaces
     */
    @NonNull
    private static Set<Class<?>> getAllInterfaces(Class<?> clazz) {
        Set<Class<?>> interfaces = new LinkedHashSet<>();
        while (clazz != null) {
            for (Class<?> iface : clazz.getInterfaces()) {
                if (interfaces.add(iface)) {
                    getAllInterfaces(iface, interfaces);
                }
            }
            clazz = clazz.getSuperclass();
        }
        return interfaces;
    }

    /**
     * Recursively collects all super-interfaces of the given interface.
     * @param iface the interface to inspect
     * @param allInterfaces the set to populate with discovered interfaces
     */
    private static void getAllInterfaces(@NonNull Class<?> iface, @NonNull Set<Class<?>> allInterfaces) {
        for (Class<?> superIface : iface.getInterfaces()) {
            if (allInterfaces.add(superIface)) {
                getAllInterfaces(superIface, allInterfaces);
            }
        }
    }

    /**
     * Parses a {@link Hint} annotation's value into a {@link HintParameters} object.
     * @param hintAnnotation the hint annotation to parse
     * @return the parsed hint parameters
     * @throws HintParseException if parsing the hint value fails
     */
    @NonNull
    private static HintParameters parseHint(@NonNull Hint hintAnnotation) {
        try {
            return new HintParameters(hintAnnotation.type(), hintAnnotation.value(), hintAnnotation.propagated());
        } catch (Exception e) {
            throw new HintParseException("Failed to parse @Hint(type=\"" +
                    hintAnnotation.type() + "\", value=\"" + hintAnnotation.value() + "\")", e);
        }
    }

    private static final class HintParseException extends RuntimeException {

        @Serial
        private static final long serialVersionUID = -194025461231670543L;

        HintParseException(String message, Throwable cause) {
            super(message, cause);
        }

    }

}
