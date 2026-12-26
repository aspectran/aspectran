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
package com.aspectran.jpa;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.process.action.Executable;
import com.aspectran.core.component.bean.NoSuchBeanException;
import com.aspectran.core.component.bean.NoUniqueBeanException;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.AdviceRule;
import com.aspectran.core.context.rule.AspectRule;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.IllegalRuleException;
import com.aspectran.core.context.rule.JoinpointRule;
import com.aspectran.core.context.rule.PointcutPatternRule;
import com.aspectran.core.context.rule.PointcutRule;
import com.aspectran.core.context.rule.type.JoinpointTargetType;
import com.aspectran.core.context.rule.type.PointcutType;
import com.aspectran.jpa.tx.JpaTransactionalInterceptor;
import com.aspectran.jpa.tx.TransactionContext;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ToStringBuilder;
import jakarta.persistence.EntityManagerFactory;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Helper class that dynamically registers an Aspectran {@link com.aspectran.core.context.rule.AspectRule} for
 * {@link EntityManagerAdvice}.
 *
 * <p>This class encapsulates the complex logic of configuring pointcuts,
 * joinpoints, and advice actions to manage the lifecycle of a JPA
 * {@link jakarta.persistence.EntityManager} automatically via AOP.</p>
 *
 * <p>It is used by {@link DefaultEntityManagerAgent} and {@link com.aspectran.jpa.routing.RoutingEntityManagerAgent}
 * to ensure that the required transaction aspects are present in the
 * activity context.</p>
 */
public class EntityManagerAdviceRegister {

    private static final Logger logger = LoggerFactory.getLogger(EntityManagerAdviceRegister.class);

    private final ActivityContext activityContext;

    private String txAspectId;

    private String entityManagerFactoryBeanId;

    private Function<Activity, EntityManagerFactory> entityManagerFactoryResolver;

    private String targetBeanId;

    private Class<?> targetBeanClass;

    private String[] includeMethodNamePatterns;

    private String[] excludeMethodNamePatterns;

    private boolean readOnly;

    /**
     * Instantiates a new EntityManagerAdviceRegister.
     * @param activityContext the activity context
     */
    public EntityManagerAdviceRegister(ActivityContext activityContext) {
        this.activityContext = activityContext;
    }

    /**
     * Sets the ID for the aspect rule to be registered.
     * @param txAspectId the aspect ID
     */
    public void setTxAspectId(String txAspectId) {
        this.txAspectId = txAspectId;
    }

    /**
     * Sets the bean ID of the {@link EntityManagerFactory} to be used.
     * @param entityManagerFactoryBeanId the bean ID of the EntityManagerFactory
     */
    public void setEntityManagerFactoryBeanId(String entityManagerFactoryBeanId) {
        this.entityManagerFactoryBeanId = entityManagerFactoryBeanId;
    }

    /**
     * Sets a dynamic resolver function that selects the {@link EntityManagerFactory}
     * per {@link Activity} (for example, for multi-datasource or replica pool routing).
     * @param entityManagerFactoryResolver the resolver function
     */
    public void setEntityManagerFactoryResolver(Function<Activity, EntityManagerFactory> entityManagerFactoryResolver) {
        this.entityManagerFactoryResolver = entityManagerFactoryResolver;
    }

    /**
     * Sets the ID of the target bean to which the advice will be applied.
     * @param targetBeanId the target bean ID
     */
    public void setTargetBeanId(String targetBeanId) {
        this.targetBeanId = targetBeanId;
    }

    /**
     * Sets the target bean class to which the advice will be applied.
     * @param targetBeanClass the target bean class
     */
    public void setTargetBeanClass(Class<?> targetBeanClass) {
        this.targetBeanClass = targetBeanClass;
    }

    /**
     * Sets the method name patterns to include.
     * @param includeMethodNamePatterns the include method name patterns
     */
    public void setIncludeMethodNamePatterns(String[] includeMethodNamePatterns) {
        this.includeMethodNamePatterns = includeMethodNamePatterns;
    }

    /**
     * Sets the method name patterns to exclude.
     * @param excludeMethodNamePatterns the exclude method name patterns
     */
    public void setExcludeMethodNamePatterns(String[] excludeMethodNamePatterns) {
        this.excludeMethodNamePatterns = excludeMethodNamePatterns;
    }

