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
package com.aspectran.core.context.rule.validation;

import com.aspectran.core.component.bean.BeanRegistry;
import com.aspectran.core.component.bean.BeanRuleAnalyzer;
import com.aspectran.core.component.bean.BeanRuleException;
import com.aspectran.core.component.bean.BeanRuleRegistry;
import com.aspectran.core.context.asel.bean.ClassValueProvider;
import com.aspectran.core.context.asel.bean.FieldValueProvider;
import com.aspectran.core.context.asel.bean.MethodValueProvider;
import com.aspectran.core.context.asel.bean.ValueProvider;
import com.aspectran.core.context.asel.token.Token;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.InvokeActionRule;
import com.aspectran.core.context.rule.ability.BeanReferenceable;
import com.aspectran.core.context.rule.appender.RuleAppender;
import com.aspectran.core.context.rule.type.BeanRefererType;
import com.aspectran.utils.BeanTypeUtils;
import com.aspectran.utils.MethodUtils;
import com.aspectran.utils.ToStringBuilder;
import com.aspectran.utils.nodelet.NodeTracker;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Inspects bean references to find broken references.
 */
public class BeanReferenceInspector {

    private static final Logger logger = LoggerFactory.getLogger(BeanReferenceInspector.class);

    private final Map<RefererKey, Set<RefererInfo>> refererInfoMap = new LinkedHashMap<>(256);

    /**
     * Reserves to bean reference inspection.
     * @param beanId the bean id
     * @param referenceable the object to be inspected
     * @param ruleAppender the rule appender
     */
    public void reserve(String beanId, BeanReferenceable referenceable, RuleAppender ruleAppender) {
        reserve(beanId, null, referenceable, ruleAppender);
    }

    /**
     * Reserves to bean reference inspection.
     * @param beanClass the bean class
     * @param referenceable the object to be inspected
     * @param ruleAppender the rule appender
     */
    public void reserve(Class<?> beanClass, BeanReferenceable referenceable, RuleAppender ruleAppender) {
        reserve(null, beanClass, referenceable, ruleAppender);
    }

    /**
     * Reserves to bean reference inspection.
     * @param beanId the bean id
     * @param beanClass the bean class
     * @param referenceable the object to be inspected
     * @param ruleAppender the rule appender
     */
    public void reserve(String beanId, Class<?> beanClass, BeanReferenceable referenceable, RuleAppender ruleAppender) {
        reserve(beanId, beanClass, false, referenceable, ruleAppender);
    }

    /**
     * Reserves to bean reference inspection.
     * @param beanId the bean id
     * @param beanClass the bean class
     * @param multiple whether multiple beans may match the target type
     * @param referenceable the object to be inspected
     * @param ruleAppender the rule appender
     */
    public void reserve(String beanId, Class<?> beanClass, boolean multiple,
            BeanReferenceable referenceable, RuleAppender ruleAppender) {
        RefererKey key = new RefererKey(beanClass, beanId, multiple);
        Set<RefererInfo> infoSet = refererInfoMap.get(key);
        if (infoSet == null) {
            infoSet = new LinkedHashSet<>();
            infoSet.add(new RefererInfo(referenceable, ruleAppender));
            refererInfoMap.put(key, infoSet);
        } else {
            infoSet.add(new RefererInfo(referenceable, ruleAppender));
        }
    }

    /**
     * Unreserves a bean reference.
     * @param referenceable the object to be unreserved
     */
    public void unreserve(BeanReferenceable referenceable) {
        for (Set<RefererInfo> infoSet : refererInfoMap.values()) {
            infoSet.removeIf(info -> info.getReferenceable() == referenceable);
        }
        refererInfoMap.values().removeIf(Set::isEmpty);
    }

