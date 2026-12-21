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
import com.aspectran.core.component.session.Session;
import com.aspectran.core.component.session.SessionBindingListener;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.type.ScopeType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * A {@link Scope} implementation that stores beans for the lifetime of a user session.
 * <p>Inherits lock-free fast-path caching, per-bean creation locking with
 * deadlock detection, and read/write storage locking from
 * {@link AbstractConcurrentScope}. It implements {@link SessionBindingListener}
 * to ensure that all contained beans are destroyed when the session is invalidated.
 * The bean lookup mechanism matches bean rules in {@code O(1)} time by ID or
 * class name so it works reliably across context reloads and clustered JVMs.</p>
 */
public class SessionScope extends AbstractConcurrentScope implements SessionBindingListener {

    public static final String SESSION_SCOPE_ATTR_NAME = SessionScope.class.getName();

    private final Map<BeanRuleKey, BeanRule> beanRuleIndex = new HashMap<>();

    public SessionScope() {
    }

    @Override
    @NonNull
    public ScopeType getScopeType() {
        return ScopeType.SESSION;
    }

    @Override
    public void valueUnbound(Session session, String name, Object value) {
        // Destroys all contained beans when unbound from a session.
        destroy();
    }

    @Override
    @NonNull
    protected BeanRuleKey resolveLookupKey(@NonNull BeanRule beanRule) {
        String beanId = beanRule.getId();
        if (beanId != null) {
            return new BeanRuleKey(beanId, null);
        } else {
            return new BeanRuleKey(null, beanRule.getTargetBeanClassName());
        }
    }

    @Override
    @Nullable
    protected BeanInstance getBeanInstanceInternal(@NonNull BeanRule beanRule) {
        BeanInstance beanInstance = super.getBeanInstanceInternal(beanRule);
        if (beanInstance == null) {
            BeanRule matchingBeanRule = beanRuleIndex.get(resolveLookupKey(beanRule));
            if (matchingBeanRule != null) {
                beanInstance = super.getBeanInstanceInternal(matchingBeanRule);
            }
        }
        return beanInstance;
    }

    @Override
    protected void putBeanInstanceInternal(@NonNull BeanRule beanRule, @NonNull BeanInstance beanInstance) {
        BeanRuleKey key = resolveLookupKey(beanRule);
        BeanRule targetRule = beanRuleIndex.computeIfAbsent(key, k -> beanRule);
        super.putBeanInstanceInternal(targetRule, beanInstance);
    }

    @Override
    protected boolean containsBeanRuleInternal(@NonNull BeanRule beanRule) {
        return super.containsBeanRuleInternal(beanRule) || beanRuleIndex.containsKey(resolveLookupKey(beanRule));
    }

    @Override
    protected void onBeanRemoved(@NonNull BeanRule beanRule) {
        beanRuleIndex.remove(resolveLookupKey(beanRule));
    }

    @Override
    protected void onScopeCleared() {
        beanRuleIndex.clear();
    }

    protected record BeanRuleKey(@Nullable String id, @Nullable String className) {
    }

}
