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
package com.aspectran.mybatis;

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
import com.aspectran.mybatis.routing.RoutingSqlSessionAgent;
import com.aspectran.mybatis.tx.MyBatisTransactionalInterceptor;
import com.aspectran.mybatis.tx.TransactionContext;
import com.aspectran.utils.Assert;
import com.aspectran.utils.ToStringBuilder;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.TransactionIsolationLevel;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Helper class that dynamically registers an Aspectran {@link AspectRule} for
 * {@link SqlSessionAdvice}.
 *
 * <p>This class encapsulates the complex logic of configuring pointcuts,
 * joinpoints, and advice actions to manage the lifecycle of a MyBatis
 * {@link org.apache.ibatis.session.SqlSession} automatically via AOP.</p>
 *
 * <p>It is used by {@link DefaultSqlSessionAgent} and {@link RoutingSqlSessionAgent}
 * to ensure that the required transaction aspects are present in the
 * activity context.</p>
 *
 * <p>Created: 2025/10/22</p>
 */
public class SqlSessionAdviceRegister {

    private static final Logger logger = LoggerFactory.getLogger(SqlSessionAdviceRegister.class);

    private final ActivityContext activityContext;

    private String txAspectId;

    private String sqlSessionFactoryBeanId;

    private Function<Activity, SqlSessionFactory> sqlSessionFactoryResolver;

    private String targetBeanId;

    private Class<?> targetBeanClass;

    private String[] includeMethodNamePatterns;

    private String[] excludeMethodNamePatterns;

    private ExecutorType executorType;

    private TransactionIsolationLevel isolationLevel;

    private boolean autoCommit;

    private boolean readOnly;

    private boolean readOnlyRollbackOnClose;

    private int timeoutSeconds = -1;

    /**
     * Instantiates a new SqlSessionAdviceRegister.
     * @param activityContext the activity context
     */
    public SqlSessionAdviceRegister(ActivityContext activityContext) {
        this.activityContext = activityContext;
    }

    /**
     * Sets the ID for the aspect rule to be registered. This ID is used by
     * {@link DefaultSqlSessionAgent} to look up the advice bean.
     * @param txAspectId the aspect ID
     */
    public void setTxAspectId(String txAspectId) {
        this.txAspectId = txAspectId;
    }

    /**
     * Sets the bean ID of the {@link SqlSessionFactory} to be used.
     * @param sqlSessionFactoryBeanId the bean ID of the SqlSessionFactory
     */
    public void setSqlSessionFactoryBeanId(String sqlSessionFactoryBeanId) {
        this.sqlSessionFactoryBeanId = sqlSessionFactoryBeanId;
    }

    /**
     * Sets a dynamic per-activity resolver for the {@link SqlSessionFactory}.
     * When set, each activity lazily resolves its target {@link SqlSessionFactory}
     * via this function instead of capturing a single factory at registration time.
     * @param sqlSessionFactoryResolver the factory resolver function
     */
    public void setSqlSessionFactoryResolver(Function<Activity, SqlSessionFactory> sqlSessionFactoryResolver) {
        this.sqlSessionFactoryResolver = sqlSessionFactoryResolver;
    }

    /**
     * Sets the ID of the target bean to which the SqlSession advice will be applied.
     * @param targetBeanId the target bean ID
     */
    public void setTargetBeanId(String targetBeanId) {
        this.targetBeanId = targetBeanId;
    }

    /**
     * Sets the target bean class to which the SqlSession advice will be applied.
     * Typically, this is a subclass of {@link DefaultSqlSessionAgent}.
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
     * Sets the default {@link ExecutorType} for the sessions.
     * @param executorType the executor type
     */
    public void setExecutorType(ExecutorType executorType) {
        this.executorType = executorType;
    }

    /**
     * Sets the transaction isolation level for the sessions.
     * @param isolationLevel the transaction isolation level
     */
    public void setIsolationLevel(TransactionIsolationLevel isolationLevel) {
        this.isolationLevel = isolationLevel;
    }

    /**
     * Sets whether to enable auto-commit for the sessions.
     * @param autoCommit true to enable auto-commit, false otherwise
     */
    public void setAutoCommit(boolean autoCommit) {
        this.autoCommit = autoCommit;
    }

