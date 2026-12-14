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
import com.aspectran.core.activity.process.action.Executable;
import com.aspectran.core.activity.process.action.MethodAction;
import com.aspectran.core.activity.process.action.MethodAdviceAction;
import com.aspectran.core.activity.request.FileParameter;
import com.aspectran.core.activity.request.FileParameterMap;
import com.aspectran.core.activity.response.stream.StreamingResponder;
import com.aspectran.core.activity.response.stream.StreamingResponse;
import com.aspectran.core.activity.response.transform.CustomTransformResponse;
import com.aspectran.core.activity.response.transform.CustomTransformer;
import com.aspectran.core.component.bean.annotation.Action;
import com.aspectran.core.component.bean.annotation.After;
import com.aspectran.core.component.bean.annotation.Aspect;
import com.aspectran.core.component.bean.annotation.AttrItem;
import com.aspectran.core.component.bean.annotation.Autowired;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Before;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.CronTrigger;
import com.aspectran.core.component.bean.annotation.Description;
import com.aspectran.core.component.bean.annotation.Destroy;
import com.aspectran.core.component.bean.annotation.Dispatch;
import com.aspectran.core.component.bean.annotation.ExceptionThrown;
import com.aspectran.core.component.bean.annotation.Finally;
import com.aspectran.core.component.bean.annotation.Format;
import com.aspectran.core.component.bean.annotation.Forward;
import com.aspectran.core.component.bean.annotation.Initialize;
import com.aspectran.core.component.bean.annotation.Job;
import com.aspectran.core.component.bean.annotation.Joinpoint;
import com.aspectran.core.component.bean.annotation.Multipart;
import com.aspectran.core.component.bean.annotation.ParamItem;
import com.aspectran.core.component.bean.annotation.Profile;
import com.aspectran.core.component.bean.annotation.Qualifier;
import com.aspectran.core.component.bean.annotation.Redirect;
import com.aspectran.core.component.bean.annotation.Request;
import com.aspectran.core.component.bean.annotation.RequestToDelete;
import com.aspectran.core.component.bean.annotation.RequestToGet;
import com.aspectran.core.component.bean.annotation.RequestToPatch;
import com.aspectran.core.component.bean.annotation.RequestToPost;
import com.aspectran.core.component.bean.annotation.RequestToPut;
import com.aspectran.core.component.bean.annotation.Required;
import com.aspectran.core.component.bean.annotation.Schedule;
import com.aspectran.core.component.bean.annotation.Scope;
import com.aspectran.core.component.bean.annotation.Settings;
import com.aspectran.core.component.bean.annotation.SimpleTrigger;
import com.aspectran.core.component.bean.annotation.Transform;
import com.aspectran.core.component.bean.annotation.Value;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.core.context.rule.AdviceRule;
import com.aspectran.core.context.rule.AspectRule;
import com.aspectran.core.context.rule.AutowireRule;
import com.aspectran.core.context.rule.AutowireTargetRule;
import com.aspectran.core.context.rule.BeanRule;
import com.aspectran.core.context.rule.DescriptionRule;
import com.aspectran.core.context.rule.DispatchRule;
import com.aspectran.core.context.rule.ExceptionThrownRule;
import com.aspectran.core.context.rule.ForwardRule;
import com.aspectran.core.context.rule.IllegalRuleException;
import com.aspectran.core.context.rule.ItemRuleMap;
import com.aspectran.core.context.rule.ItemRuleUtils;
import com.aspectran.core.context.rule.JoinpointRule;
import com.aspectran.core.context.rule.MethodActionRule;
import com.aspectran.core.context.rule.ParameterBindingRule;
import com.aspectran.core.context.rule.PointcutRule;
import com.aspectran.core.context.rule.RedirectRule;
import com.aspectran.core.context.rule.ResponseRule;
import com.aspectran.core.context.rule.ScheduleRule;
import com.aspectran.core.context.rule.ScheduledJobRule;
import com.aspectran.core.context.rule.SettingsAdviceRule;
import com.aspectran.core.context.rule.TransformRule;
import com.aspectran.core.context.rule.TransletRule;
import com.aspectran.core.context.rule.parsing.RuleParsingContext;
import com.aspectran.core.context.rule.type.AutowireTargetType;
import com.aspectran.core.context.rule.type.FormatType;
import com.aspectran.core.context.rule.type.JoinpointTargetType;
import com.aspectran.core.context.rule.type.MethodType;
import com.aspectran.core.context.rule.type.ScopeType;
import com.aspectran.core.context.rule.util.Namespace;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Parses component classes for Aspectran's configuration annotations.
 * <p>This parser is responsible for interpreting annotations like {@code @Component},
 * {@code @Aspect}, {@code @Bean}, {@code @Schedule}, and request mapping annotations
 * to derive the corresponding configuration rules.
 * It acts as a gatekeeper for profile-based configurations by checking
 * {@code @Profile} on {@code @Component} classes and skipping those that do not
 * match the active environment profiles.
 * The discovered rules are then passed to an {@link AnnotatedConfigRelater} to be
 * integrated into the main configuration model.
 * </p>
 */
public class AnnotatedConfigParser {

    private static final Logger logger = LoggerFactory.getLogger(AnnotatedConfigParser.class);

    private final EnvironmentProfiles environmentProfiles;

    private final Collection<BeanRule> idBasedBeanRules;

    private final Collection<Set<BeanRule>> typeBasedBeanRules;

    private final Collection<BeanRule> configurableBeanRules;

    private final AnnotatedConfigRelater relater;

    /**
     * Instantiates a new Annotated config parser.
     * @param ruleParsingContext the rule-parsing context
     * @param relater the annotated config relater
     */
    public AnnotatedConfigParser(@NonNull RuleParsingContext ruleParsingContext, AnnotatedConfigRelater relater) {
        this.environmentProfiles = ruleParsingContext.getEnvironmentProfiles();
        this.idBasedBeanRules = ruleParsingContext.getBeanRuleRegistry().getIdBasedBeanRules();
        this.typeBasedBeanRules = ruleParsingContext.getBeanRuleRegistry().getTypeBasedBeanRules();
        this.configurableBeanRules = ruleParsingContext.getBeanRuleRegistry().getConfigurableBeanRules();
        this.relater = relater;
    }