    /**
     * Sets whether to enable read-only mode for the managed {@link jakarta.persistence.EntityManager}.
     * @param readOnly {@code true} to enable read-only mode, {@code false} otherwise
     */
    public void setReadOnly(boolean readOnly) {
        this.readOnly = readOnly;
    }

    public void register() {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        Assert.notNull(targetBeanClass, "targetBeanClass must not be null");

        if (activityContext.getAspectRuleRegistry().contains(txAspectId)) {
            throw new IllegalStateException("EntityManagerAdvice is already registered with aspect id '" +
                    txAspectId + "'");
        }

        EntityManagerFactory staticEntityManagerFactory =
                (entityManagerFactoryResolver == null ? resolveEntityManagerFactory() : null);

        AspectRule aspectRule = new AspectRule();
        aspectRule.setId(txAspectId);
        aspectRule.setOrder(0);

        String beanPattern;
        if (targetBeanId != null) {
            beanPattern = targetBeanId;
        } else {
            beanPattern = BeanRule.CLASS_DIRECTIVE_PREFIX + targetBeanClass.getName();
        }
        List<PointcutPatternRule> excludePatternRuleList = null;
        if (excludeMethodNamePatterns != null && excludeMethodNamePatterns.length > 0) {
            excludePatternRuleList = new ArrayList<>(excludeMethodNamePatterns.length);
            for (String methodNamePattern : excludeMethodNamePatterns) {
                excludePatternRuleList.add(PointcutPatternRule.newInstance(null, beanPattern, methodNamePattern));
            }
        }

        PointcutRule pointcutRule = new PointcutRule(PointcutType.WILDCARD);
        if (includeMethodNamePatterns != null && includeMethodNamePatterns.length > 0) {
            for (String methodNamePattern : includeMethodNamePatterns) {
                PointcutPatternRule ppr = PointcutPatternRule.newInstance(null, beanPattern, methodNamePattern);
                ppr.setExcludePatternRuleList(excludePatternRuleList);
                pointcutRule.addPointcutPatternRule(ppr);
            }
        } else {
            PointcutPatternRule ppr = PointcutPatternRule.newInstance(null, beanPattern, null);
            ppr.setExcludePatternRuleList(excludePatternRuleList);
            pointcutRule.addPointcutPatternRule(ppr);
        }

        JoinpointRule joinpointRule = new JoinpointRule();
        joinpointRule.setJoinpointTargetType(JoinpointTargetType.ACTIVITY);
        joinpointRule.setPointcutRule(pointcutRule);

        aspectRule.setJoinpointRule(joinpointRule);

        ToStringBuilder adviceDesc = new ToStringBuilder();
        adviceDesc.appendForce("readOnly", readOnly);
        if (entityManagerFactoryBeanId != null) {
            adviceDesc.append("entityManagerFactoryBeanId", entityManagerFactoryBeanId);
        } else if (entityManagerFactoryResolver != null) {
            adviceDesc.append("routing", "dynamic");
        }

        AdviceRule beforeAdviceRule = aspectRule.newBeforeAdviceRule();
        beforeAdviceRule.setAdviceAction(new Executable() {
            @Override
            public Object execute(Activity activity) {
                EntityManagerAdvice entityManagerAdvice = createEntityManagerAdvice(activity, staticEntityManagerFactory);
                TransactionContext.onAdviceCreated(activity, entityManagerAdvice);
                return entityManagerAdvice;
            }

            @Override
            public void toString(@NonNull ToStringBuilder tsb) {
                tsb.append("entityManager", adviceDesc);
            }
        });

        registerTransactionSupport(staticEntityManagerFactory);

        AdviceRule afterAdviceRule = aspectRule.newAfterAdviceRule();
        afterAdviceRule.setAdviceAction("EntityManagerAdvice.commit()", activity -> {
            EntityManagerAdvice entityManagerAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (entityManagerAdvice != null) {
                entityManagerAdvice.commit();
            }
            return null;
        });

        AdviceRule thrownAdviceRule = aspectRule.newThrownAdviceRule();
        thrownAdviceRule.setAdviceAction("EntityManagerAdvice.rollback()", activity -> {
            EntityManagerAdvice entityManagerAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (entityManagerAdvice != null) {
                entityManagerAdvice.rollback();
            }
            return null;
        });

        AdviceRule finallyAdviceRule = aspectRule.newFinallyAdviceRule();
        finallyAdviceRule.setAdviceAction("EntityManagerAdvice.close()", activity -> {
            EntityManagerAdvice entityManagerAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (entityManagerAdvice != null) {
                entityManagerAdvice.close();
            }
            return null;
        });

        try {
            activityContext.getAspectRuleRegistry().addAspectRule(aspectRule);
            if (logger.isDebugEnabled()) {
                logger.debug("Registered AspectRule {}", aspectRule);
            }
        } catch (IllegalRuleException e) {
            ToStringBuilder tsb = new ToStringBuilder("Failed to register EntityManagerAdvice with");
            tsb.append("txAspectId", txAspectId);
            tsb.append("entityManagerFactoryBeanId", entityManagerFactoryBeanId);
            throw new RuntimeException(tsb.toString(), e);
        }
    }