    /**
     * Inspect bean reference.
     * @param beanRuleRegistry the bean rule registry
     * @throws BeanReferenceException the bean reference exception
     * @throws BeanRuleException if an illegal bean rule is found
     */
    public void inspect(BeanRuleRegistry beanRuleRegistry, BeanRegistry parentBeanRegistry)
            throws BeanReferenceException, BeanRuleException {
        Map<RefererInfo, RefererKey> brokenReferences = new LinkedHashMap<>();
        Map<RefererKey, BeanRule[]> nonUniqueBeans = new LinkedHashMap<>();

        for (Map.Entry<RefererKey, Set<RefererInfo>> entry : refererInfoMap.entrySet()) {
            RefererKey refererKey = entry.getKey();
            String beanId = refererKey.getQualifier();
            Class<?> beanClass = refererKey.getType();
            Set<RefererInfo> refererInfoSet = entry.getValue();

            BeanRule beanRule = null;
            BeanRule[] beanRules = null;

            if (beanClass != null) {
                beanRules = beanRuleRegistry.getBeanRules(beanClass);
                if (beanRules != null) {
                    if (beanRules.length == 1) {
                        if (beanId != null) {
                            if (beanId.equals(beanRules[0].getId())) {
                                beanRule = beanRules[0];
                            }
                        } else {
                            beanRule = beanRules[0];
                        }
                    } else if (beanId != null) {
                        for (BeanRule br : beanRules) {
                            if (beanId.equals(br.getId())) {
                                beanRule = br;
                                break;
                            }
                        }
                    }
                }
                if (beanRule == null && beanRules == null) {
                    beanRule = beanRuleRegistry.getBeanRuleForConfig(beanClass);
                }
            } else if (beanId != null) {
                beanRule = beanRuleRegistry.getBeanRule(beanId);
            }

            boolean existsInParents = false;
            if (parentBeanRegistry != null && beanRule == null && (beanRules == null || beanRules.length == 0)) {
                if (beanId != null && beanClass != null) {
                    existsInParents = parentBeanRegistry.containsBean(beanClass, beanId);
                } else if (beanId != null) {
                    existsInParents = parentBeanRegistry.containsBean(beanId);
                } else if (beanClass != null) {
                    existsInParents = refererKey.isMultiple()
                            ? parentBeanRegistry.containsBean(beanClass)
                            : parentBeanRegistry.containsSingleBean(beanClass);
                }
            }

            if (!existsInParents) {
                if (beanRule == null) {
                    if (!refererKey.isMultiple() && beanRules != null && beanRules.length > 1) {
                        nonUniqueBeans.put(refererKey, beanRules);
                        for (RefererInfo refererInfo : refererInfoSet) {
                            brokenReferences.put(refererInfo, refererKey);
                        }
                    } else if (!refererKey.isMultiple() || beanRules == null || beanRules.length == 0) {
                        for (RefererInfo refererInfo : refererInfoSet) {
                            if (!isStaticReference(refererInfo)) {
                                if (logger.isErrorEnabled()) {
                                    logger.error(BeanReferenceException.getDetailMessage(refererKey, refererInfo, null));
                                }
                                brokenReferences.put(refererInfo, refererKey);
                            }
                        }
                    }
                } else {
                    for (RefererInfo refererInfo : refererInfoSet) {
                        if (refererInfo.getBeanRefererType() == BeanRefererType.BEAN_METHOD_ACTION_RULE) {
                            checkTransletActionParameter((InvokeActionRule)refererInfo.getReferenceable(),
                                beanRule, refererInfo);
                        }
                    }
                }
            }
        }

        if (!brokenReferences.isEmpty()) {
            throw new BeanReferenceException(brokenReferences, nonUniqueBeans);
        }
    }

    private boolean isStaticReference(@NonNull RefererInfo refererInfo) {
        if (refererInfo.getBeanRefererType() == BeanRefererType.TOKEN) {
            Token token = (Token)refererInfo.getReferenceable();
            ValueProvider provider = token.getValueProvider();
            if (provider instanceof FieldValueProvider) {
                Field field = ((FieldValueProvider)provider).getField();
                return Modifier.isStatic(field.getModifiers());
            }
            if (provider instanceof MethodValueProvider) {
                Method method = ((MethodValueProvider)provider).getMethod();
                return Modifier.isStatic(method.getModifiers());
            }
            if (provider instanceof ClassValueProvider) {
                Class<?> beanClass = ((ClassValueProvider)provider).getBeanClass();
                String getterName = token.getGetterName();
                if (getterName != null) {
                    if (beanClass.isEnum()) {
                        Object[] enums = beanClass.getEnumConstants();
                        if (enums != null) {
                            for (Object en : enums) {
                                if (getterName.equals(en.toString())) {
                                    return true;
                                }
                            }
                        }
                    }
                    return BeanTypeUtils.hasReadableProperty(beanClass, getterName);
                }
            }
        }
        return false;
    }