    /**
     * Sets whether to enable read-only mode for the sessions.
     * @param readOnly true to enable read-only mode, false otherwise
     */
    public void setReadOnly(boolean readOnly) {
        this.readOnly = readOnly;
    }

    /**
     * Sets whether to force a rollback when closing a read-only session.
     * @param readOnlyRollbackOnClose true to force rollback on close, false otherwise
     */
    public void setReadOnlyRollbackOnClose(boolean readOnlyRollbackOnClose) {
        this.readOnlyRollbackOnClose = readOnlyRollbackOnClose;
    }

    /**
     * Sets the transaction timeout in seconds.
     * @param timeoutSeconds the timeout in seconds, or {@code -1} for no timeout
     */
    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public void register() {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        Assert.notNull(targetBeanClass, "targetBeanClass must not be null");

        if (activityContext.getAspectRuleRegistry().contains(txAspectId)) {
            throw new IllegalStateException("SqlSessionAdvice is already registered with aspect id '" +
                    txAspectId + "'");
        }

        final SqlSessionFactory fixedFactory = (sqlSessionFactoryResolver == null ? resolveSqlSessionFactory() : null);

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

        ToStringBuilder sqlSessionDesc = new ToStringBuilder();
        if (fixedFactory != null) {
            sqlSessionDesc.append("executorType",
                    (executorType != null ? executorType : fixedFactory.getConfiguration().getDefaultExecutorType()));
        } else if (executorType != null) {
            sqlSessionDesc.append("executorType", executorType);
        } else {
            sqlSessionDesc.append("routing", "dynamic");
        }
        if (isolationLevel != null) {
            sqlSessionDesc.append("isolationLevel", isolationLevel);
        } else {
            sqlSessionDesc.appendForce("autoCommit", autoCommit);
        }
        sqlSessionDesc.appendForce("readOnly", readOnly);
        if (readOnly) {
            sqlSessionDesc.appendForce("rollbackOnClose", readOnlyRollbackOnClose);
        }
        if (timeoutSeconds > 0) {
            sqlSessionDesc.append("timeoutSeconds", timeoutSeconds);
        }

        AdviceRule beforeAdviceRule = aspectRule.newBeforeAdviceRule();
        beforeAdviceRule.setAdviceAction(new Executable() {
            @Override
            public Object execute(Activity activity) throws Exception {
                SqlSessionAdvice sqlSessionAdvice = createSqlSessionAdvice(activity, fixedFactory);
                TransactionContext.onAdviceCreated(activity, sqlSessionAdvice);
                return sqlSessionAdvice;
            }

            @Override
            public void toString(@NonNull ToStringBuilder tsb) {
                tsb.append("sqlSession", sqlSessionDesc);
            }
        });

        registerTransactionSupport(fixedFactory);

        AdviceRule afterAdviceRule = aspectRule.newAfterAdviceRule();
        afterAdviceRule.setAdviceAction("SqlSessionAdvice.commit()", activity -> {
            SqlSessionAdvice sqlSessionAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (sqlSessionAdvice != null) {
                sqlSessionAdvice.commit();
            }
            return null;
        });

        AdviceRule thrownAdviceRule = aspectRule.newThrownAdviceRule();
        thrownAdviceRule.setAdviceAction("SqlSessionAdvice.rollback()", activity -> {
            SqlSessionAdvice sqlSessionAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (sqlSessionAdvice != null) {
                sqlSessionAdvice.rollback();
            }
            return null;
        });

        AdviceRule finallyAdviceRule = aspectRule.newFinallyAdviceRule();
        finallyAdviceRule.setAdviceAction("SqlSessionAdvice.close()", activity -> {
            SqlSessionAdvice sqlSessionAdvice = activity.getBeforeAdviceResult(txAspectId);
            if (sqlSessionAdvice != null) {
                sqlSessionAdvice.close();
            }
            return null;
        });

        try {
            activityContext.getAspectRuleRegistry().addAspectRule(aspectRule);
            if (logger.isDebugEnabled()) {
                logger.debug("Registered AspectRule {}", aspectRule);
            }
        } catch (IllegalRuleException e) {
            ToStringBuilder tsb = new ToStringBuilder("Failed to register SqlSessionAdvice with");
            tsb.append("txAspectId", txAspectId);
            tsb.append("sqlSessionFactoryBeanId", sqlSessionFactoryBeanId);
            throw new RuntimeException(tsb.toString(), e);
        }
    }

