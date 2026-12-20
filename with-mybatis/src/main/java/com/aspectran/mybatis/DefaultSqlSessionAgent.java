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

import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.utils.Assert;
import org.apache.ibatis.session.SqlSession;

/**
 * Simple {@link SqlSession} agent that uses a single transaction aspect for
 * all intercepted operations.
 *
 * <p>This implementation is suitable for applications with simple transactional
 * requirements that don't need complex routing between read-write and read-only
 * sessions.</p>
 *
 * <p>Created: 2025. 4. 23.</p>
 */
public class DefaultSqlSessionAgent extends AbstractSqlSessionProvider implements InitializableBean {

    private final String txAspectId;

    /**
     * Instantiates a new DefaultSqlSessionAgent.
     * @param txAspectId the ID of the aspect that provides the SqlSessionAdvice
     */
    public DefaultSqlSessionAgent(String txAspectId) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        this.txAspectId = txAspectId;
    }

    /**
     * Returns the ID of the aspect that provides the SqlSessionAdvice.
     * @return the aspect ID
     */
    public String getTxAspectId() {
        return txAspectId;
    }

    /**
     * Retrieves the {@link SqlSessionAdvice} from the current activity context
     * using the registered {@code txAspectId}.
     * @return the SqlSessionAdvice found in the current activity
     */
    @Override
    public SqlSessionAdvice getSqlSessionAdvice() {
        return resolveSqlSessionAdvice(txAspectId);
    }

    /**
     * Initializes the provider. If the aspect specified by {@code txAspectId}
     * is not already registered in the aspect rule registry, this method
     * automatically creates and registers a new {@link SqlSessionAdvice} aspect
     * using the current configuration.
     */
    @Override
    public void initialize() {
        registerSqlSessionAdvice(txAspectId, getSqlSessionFactoryBeanId(),
                isReadOnly(), null, null);
        setInitialized(true);
    }

}