    /**
     * Parses the annotated configuration.
     * @throws IllegalRuleException if an illegal rule is found
     */
    public void parse() throws IllegalRuleException {
        if (configurableBeanRules.isEmpty() && idBasedBeanRules.isEmpty() && typeBasedBeanRules.isEmpty()) {
            return;
        }

        if (!configurableBeanRules.isEmpty()) {
            if (logger.isDebugEnabled()) {
                logger.debug("Parsing bean rules for annotated configurations: {}", configurableBeanRules.size());
            }
            for (BeanRule beanRule : configurableBeanRules) {
                if (logger.isTraceEnabled()) {
                    logger.trace("configurableBeanRule {}", beanRule);
                }
                if (!beanRule.isFactoryOffered()) {
                    if (parseConfigurableBean(beanRule)) {
                        parseConstructorAutowire(beanRule);
                        parseFieldAutowire(beanRule);
                        parseMethodAutowire(beanRule);
                    }
                }
            }
        }

        if (!idBasedBeanRules.isEmpty()) {
            if (logger.isDebugEnabled()) {
                logger.debug("Parsing for ID-based bean rules: {}", idBasedBeanRules.size());
            }
            for (BeanRule beanRule : idBasedBeanRules) {
                if (logger.isTraceEnabled()) {
                    logger.trace("idBasedBeanRule {}", beanRule);
                }
                if (!beanRule.isFactoryOffered()) {
                    parseConstructorAutowire(beanRule);
                    parseFieldAutowire(beanRule);
                    parseMethodAutowire(beanRule);
                }
            }
        }

        if (!typeBasedBeanRules.isEmpty()) {
            if (logger.isDebugEnabled()) {
                logger.debug("Parsing for type-based bean rules: {}", typeBasedBeanRules.size());
            }
            for (Set<BeanRule> beanRules : typeBasedBeanRules) {
                for (BeanRule beanRule : beanRules) {
                    if (!beanRule.isFactoryOffered()) {
                        if (logger.isTraceEnabled()) {
                            logger.trace("typeBasedBeanRule {}", beanRule);
                        }
                        parseConstructorAutowire(beanRule);
                        parseFieldAutowire(beanRule);
                        parseMethodAutowire(beanRule);
                    }
                }
            }
        }
    }

    private boolean parseConfigurableBean(@NonNull BeanRule beanRule) throws IllegalRuleException {
        Class<?> beanClass = beanRule.getBeanClass();
        Component componentAnno = beanClass.getAnnotation(Component.class);
        if (componentAnno != null) {
            Profile profileAnno = beanClass.getAnnotation(Profile.class);
            if (profileAnno != null) {
                String profile = StringUtils.emptyToNull(profileAnno.value());
                if (profile != null && !environmentProfiles.matchesProfiles(profile)) {
                    relater.addForRemoval(beanRule);
                    return false;
                }
            }
            Namespace namespace = Namespace.of(componentAnno.value());
            if (beanClass.isAnnotationPresent(Aspect.class)) {
                parseAspectRule(beanClass, namespace);
            }
            if (beanClass.isAnnotationPresent(Bean.class)) {
                parseBeanRule(beanRule, namespace);
            }
            if (beanClass.isAnnotationPresent(Schedule.class)) {
                parseScheduleRule(beanRule, namespace);
            }
            for (Method method : beanClass.getMethods()) {
                Profile methodProfileAnno = method.getAnnotation(Profile.class);
                if (methodProfileAnno != null) {
                    String profile = StringUtils.emptyToNull(methodProfileAnno.value());
                    if (profile != null && !environmentProfiles.matchesProfiles(profile)) {
                        continue;
                    }
                }
                if (method.isAnnotationPresent(Bean.class)) {
                    parseFactoryBeanRule(beanRule.getId(), beanClass, method, namespace);
                } else if (method.isAnnotationPresent(Request.class) ||
                        method.isAnnotationPresent(RequestToGet.class) ||
                        method.isAnnotationPresent(RequestToPost.class) ||
                        method.isAnnotationPresent(RequestToPut.class) ||
                        method.isAnnotationPresent(RequestToPatch.class) ||
                        method.isAnnotationPresent(RequestToDelete.class)) {
                    parseTransletRule(beanClass, method, namespace);
                }
            }
            return true;
        }
        return false;
    }

    private void parseConstructorAutowire(@NonNull BeanRule beanRule) throws IllegalRuleException {
        if (beanRule.isConstructorAutowireParsed()) {
            return;
        } else {
            beanRule.setConstructorAutowireParsed(true);
        }
        ItemRuleMap ctorArgumentItemRuleMap = beanRule.getArgumentItemRuleMap();
        if (ctorArgumentItemRuleMap != null && !ctorArgumentItemRuleMap.isEmpty()) {
            return;
        }
        Class<?> beanClass = beanRule.getBeanClass();
        Constructor<?>[] constructors = beanClass.getDeclaredConstructors();
        Constructor<?> candidate = null;
        if (constructors.length == 1) {
            candidate = constructors[0];
        } else {
            for (Constructor<?> ctor : constructors) {
                if (ctor.isAnnotationPresent(Autowired.class)) {
                    candidate = ctor;
                    break;
                }
            }
        }
        if (candidate != null) {
            AutowireRule autowireRule = createAutowireRuleForConstructor(candidate);
            if (autowireRule != null) {
                beanRule.setConstructorAutowireRule(autowireRule);
                relater.relate(autowireRule);
            }
        }
    }