    private void checkTransletActionParameter(
            @NonNull InvokeActionRule invokeActionRule, BeanRule beanRule, RefererInfo refererInfo)
            throws BeanRuleException {
        if (invokeActionRule.getArgumentItemRuleMap() == null) {
            Class<?> beanClass = beanRule.getTargetBeanClass();
            String methodName = invokeActionRule.getMethodName();
            Method m1 = MethodUtils.getAccessibleMethod(beanClass, methodName, BeanRuleAnalyzer.TRANSLET_ACTION_PARAMETER_TYPES);
            if (m1 != null) {
                invokeActionRule.setMethod(m1);
                invokeActionRule.setRequiresTranslet(true);
            } else {
                Method m2 = MethodUtils.getAccessibleMethod(beanClass, methodName);
                if (m2 == null) {
                    throw new BeanRuleException("No such bean method " + methodName + "() on bean " + beanClass +
                            " in " + refererInfo, beanRule);
                }
                invokeActionRule.setMethod(m2);
                invokeActionRule.setRequiresTranslet(false);
            }
        }
    }

    static class RefererKey {

        private final Class<?> type;

        private final String qualifier;

        private final boolean multiple;

        private volatile int hashCode;

        RefererKey(Class<?> type, String qualifier, boolean multiple) {
            this.type = type;
            this.qualifier = qualifier;
            this.multiple = multiple;
        }

        Class<?> getType() {
            return type;
        }

        String getQualifier() {
            return qualifier;
        }

        boolean isMultiple() {
            return multiple;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof RefererKey key)) {
                return false;
            }
            return (multiple == key.multiple &&
                    Objects.equals(type, key.type) &&
                    Objects.equals(qualifier, key.qualifier));
        }

        @Override
        public int hashCode() {
            final int prime = 31;
            int result = hashCode;
            if (result == 0) {
                result = 11;
                if (type != null) {
                    result = prime * result + type.hashCode();
                }
                if (qualifier != null) {
                    result = prime * result + qualifier.hashCode();
                }
                result = prime * result + Boolean.hashCode(multiple);
                hashCode = result;
            }
            return result;
        }

        @Override
        public String toString() {
            ToStringBuilder tsb = new ToStringBuilder();
            tsb.append("type", type);
            tsb.append("qualifier", qualifier);
            if (multiple) {
                tsb.append("multiple", true);
            }
            return tsb.toString();
        }

    }

    static class RefererInfo {

        private final BeanReferenceable referenceable;

        private final RuleAppender ruleAppender;

        private final NodeTracker nodeTracker;

        RefererInfo(@NonNull BeanReferenceable referenceable, @Nullable RuleAppender ruleAppender) {
            this.referenceable = referenceable;
            this.ruleAppender = ruleAppender;

            if (ruleAppender != null) {
                NodeTracker nodeTracker = ruleAppender.getNodeTracker();
                if (nodeTracker != null) {
                    this.nodeTracker = nodeTracker.createSnapshot();
                } else {
                    this.nodeTracker = null;
                }
            } else {
                this.nodeTracker = null;
            }
        }

        BeanReferenceable getReferenceable() {
            return referenceable;
        }

        BeanRefererType getBeanRefererType() {
            return referenceable.getBeanRefererType();
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(referenceable.getBeanRefererType());
            sb.append(" ").append(referenceable);
            if (ruleAppender != null) {
                sb.append(" in ").append(ruleAppender);
            }
            if (nodeTracker != null) {
                sb.append(" ").append(nodeTracker);
            }
            return sb.toString();
        }

    }

}
