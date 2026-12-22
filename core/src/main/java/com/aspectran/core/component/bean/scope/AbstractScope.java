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
package com.aspectran.core.component.bean.scope;

import com.aspectran.core.component.bean.BeanInstance;
import com.aspectran.core.component.bean.ablility.DisposableBean;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ExceptionUtils;
import com.aspectran.utils.MethodUtils;
import com.aspectran.utils.ObjectUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;

/**
 * Abstract base class for {@link Scope} implementations.
 * <p>Provides the core infrastructure for managing the lifecycle of scoped
 * bean instances, including storage and destruction logic.</p>
 */
public abstract class AbstractScope implements Scope {

    private static final Logger logger = LoggerFactory.getLogger(AbstractScope.class);

    private final Map<BeanRule, BeanInstance> scopedBeanInstances;

    public AbstractScope() {
        this(16);
    }

    protected AbstractScope(int initialCapacity) {
        this.scopedBeanInstances = new LinkedHashMap<>(initialCapacity);
    }

    protected Map<BeanRule, BeanInstance> getScopedBeanInstances() {
        return scopedBeanInstances;
    }

    @Override
    @Nullable
    public BeanInstance getBeanInstance(@NonNull BeanRule beanRule) {
        return scopedBeanInstances.get(beanRule);
    }

    @Override
    public void putBeanInstance(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        Assert.notNull(beanRule, "beanRule must not be null");
        Assert.notNull(beanInstance, "beanInstance must not be null");
        scopedBeanInstances.put(beanRule, beanInstance);
    }

    @Override
    @Nullable
    public BeanRule getBeanRuleByInstance(@NonNull Object bean) {
        Assert.notNull(bean, "bean must not be null");
        for (Map.Entry<BeanRule, BeanInstance> entry : scopedBeanInstances.entrySet()) {
            if (entry.getValue().getBean() == bean) {
                return entry.getKey();
            }
        }
        return null;
    }

    @Override
    public boolean hasInstance(@NonNull Object bean) {
        return (getBeanRuleByInstance(bean) != null);
    }

    @Override
    public boolean containsBeanRule(@NonNull BeanRule beanRule) {
        return scopedBeanInstances.containsKey(beanRule);
    }

    @Override
    public void destroy(@NonNull Object bean) throws Exception {
        BeanRule beanRule = getBeanRuleByInstance(bean);
        if (beanRule != null) {
            BeanInstance instance = scopedBeanInstances.get(beanRule);
            if (instance != null) {
                try {
                    doDestroy(beanRule, instance);
                } finally {
                    scopedBeanInstances.remove(beanRule);
                }
            }
        }
    }

    /**
     * Destroys all beans in this scope.
     * <p>This method ensures that beans marked with {@code lazy-destroy="true"}
     * are destroyed after all other beans. This is crucial for resources like
     * database connections that must remain open until all dependent beans
     * have been destroyed. Beans within each group (non-lazy and lazy) are
     * destroyed in the reverse order of their creation.</p>
     */
    @Override
    public void destroy() {
        if (logger.isTraceEnabled() && !scopedBeanInstances.isEmpty()) {
            logger.trace("Destroy {} {} scoped beans from {}", scopedBeanInstances.size(),
                    getScopeType(), ObjectUtils.simpleIdentityToString(this));
        }

        List<BeanRule> beanRulesToDestroy = new ArrayList<>(scopedBeanInstances.keySet());
        List<BeanRule> lazyDestroyBeans = new ArrayList<>();

        // Step 1: Destroy non-lazy beans in reverse creation order.
        for (ListIterator<BeanRule> iter = beanRulesToDestroy.listIterator(beanRulesToDestroy.size()); iter.hasPrevious();) {
            BeanRule beanRule = iter.previous();
            BeanInstance instance = scopedBeanInstances.get(beanRule);
            if (instance.getBean() != null) {
                if (beanRule.isLazyDestroy()) {
                    lazyDestroyBeans.add(beanRule);
                } else {
                    destroyScopedBean(beanRule, instance);
                }
            }
        }

        // Step 2: Destroy the lazy-destroy beans.
        for (BeanRule beanRule : lazyDestroyBeans) {
            BeanInstance instance = scopedBeanInstances.get(beanRule);
            if (instance.getBean() != null) {
                destroyScopedBean(beanRule, instance);
            }
        }

        scopedBeanInstances.clear();
    }

    private void destroyScopedBean(BeanRule beanRule, BeanInstance instance) {
        try {
            doDestroy(beanRule, instance);
        } catch (Exception e) {
            logger.error("Could not destroy {} scoped bean {}", getScopeType(), beanRule, e);
        }
    }

    /**
     * Performs the actual destruction of a bean instance.
     * <p>Invokes the custom destroy method and/or the {@link DisposableBean}
     * interface method.</p>
     * @param beanRule the rule for the bean to be destroyed
     * @throws Exception if the destruction process fails
     */
    private void doDestroy(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) throws Exception {
        Object factory = beanInstance.getFactory();
        Object product = beanInstance.getBean();
        Method destroyMethod = beanRule.getDestroyMethod();

        // Case 1: A factory exists (implies class+factoryMethod style)
        if (factory != null) {
            // The destroyMethod in the rule belongs to the factory.
            if (destroyMethod != null) {
                try {
                    destroyMethod.invoke(factory, MethodUtils.EMPTY_OBJECT_ARRAY);
                } catch (InvocationTargetException e) {
                    throw ExceptionUtils.getCause(e);
                }
            }
            // Also check if the factory itself is disposable.
            if (factory instanceof DisposableBean disposableBean) {
                disposableBean.destroy();
            }
        }
        // Case 2: No factory exists. The destroyMethod belongs to the product.
        else if (product != null && destroyMethod != null) {
            try {
                destroyMethod.invoke(product, MethodUtils.EMPTY_OBJECT_ARRAY);
            } catch (InvocationTargetException e) {
                throw ExceptionUtils.getCause(e);
            }
        }

        // In all cases, we must check if the final product bean is disposable.
        if (product instanceof DisposableBean disposableBean) {
            disposableBean.destroy();
        }
    }

}