    private void parseFieldAutowire(@NonNull BeanRule beanRule) throws IllegalRuleException {
        if (beanRule.isFieldAutowireParsed()) {
            return;
        } else {
            beanRule.setFieldAutowireParsed(true);
        }
        Class<?> beanClass = beanRule.getBeanClass();
        while (beanClass != null && beanClass != Object.class) {
            for (Field field : beanClass.getDeclaredFields()) {
                if (field.isAnnotationPresent(Autowired.class)) {
                    AutowireRule autowireRule = createAutowireRuleForField(field);
                    beanRule.addAutowireRule(autowireRule);
                    relater.relate(autowireRule);
                } else if (field.isAnnotationPresent(Value.class)) {
                    AutowireRule autowireRule = createAutowireRuleForFieldValue(field);
                    if (autowireRule != null) {
                        beanRule.addAutowireRule(autowireRule);
                        relater.relate(autowireRule);
                    }
                }
            }
            beanClass = beanClass.getSuperclass();
        }
    }

    @SuppressWarnings("deprecation")
    private void parseMethodAutowire(@NonNull BeanRule beanRule) throws IllegalRuleException {
        if (beanRule.isMethodAutowireParsed()) {
            return;
        } else {
            beanRule.setMethodAutowireParsed(true);
        }
        Class<?> beanClass = beanRule.getBeanClass();
        while (beanClass != null && beanClass != Object.class) {
            for (Method method : beanClass.getDeclaredMethods()) {
                if (!method.isBridge()) {
                    if (method.isAnnotationPresent(Autowired.class) ||
                            (method.getParameterCount() == 1 && method.isAnnotationPresent(Value.class))) {
                        AutowireRule autowireRule = createAutowireRuleForMethod(method);
                        if (autowireRule != null) {
                            beanRule.addAutowireRule(autowireRule);
                            relater.relate(autowireRule);
                        }
                    } else // noinspection deprecation
                        if (method.isAnnotationPresent(Required.class) ||
                            method.isAnnotationPresent(NonNull.class) ||
                            method.getAnnotatedReturnType().isAnnotationPresent(NonNull.class)) {
                        BeanRuleAnalyzer.checkRequiredProperty(beanRule, method);
                    } else if (method.isAnnotationPresent(Initialize.class)) {
                        if (method.isAnnotationPresent(Destroy.class)) {
                            throw new IllegalRuleException("Found a method with both @Initialize and @Destroy in bean " + beanRule);
                        }
                        Initialize initializeAnno = method.getAnnotation(Initialize.class);
                        String profile = StringUtils.emptyToNull(initializeAnno.profile());
                        if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                            if (beanRule.getInitMethod() == null) {
                                beanRule.setInitMethod(method);
                                beanRule.setInitMethodParameterBindingRules(createParameterBindingRules(method));
                            } else {
                                throw new IllegalRuleException("Found duplicate methods to initialize bean " + beanRule);
                            }
                        }
                    } else if (method.isAnnotationPresent(Destroy.class)) {
                        Destroy destroyAnno = method.getAnnotation(Destroy.class);
                        String profile = StringUtils.emptyToNull(destroyAnno.profile());
                        if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                            if (beanRule.getDestroyMethod() == null) {
                                beanRule.setDestroyMethod(method);
                            } else {
                                throw new IllegalRuleException("Found duplicate methods to destroy bean " + beanRule);
                            }
                        }
                    }
                }
            }
            beanClass = beanClass.getSuperclass();
        }
    }

    private void parseAspectRule(@NonNull Class<?> beanClass, @Nullable Namespace namespace) throws IllegalRuleException {
        Aspect aspectAnno = beanClass.getAnnotation(Aspect.class);
        String aspectId = StringUtils.emptyToNull(aspectAnno.value());
        if (aspectId == null) {
            aspectId = StringUtils.emptyToNull(aspectAnno.id());
        }
        if (aspectId == null) {
            aspectId = beanClass.getName();
        }
        if (namespace != null) {
            aspectId = namespace.apply(aspectId);
        }
        int order = aspectAnno.order();
        Boolean isolated = (aspectAnno.isolated() ? Boolean.TRUE : null);

        AspectRule aspectRule = new AspectRule();
        aspectRule.setId(aspectId);
        aspectRule.setOrder(order);
        aspectRule.setIsolated(isolated);
        aspectRule.setAdviceBeanClass(beanClass);

        Joinpoint joinpointAnno = beanClass.getAnnotation(Joinpoint.class);
        if (joinpointAnno != null) {
            JoinpointTargetType target = joinpointAnno.target();
            MethodType[] methods = joinpointAnno.methods();
            String[] headers = joinpointAnno.headers();
            String[] pointcut = joinpointAnno.pointcut();

            JoinpointRule joinpointRule = new JoinpointRule();
            joinpointRule.setJoinpointTargetType(target);
            if (methods.length > 0) {
                joinpointRule.setMethods(methods);
            }
            if (headers.length > 0) {
                joinpointRule.setHeaders(headers);
            }
            if (pointcut.length > 0) {
                joinpointRule.setPointcutRule(PointcutRule.newInstance(pointcut));
            }
            aspectRule.setJoinpointRule(joinpointRule);
        }

        Settings settingsAnno = beanClass.getAnnotation(Settings.class);
        if (settingsAnno != null) {
            String text = StringUtils.joinWithLines(settingsAnno.value());
            if (!text.isEmpty()) {
                SettingsAdviceRule sar = new SettingsAdviceRule(aspectRule);
                SettingsAdviceRule.updateSettingsAdviceRule(sar, text);
                aspectRule.setSettingsAdviceRule(sar);
            }
        }

        for (Method method : beanClass.getMethods()) {
            Action actionAnno = method.getAnnotation(Action.class);
            String actionId = (actionAnno != null ? StringUtils.emptyToNull(actionAnno.value()) : null);
            if (method.isAnnotationPresent(Before.class)) {
                AdviceRule adviceRule = aspectRule.newBeforeAdviceRule();
                adviceRule.setAdviceAction(createMethodAdviceAction(adviceRule, actionId, beanClass, method));
            } else if (method.isAnnotationPresent(After.class)) {
                AdviceRule adviceRule = aspectRule.newAfterAdviceRule();
                adviceRule.setAdviceAction(createMethodAdviceAction(adviceRule, actionId, beanClass, method));
            } else if (method.isAnnotationPresent(Finally.class)) {
                AdviceRule adviceRule = aspectRule.newFinallyAdviceRule();
                adviceRule.setAdviceAction(createMethodAdviceAction(adviceRule, actionId, beanClass, method));
            } else {
                ExceptionThrown exceptionThrownAnno = method.getAnnotation(ExceptionThrown.class);
                if (exceptionThrownAnno != null) {
                    Class<? extends Throwable>[] types = exceptionThrownAnno.value();
                    AdviceRule adviceRule = aspectRule.newThrownAdviceRule();
                    MethodAction action = createMethodAdviceAction(adviceRule, actionId, beanClass, method);
                    ExceptionThrownRule exceptionThrownRule = ExceptionThrownRule.newInstance(types, action);
                    aspectRule.putExceptionThrownRule(exceptionThrownRule);
                    Transform transformAnno = method.getAnnotation(Transform.class);
                    if (transformAnno != null) {
                        TransformRule transformRule = parseTransformRule(transformAnno);
                        exceptionThrownRule.putResponseRule(transformRule);
                    } else {
                        Dispatch dispatchAnno = method.getAnnotation(Dispatch.class);
                        if (dispatchAnno != null) {
                            DispatchRule dispatchRule = parseDispatchRule(dispatchAnno);
                            exceptionThrownRule.putResponseRule(dispatchRule);
                        } else {
                            Redirect redirectAnno = method.getAnnotation(Redirect.class);
                            if (redirectAnno != null) {
                                RedirectRule redirectRule = parseRedirectRule(redirectAnno);
                                exceptionThrownRule.putResponseRule(redirectRule);
                            } else if (method.isAnnotationPresent(Forward.class)) {
                                throw new IllegalRuleException("Cannot apply the forward response rule to the exception thrown rule");
                            }
                        }
                    }
                }
            }
        }

        Description descriptionAnno = beanClass.getAnnotation(Description.class);
        DescriptionRule descriptionRule = parseDescriptionRule(descriptionAnno);
        if (descriptionRule != null) {
            aspectRule.setDescriptionRule(descriptionRule);
        }

        relater.relate(aspectRule);
    }

    private void parseBeanRule(@NonNull BeanRule beanRule, @Nullable Namespace namespace) throws IllegalRuleException {
        Class<?> beanClass = beanRule.getBeanClass();
        Bean beanAnno = beanClass.getAnnotation(Bean.class);
        String beanId = StringUtils.emptyToNull(beanAnno.value());
        if (beanId == null) {
            beanId = StringUtils.emptyToNull(beanAnno.id());
        }
        if (beanId != null && namespace != null) {
            beanId = namespace.apply(beanId);
        }
        String initMethodName = StringUtils.emptyToNull(beanAnno.initMethod());
        String destroyMethodName = StringUtils.emptyToNull(beanAnno.destroyMethod());
        String[] dependsOn = (beanAnno.dependsOn().length > 0 ? beanAnno.dependsOn() : null);
        boolean lazyInit = beanAnno.lazyInit();
        boolean lazyDestroy = beanAnno.lazyDestroy();
        boolean important = beanAnno.important();

        Scope scopeAnno = beanClass.getAnnotation(Scope.class);
        ScopeType scopeType = (scopeAnno != null ? scopeAnno.value() : ScopeType.SINGLETON);

        beanRule.setId(beanId);
        beanRule.setScopeType(scopeType);
        beanRule.setInitMethodName(initMethodName);
        beanRule.setDestroyMethodName(destroyMethodName);
        beanRule.setDependsOn(dependsOn);
        if (lazyInit) {
            beanRule.setLazyInit(Boolean.TRUE);
        }
        if (lazyDestroy) {
            beanRule.setLazyDestroy(Boolean.TRUE);
        }
        if (important) {
            beanRule.setImportant(Boolean.TRUE);
        }

        Description descriptionAnno = beanClass.getAnnotation(Description.class);
        DescriptionRule descriptionRule = parseDescriptionRule(descriptionAnno);
        if (descriptionRule != null) {
            beanRule.setDescriptionRule(descriptionRule);
        }

        Class<?> targetBeanClass = BeanRuleAnalyzer.resolveBeanClass(beanRule);
        relater.relate(targetBeanClass, beanRule);
    }

    private void parseFactoryBeanRule(
            @Nullable String factoryBeanId, @NonNull Class<?> factoryBeanClass,
            @NonNull Method method, @Nullable Namespace namespace) throws IllegalRuleException {
        Bean beanAnno = method.getAnnotation(Bean.class);
        String beanId = StringUtils.emptyToNull(beanAnno.value());
        if (beanId == null) {
            beanId = StringUtils.emptyToNull(beanAnno.id());
        }
        if (beanId == null) {
            beanId = method.getName();
        }
        if (namespace != null) {
            beanId = namespace.apply(beanId);
        }
        String initMethodName = StringUtils.emptyToNull(beanAnno.initMethod());
        String destroyMethodName = StringUtils.emptyToNull(beanAnno.destroyMethod());
        String[] dependsOn = (beanAnno.dependsOn().length > 0 ? beanAnno.dependsOn() : null);
        boolean lazyInit = beanAnno.lazyInit();
        boolean lazyDestroy = beanAnno.lazyDestroy();
        boolean important = beanAnno.important();

        Scope scopeAnno = factoryBeanClass.getAnnotation(Scope.class);
        ScopeType scopeType = (scopeAnno != null ? scopeAnno.value() : ScopeType.SINGLETON);

        BeanRule beanRule = new BeanRule();
        beanRule.setId(beanId);
        beanRule.setScopeType(scopeType);
        beanRule.setFactoryBeanId(factoryBeanId);
        beanRule.setFactoryBeanClass(factoryBeanClass);
        beanRule.setFactoryMethodName(method.getName());
        beanRule.setFactoryMethod(method);
        beanRule.setFactoryMethodParameterBindingRules(createParameterBindingRules(method));
        beanRule.setFactoryOffered(true);
        beanRule.setInitMethodName(initMethodName);
        beanRule.setDestroyMethodName(destroyMethodName);
        beanRule.setDependsOn(dependsOn);
        if (lazyInit) {
            beanRule.setLazyInit(Boolean.TRUE);
        }
        if (lazyDestroy) {
            beanRule.setLazyDestroy(Boolean.TRUE);
        }
        if (important) {
            beanRule.setImportant(Boolean.TRUE);
        }

        Description descriptionAnno = factoryBeanClass.getAnnotation(Description.class);
        DescriptionRule descriptionRule = parseDescriptionRule(descriptionAnno);
        if (descriptionRule != null) {
            beanRule.setDescriptionRule(descriptionRule);
        }

        Class<?> targetBeanClass = BeanRuleAnalyzer.resolveBeanClass(beanRule);
        relater.relate(targetBeanClass, beanRule);
    }

    private void parseScheduleRule(@NonNull BeanRule beanRule, @Nullable Namespace namespace) throws IllegalRuleException {
        Class<?> beanClass = beanRule.getBeanClass();
        Schedule scheduleAnno = beanClass.getAnnotation(Schedule.class);
        String scheduleId = StringUtils.emptyToNull(scheduleAnno.id());
        if (scheduleId != null && namespace != null) {
            scheduleId = namespace.apply(scheduleId);
        }

        ScheduleRule scheduleRule = ScheduleRule.newInstance(scheduleId,
                (scheduleAnno.isolated() ? Boolean.TRUE : null),
                (scheduleAnno.disabled() ? Boolean.TRUE : null));

        String schedulerBeanId = StringUtils.emptyToNull(scheduleAnno.scheduler());
        if (schedulerBeanId != null) {
            scheduleRule.setSchedulerBeanId(schedulerBeanId);
        }

        CronTrigger cronTriggerAnno = scheduleAnno.cronTrigger();
        String expression = StringUtils.emptyToNull(cronTriggerAnno.expression());
        if (expression != null) {
            ScheduleRule.updateTriggerExpression(scheduleRule, cronTriggerAnno);
        } else {
            SimpleTrigger simpleTriggerAnno = scheduleAnno.simpleTrigger();
            ScheduleRule.updateTriggerExpression(scheduleRule, simpleTriggerAnno);
        }

        Job[] jobs = scheduleAnno.jobs();
        for (Job job : jobs) {
            String transletName = StringUtils.emptyToNull(job.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(job.translet());
            }
            ScheduledJobRule jobRule = new ScheduledJobRule(scheduleRule);
            jobRule.setTransletName(transletName);
            if (job.isolated()) {
                jobRule.setIsolated(Boolean.TRUE);
            }
            if (job.disabled()) {
                jobRule.setDisabled(Boolean.TRUE);
            }
            scheduleRule.addScheduledJobRule(jobRule);
        }

        Description descriptionAnno = beanClass.getAnnotation(Description.class);
        DescriptionRule descriptionRule = parseDescriptionRule(descriptionAnno);
        if (descriptionRule != null) {
            scheduleRule.setDescriptionRule(descriptionRule);
        }

        relater.relate(scheduleRule);
    }

    private void parseTransletRule(@NonNull Class<?> beanClass, @NonNull Method method, @Nullable Namespace namespace)
            throws IllegalRuleException {
        Request requestAnno = method.getAnnotation(Request.class);
        RequestToGet requestToGetAnno = method.getAnnotation(RequestToGet.class);
        RequestToPost requestToPostAnno = method.getAnnotation(RequestToPost.class);
        RequestToPut requestToPutAnno = method.getAnnotation(RequestToPut.class);
        RequestToPatch requestToPatchAnno = method.getAnnotation(RequestToPatch.class);
        RequestToDelete requestToDeleteAnno = method.getAnnotation(RequestToDelete.class);

        String transletName = null;
        MethodType[] allowedMethods = null;
        Boolean async = null;
        Long timeout = null;
        if (requestAnno != null) {
            transletName = StringUtils.emptyToNull(requestAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestAnno.translet());
            }
            allowedMethods = requestAnno.method();
            if (requestAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestAnno.timeout() != -1L) {
                timeout = requestAnno.timeout();
            }
        } else if (requestToGetAnno != null) {
            transletName = StringUtils.emptyToNull(requestToGetAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestToGetAnno.translet());
            }
            allowedMethods = new MethodType[] {MethodType.GET};
            if (requestToGetAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestToGetAnno.timeout() != -1L) {
                timeout = requestToGetAnno.timeout();
            }
        } else if (requestToPostAnno != null) {
            transletName = StringUtils.emptyToNull(requestToPostAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestToPostAnno.translet());
            }
            allowedMethods = new MethodType[] {MethodType.POST};
            if (requestToPostAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestToPostAnno.timeout() != -1L) {
                timeout = requestToPostAnno.timeout();
            }
        } else if (requestToPutAnno != null) {
            transletName = StringUtils.emptyToNull(requestToPutAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestToPutAnno.translet());
            }
            allowedMethods = new MethodType[] {MethodType.PUT};
            if (requestToPutAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestToPutAnno.timeout() != -1L) {
                timeout = requestToPutAnno.timeout();
            }
        } else if (requestToPatchAnno != null) {
            transletName = StringUtils.emptyToNull(requestToPatchAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestToPatchAnno.translet());
            }
            allowedMethods = new MethodType[] {MethodType.PATCH};
            if (requestToPatchAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestToPatchAnno.timeout() != -1L) {
                timeout = requestToPatchAnno.timeout();
            }
        } else if (requestToDeleteAnno != null) {
            transletName = StringUtils.emptyToNull(requestToDeleteAnno.value());
            if (transletName == null) {
                transletName = StringUtils.emptyToNull(requestToDeleteAnno.translet());
            }
            allowedMethods = new MethodType[] {MethodType.DELETE};
            if (requestToDeleteAnno.async()) {
                async = Boolean.TRUE;
            }
            if (requestToDeleteAnno.timeout() != -1L) {
                timeout = requestToDeleteAnno.timeout();
            }
        }
        if (transletName != null) {
            transletName = transletName.trim();
        }
        if (namespace != null) {
            transletName = namespace.applyForTranslet(transletName);
        }

        TransletRule transletRule = TransletRule.newInstance(transletName, allowedMethods, async, timeout);

        ParamItem[] paramItemAnnos = method.getAnnotationsByType(ParamItem.class);
        if (paramItemAnnos.length > 0) {
            ItemRuleMap itemRuleMap = new ItemRuleMap();
            for (ParamItem paramItemAnno : paramItemAnnos) {
                String profile = StringUtils.emptyToNull(paramItemAnno.profile());
                if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                    itemRuleMap.putItemRule(ItemRuleUtils.toItemRule(paramItemAnno));
                }
            }
            transletRule.touchRequestRule().setParameterItemRuleMap(itemRuleMap);
        }

        AttrItem[] attrItemAnnos = method.getAnnotationsByType(AttrItem.class);
        if (attrItemAnnos.length > 0) {
            ItemRuleMap itemRuleMap = new ItemRuleMap();
            for (AttrItem attrItemAnno : attrItemAnnos) {
                String profile = StringUtils.emptyToNull(attrItemAnno.profile());
                if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                    itemRuleMap.putItemRule(ItemRuleUtils.toItemRule(attrItemAnno));
                }
            }
            transletRule.touchRequestRule().setAttributeItemRuleMap(itemRuleMap);
        }

        Multipart multipartAnno = method.getAnnotation(Multipart.class);
        if (multipartAnno == null) {
            multipartAnno = beanClass.getAnnotation(Multipart.class);
        }
        if (multipartAnno != null) {
            transletRule.touchRequestRule().setMultipartFormDataParser(multipartAnno.value());
        } else {
            for (Class<?> paramType : method.getParameterTypes()) {
                if (FileParameter.class.isAssignableFrom(paramType) ||
                        (paramType.isArray() && FileParameter.class.isAssignableFrom(paramType.getComponentType())) ||
                        FileParameterMap.class.isAssignableFrom(paramType)) {
                    transletRule.touchRequestRule().setMultipartFormDataParser("");
                    break;
                }
            }
        }

        Action actionAnno = method.getAnnotation(Action.class);
        String actionId = (actionAnno != null ? StringUtils.emptyToNull(actionAnno.value()) : null);
        Executable methodAction = createMethodAction(actionId, beanClass, method);
        transletRule.putActionRule(methodAction);

        Class<?> returnType = method.getReturnType();
        if (StreamingResponder.class.isAssignableFrom(returnType)) {
            transletRule.setResponseRule(ResponseRule.newInstance(new StreamingResponse()));
        } else if (CustomTransformer.class.isAssignableFrom(returnType)) {
            transletRule.setResponseRule(ResponseRule.newInstance(new CustomTransformResponse()));
        } else {
            Transform transformAnno = method.getAnnotation(Transform.class);
            if (transformAnno != null) {
                TransformRule transformRule = parseTransformRule(transformAnno);
                transletRule.setResponseRule(ResponseRule.newInstance(transformRule));
            } else {
                Dispatch dispatchAnno = method.getAnnotation(Dispatch.class);
                if (dispatchAnno != null) {
                    DispatchRule dispatchRule = parseDispatchRule(dispatchAnno);
                    transletRule.setResponseRule(ResponseRule.newInstance(dispatchRule));
                } else {
                    Forward forwardAnno = method.getAnnotation(Forward.class);
                    if (forwardAnno != null) {
                        ForwardRule forwardRule = parseForwardRule(forwardAnno);
                        transletRule.setResponseRule(ResponseRule.newInstance(forwardRule));
                    } else {
                        Redirect redirectAnno = method.getAnnotation(Redirect.class);
                        if (redirectAnno != null) {
                            RedirectRule redirectRule = parseRedirectRule(redirectAnno);
                            transletRule.setResponseRule(ResponseRule.newInstance(redirectRule));
                        }
                    }
                }
            }
        }

        Description descriptionAnno = method.getAnnotation(Description.class);
        DescriptionRule descriptionRule = parseDescriptionRule(descriptionAnno);
        if (descriptionRule != null) {
            transletRule.setDescriptionRule(descriptionRule);
        }

        relater.relate(transletRule);
    }

    @NonNull
    private TransformRule parseTransformRule(@NonNull Transform transformAnno) {
        FormatType formatType = transformAnno.value();
        if (formatType == FormatType.NONE) {
            formatType = transformAnno.format();
        }
        String contentType = StringUtils.emptyToNull(transformAnno.contentType());
        String templateId = StringUtils.emptyToNull(transformAnno.template());
        String encoding = StringUtils.emptyToNull(transformAnno.encoding());
        Boolean pretty = (transformAnno.pretty() ? Boolean.TRUE : null);
        TransformRule transformRule = TransformRule.newInstance(formatType, contentType, encoding, pretty);
        transformRule.setTemplateId(templateId);
        return transformRule;
    }

    @NonNull
    private DispatchRule parseDispatchRule(@NonNull Dispatch dispatchAnno) throws IllegalRuleException {
        String name = StringUtils.emptyToNull(dispatchAnno.value());
        if (name == null) {
            name = StringUtils.emptyToNull(dispatchAnno.name());
        }
        String dispatcher = StringUtils.emptyToNull(dispatchAnno.dispatcher());
        String contentType = StringUtils.emptyToNull(dispatchAnno.contentType());
        String encoding = StringUtils.emptyToNull(dispatchAnno.encoding());
        return DispatchRule.newInstance(name, dispatcher, contentType, encoding);
    }

    @NonNull
    private ForwardRule parseForwardRule(@NonNull Forward forwardAnno) throws IllegalRuleException {
        String translet = StringUtils.emptyToNull(forwardAnno.value());
        if (translet == null) {
            translet = StringUtils.emptyToNull(forwardAnno.translet());
        }
        ForwardRule forwardRule = ForwardRule.newInstance(translet);
        AttrItem[] attrItemAnnos = forwardAnno.attributes();
        if (attrItemAnnos.length > 0) {
            ItemRuleMap itemRuleMap = new ItemRuleMap();
            for (AttrItem attrItemAnno : attrItemAnnos) {
                String profile = StringUtils.emptyToNull(attrItemAnno.profile());
                if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                    itemRuleMap.putItemRule(ItemRuleUtils.toItemRule(attrItemAnno));
                }
            }
            forwardRule.setAttributeItemRuleMap(itemRuleMap);
        }
        return forwardRule;
    }

    @NonNull
    private RedirectRule parseRedirectRule(@NonNull Redirect redirectAnno) throws IllegalRuleException {
        String path = StringUtils.emptyToNull(redirectAnno.value());
        if (path == null) {
            path = StringUtils.emptyToNull(redirectAnno.path());
        }
        RedirectRule redirectRule = RedirectRule.newInstance(path);
        ParamItem[] paramItemAnnos = redirectAnno.parameters();
        if (paramItemAnnos.length > 0) {
            ItemRuleMap itemRuleMap = new ItemRuleMap();
            for (ParamItem paramItemAnno : paramItemAnnos) {
                String profile = StringUtils.emptyToNull(paramItemAnno.profile());
                if (profile == null || environmentProfiles.matchesProfiles(profile)) {
                    itemRuleMap.putItemRule(ItemRuleUtils.toItemRule(paramItemAnno));
                }
            }
            redirectRule.setParameterItemRuleMap(itemRuleMap);
        }
        return redirectRule;
    }

    private DescriptionRule parseDescriptionRule(Description descriptionAnno) {
        if (descriptionAnno != null) {
            String description = StringUtils.emptyToNull(descriptionAnno.value());
            if (description != null) {
                DescriptionRule descriptionRule = new DescriptionRule();
                descriptionRule.setContent(description);
                return descriptionRule;
            }
        }
        return null;
    }

    @Nullable
    private AutowireRule createAutowireRuleForConstructor(@NonNull Constructor<?> constructor)
            throws IllegalRuleException {
        Parameter[] params = constructor.getParameters();
        if (params.length == 0) {
            return null;
        }

        AutowireTargetRule[] autowireTargetRules = AutowireTargetRule.newArrayInstance(params.length);
        for (int i = 0; i < params.length; i++) {
            Parameter param = params[i];
            configureAutowireTargetRule(
                    autowireTargetRules[i],
                    param.getType(),
                    param.getParameterizedType(),
                    param.getAnnotation(Value.class),
                    param.getAnnotation(Qualifier.class),
                    null,
                    null,
                    constructor);
        }

        Autowired autowiredAnno = constructor.getAnnotation(Autowired.class);
        boolean required = (autowiredAnno == null || autowiredAnno.required());

        AutowireRule autowireRule = new AutowireRule();
        autowireRule.setTargetType(AutowireTargetType.CONSTRUCTOR);
        autowireRule.setTarget(constructor);
        autowireRule.setAutowireTargetRules(autowireTargetRules);
        autowireRule.setRequired(required);
        return autowireRule;
    }

    @NonNull
    private AutowireRule createAutowireRuleForField(@NonNull Field field) throws IllegalRuleException {
        AutowireTargetRule autowireTargetRule = AutowireTargetRule.newInstance();
        configureAutowireTargetRule(
                autowireTargetRule,
                field.getType(),
                field.getGenericType(),
                field.getAnnotation(Value.class),
                field.getAnnotation(Qualifier.class),
                null,
                null,
                field);

        Autowired autowiredAnno = field.getAnnotation(Autowired.class);
        boolean required = (autowiredAnno == null || autowiredAnno.required());

        AutowireRule autowireRule = new AutowireRule();
        autowireRule.setTargetType(AutowireTargetType.FIELD);
        autowireRule.setTarget(field);
        autowireRule.setAutowireTargetRules(autowireTargetRule);
        autowireRule.setRequired(required);
        return autowireRule;
    }

    @Nullable
    private AutowireRule createAutowireRuleForFieldValue(@NonNull Field field) throws IllegalRuleException {
        Value valueAnno = field.getAnnotation(Value.class);
        if (valueAnno != null) {
            String expression = StringUtils.emptyToNull(valueAnno.value());
            if (expression != null) {
                AutowireTargetRule autowireTargetRule = AutowireTargetRule.newInstance();
                autowireTargetRule.setExpression(expression);

                Autowired autowiredAnno = field.getAnnotation(Autowired.class);
                boolean required = (autowiredAnno != null && autowiredAnno.required());

                AutowireRule autowireRule = new AutowireRule();
                autowireRule.setTargetType(AutowireTargetType.FIELD_VALUE);
                autowireRule.setTarget(field);
                autowireRule.setAutowireTargetRules(autowireTargetRule);
                autowireRule.setRequired(required);
                return autowireRule;
            }
        }
        return null;
    }

    @Nullable
    private AutowireRule createAutowireRuleForMethod(@NonNull Method method) throws IllegalRuleException {
        Parameter[] params = method.getParameters();
        if (params.length == 0) {
            return null;
        }

        Value typicalValueAnno = method.getAnnotation(Value.class);
        String upperValue = (typicalValueAnno != null ? StringUtils.emptyToNull(typicalValueAnno.value()) : null);
        Autowired autowiredAnno = method.getAnnotation(Autowired.class);
        if (autowiredAnno == null && upperValue == null) {
            return null;
        }

        String upperQualifier = null;
        Qualifier typicalQualifierAnno = method.getAnnotation(Qualifier.class);
        if (typicalQualifierAnno != null) {
            upperQualifier = StringUtils.emptyToNull(typicalQualifierAnno.value());
        }

        AutowireTargetRule[] autowireTargetRules = AutowireTargetRule.newArrayInstance(params.length);
        for (int i = 0; i < params.length; i++) {
            Parameter param = params[i];
            configureAutowireTargetRule(
                    autowireTargetRules[i],
                    param.getType(),
                    param.getParameterizedType(),
                    param.getAnnotation(Value.class),
                    param.getAnnotation(Qualifier.class),
                    upperValue,
                    upperQualifier,
                    method);
        }

        boolean required = (autowiredAnno == null || autowiredAnno.required());

        AutowireRule autowireRule = new AutowireRule();
        autowireRule.setTargetType(AutowireTargetType.METHOD);
        autowireRule.setTarget(method);
        autowireRule.setAutowireTargetRules(autowireTargetRules);
        autowireRule.setRequired(required);
        return autowireRule;
    }

    private void configureAutowireTargetRule(
            @NonNull AutowireTargetRule targetRule,
            @NonNull Class<?> rawType,
            @Nullable Type genericType,
            @Nullable Value valueAnno,
            @Nullable Qualifier qualifierAnno,
            @Nullable String upperValue,
            @Nullable String upperQualifier,
            @NonNull Member member) throws IllegalRuleException {
        String expression = (valueAnno != null ? StringUtils.emptyToNull(valueAnno.value()) : null);
        String qualifier = (qualifierAnno != null ? StringUtils.emptyToNull(qualifierAnno.value()) : null);
        if (expression != null) {
            targetRule.setExpression(expression);
        } else if (qualifier != null) {
            targetRule.setQualifier(qualifier);
        } else if (upperValue != null) {
            targetRule.setExpression(upperValue);
        } else if (upperQualifier != null) {
            targetRule.setQualifier(upperQualifier);
        }

        if (rawType == Optional.class) {
            targetRule.setOptional(true);
            Class<?> actualType = resolveOptionalElementType(genericType);
            if (actualType == null) {
                throw new IllegalRuleException("Cannot determine generic type for Optional target at " + member);
            }
            targetRule.setType(actualType);
        } else if (targetRule.getValueExpression() == null && targetRule.getQualifier() == null) {
            Class<?> elementType = resolveMultiBeanElementType(rawType, genericType);
            if (elementType != null) {
                targetRule.setType(elementType);
                targetRule.setContainerType(rawType);
            } else {
                targetRule.setType(rawType);
            }
        } else {
            targetRule.setType(rawType);
        }
    }

    @Nullable
    private Class<?> resolveOptionalElementType(@Nullable Type genericType) {
        if (genericType instanceof ParameterizedType pt) {
            Type[] typeArgs = pt.getActualTypeArguments();
            if (typeArgs.length == 1) {
                return resolveGenericClass(typeArgs[0]);
            }
        }
        return null;
    }

    @Nullable
    private Class<?> resolveMultiBeanElementType(@NonNull Class<?> rawType, @Nullable Type genericType) {
        if (rawType.isArray()) {
            Class<?> componentType = rawType.getComponentType();
            return (!componentType.isPrimitive() ? componentType : null);
        }
        if (rawType == Collection.class || rawType == List.class || rawType == Set.class) {
            if (genericType instanceof ParameterizedType pt) {
                Type[] typeArgs = pt.getActualTypeArguments();
                if (typeArgs.length == 1) {
                    return resolveGenericClass(typeArgs[0]);
                }
            }
        } else if (rawType == Map.class) {
            if (genericType instanceof ParameterizedType pt) {
                Type[] typeArgs = pt.getActualTypeArguments();
                if (typeArgs.length == 2 && resolveGenericClass(typeArgs[0]) == String.class) {
                    return resolveGenericClass(typeArgs[1]);
                }
            }
        }
        return null;
    }

    @Nullable
    private Class<?> resolveGenericClass(@Nullable Type type) {
        if (type instanceof Class<?> clazz) {
            return clazz;
        }
        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
            return raw;
        }
        if (type instanceof WildcardType wt) {
            Type[] upperBounds = wt.getUpperBounds();
            if (upperBounds.length > 0) {
                return resolveGenericClass(upperBounds[0]);
            }
        }
        return null;
    }

    @NonNull
    private MethodAction createMethodAction(String actionId, Class<?> beanClass, Method method) {
        MethodActionRule methodActionRule = new MethodActionRule();
        methodActionRule.setActionId(actionId);
        methodActionRule.setBeanClass(beanClass);
        methodActionRule.setMethod(method);
        methodActionRule.setParameterBindingRules(createParameterBindingRules(method));
        return new MethodAction(methodActionRule);
    }

    @NonNull
    private MethodAdviceAction createMethodAdviceAction(
            AdviceRule adviceRule, String actionId, Class<?> beanClass, Method method) {
        MethodActionRule methodActionRule = new MethodActionRule();
        methodActionRule.setActionId(actionId);
        methodActionRule.setBeanClass(beanClass);
        methodActionRule.setMethod(method);
        methodActionRule.setParameterBindingRules(createParameterBindingRules(method));
        return new MethodAdviceAction(adviceRule, methodActionRule);
    }

    static ParameterBindingRule @Nullable [] createParameterBindingRules(@NonNull Method method) {
        java.lang.reflect.Parameter[] params = method.getParameters();
        if (params.length == 0) {
            return null;
        }
        ParameterBindingRule[] bindingRules = new ParameterBindingRule[params.length];
        int cnt = 0;
        for (java.lang.reflect.Parameter param : params) {
            Qualifier qualifierAnno = param.getAnnotation(Qualifier.class);
            String qualifier = null;
            if (qualifierAnno != null) {
                qualifier = StringUtils.emptyToNull(qualifierAnno.value());
            }
            if (qualifier == null) {
                qualifier = param.getName();
            }

            Format formatAnno = param.getAnnotation(Format.class);
            String format = null;
            if (formatAnno != null) {
                format = StringUtils.emptyToNull(formatAnno.value());
            }

            // The framework automatically injects translet parameter, so they are not
            // treated as required request parameters even if annotated with @NonNull.
            @SuppressWarnings("deprecation")
            boolean required = (param.isAnnotationPresent(Required.class) ||
                    ((param.isAnnotationPresent(NonNull.class) ||
                            param.getAnnotatedType().isAnnotationPresent(NonNull.class))
                            && param.getType() != Translet.class));

            ParameterBindingRule bindingRule = new ParameterBindingRule();
            bindingRule.setType(param.getType());
            bindingRule.setName(qualifier);
            bindingRule.setFormat(format);
            bindingRule.setRequired(required);
            bindingRule.setAnnotations(param.getAnnotations());
            bindingRules[cnt++] = bindingRule;
        }
        return bindingRules;
    }

}