    /**
     * Registers the {@link EntityManagerAdvice} factory and {@link JpaTransactionalInterceptor}
     * on the {@link ActivityContext} without registering an {@link AspectRule}.
     * <p>This is invoked when a custom {@code AspectRule} for {@code txAspectId} is
     * already present so that {@link com.aspectran.jpa.tx.JpaTransactionTemplate}
     * and {@link com.aspectran.jpa.tx.Transactional} continue to work seamlessly.</p>
     */
    public void registerTransactionSupport() {
        registerTransactionSupport(null);
    }

    private void registerTransactionSupport(@Nullable EntityManagerFactory staticEntityManagerFactory) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        if (!TransactionContext.hasAdviceFactory(activityContext, txAspectId)) {
            Function<Activity, EntityManagerAdvice> factory;
            if (entityManagerFactoryResolver != null || staticEntityManagerFactory != null) {
                factory = activity -> createEntityManagerAdvice(activity, staticEntityManagerFactory);
            } else {
                AtomicReference<EntityManagerFactory> lazyFactory = new AtomicReference<>();
                factory = activity -> createLazyEntityManagerAdvice(lazyFactory);
            }
            TransactionContext.registerAdviceFactory(activityContext, txAspectId, factory);
        }
        JpaTransactionalInterceptor.registerIfAbsent(activityContext);
    }

    @NonNull
    private EntityManagerAdvice createEntityManagerAdvice(
            @Nullable Activity activity,
            @Nullable EntityManagerFactory staticEntityManagerFactory) {
        EntityManagerAdvice entityManagerAdvice = (entityManagerFactoryResolver != null ?
                new EntityManagerAdvice(() -> entityManagerFactoryResolver.apply(activity)) :
                new EntityManagerAdvice(staticEntityManagerFactory));
        return applyAdviceSettings(entityManagerAdvice);
    }

    @NonNull
    private EntityManagerAdvice createLazyEntityManagerAdvice(
            @NonNull AtomicReference<EntityManagerFactory> lazyFactory) {
        EntityManagerAdvice entityManagerAdvice = new EntityManagerAdvice(() -> {
            EntityManagerFactory factory = lazyFactory.get();
            if (factory == null) {
                factory = resolveEntityManagerFactory();
                lazyFactory.compareAndSet(null, factory);
            }
            return factory;
        });
        return applyAdviceSettings(entityManagerAdvice);
    }

    @NonNull
    private EntityManagerAdvice applyAdviceSettings(@NonNull EntityManagerAdvice entityManagerAdvice) {
        if (readOnly) {
            entityManagerAdvice.setReadOnly(true);
        }
        return entityManagerAdvice;
    }

    @NonNull
    private EntityManagerFactory resolveEntityManagerFactory() {
        try {
            return activityContext.getBeanRegistry()
                    .getBean(EntityManagerFactory.class, entityManagerFactoryBeanId);
        } catch (NoSuchBeanException e) {
            if (entityManagerFactoryBeanId != null) {
                throw new IllegalStateException("Cannot resolve EntityManagerFactory with bean id '"
                        + entityManagerFactoryBeanId + "'", e);
            } else {
                throw new IllegalStateException("No EntityManagerFactory bean found", e);
            }
        } catch (NoUniqueBeanException e) {
            throw new IllegalStateException("No unique EntityManagerFactory bean found; " +
                    "If multiple EntityManagerFactory beans are defined, please specify an entityManagerFactoryBeanId", e);
        }
    }

}