    /**
     * Registers the {@link SqlSessionAdvice} factory and {@link MyBatisTransactionalInterceptor}
     * on the {@link ActivityContext} without registering an {@link AspectRule}.
     * <p>This is invoked when a custom {@code AspectRule} for {@code txAspectId} is
     * already present so that {@link com.aspectran.mybatis.tx.SqlSessionTransactionTemplate}
     * and {@link com.aspectran.mybatis.tx.Transactional} continue to work seamlessly.</p>
     */
    public void registerTransactionSupport() {
        registerTransactionSupport(null);
    }

    private void registerTransactionSupport(@Nullable SqlSessionFactory fixedFactory) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        if (!TransactionContext.hasAdviceFactory(activityContext, txAspectId)) {
            Function<Activity, SqlSessionAdvice> factory;
            if (sqlSessionFactoryResolver != null || fixedFactory != null) {
                factory = activity -> createSqlSessionAdvice(activity, fixedFactory);
            } else {
                AtomicReference<SqlSessionFactory> lazyFactory = new AtomicReference<>();
                factory = activity -> createLazySqlSessionAdvice(lazyFactory);
            }
            TransactionContext.registerAdviceFactory(activityContext, txAspectId, factory);
        }
        MyBatisTransactionalInterceptor.registerIfAbsent(activityContext);
    }

    @NonNull
    private SqlSessionAdvice createSqlSessionAdvice(@Nullable Activity activity,
                                                    @Nullable SqlSessionFactory fixedFactory) {
        SqlSessionAdvice sqlSessionAdvice = (sqlSessionFactoryResolver != null ?
                new SqlSessionAdvice(() -> sqlSessionFactoryResolver.apply(activity)) :
                new SqlSessionAdvice(fixedFactory));
        return applyAdviceSettings(sqlSessionAdvice);
    }

    @NonNull
    private SqlSessionAdvice createLazySqlSessionAdvice(@NonNull AtomicReference<SqlSessionFactory> lazyFactory) {
        SqlSessionAdvice sqlSessionAdvice = new SqlSessionAdvice(() -> {
            SqlSessionFactory factory = lazyFactory.get();
            if (factory == null) {
                factory = resolveSqlSessionFactory();
                lazyFactory.compareAndSet(null, factory);
            }
            return factory;
        });
        return applyAdviceSettings(sqlSessionAdvice);
    }

    @NonNull
    private SqlSessionAdvice applyAdviceSettings(@NonNull SqlSessionAdvice sqlSessionAdvice) {
        if (executorType != null) {
            sqlSessionAdvice.setExecutorType(executorType);
        }
        if (isolationLevel != null) {
            sqlSessionAdvice.setIsolationLevel(isolationLevel);
        }
        if (autoCommit) {
            sqlSessionAdvice.setAutoCommit(true);
        }
        if (readOnly) {
            sqlSessionAdvice.setReadOnly(true);
        }
        if (readOnlyRollbackOnClose) {
            sqlSessionAdvice.setReadOnlyRollbackOnClose(true);
        }
        if (timeoutSeconds > 0) {
            sqlSessionAdvice.setTimeoutSeconds(timeoutSeconds);
        }
        return sqlSessionAdvice;
    }

    private SqlSessionFactory resolveSqlSessionFactory() {
        try {
            return activityContext.getBeanRegistry().getBean(SqlSessionFactory.class, sqlSessionFactoryBeanId);
        } catch (NoSuchBeanException e) {
            if (sqlSessionFactoryBeanId != null) {
                throw new IllegalStateException("Cannot resolve SqlSessionFactory with bean id '"
                        + sqlSessionFactoryBeanId + "'", e);
            } else {
                throw new IllegalStateException("No SqlSessionFactory bean found", e);
            }
        } catch (NoUniqueBeanException e) {
            throw new IllegalStateException("No unique SqlSessionFactory bean found; " +
                    "If multiple SqlSessionFactory beans are defined, please specify a sqlSessionFactoryBeanId", e);
        }
    }

}
