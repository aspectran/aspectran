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

import com.aspectran.core.component.bean.ablility.InitializableBean;
import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;

/**
 * Simple {@link jakarta.persistence.EntityManager} agent that uses a single
 * transaction aspect for all intercepted operations.
 *
 * <p>This implementation is suitable for applications with simple transactional
 * requirements that don't need complex routing between primary and replica
 * sessions.</p>
 *
 * <p>Created: 2025-04-24</p>
 */
public class DefaultEntityManagerAgent extends AbstractEntityManagerProvider implements InitializableBean {

    private final String txAspectId;

    /**
     * Instantiates a new DefaultEntityManagerAgent.
     * @param txAspectId the ID of the aspect that provides the EntityManagerAdvice
     */
    public DefaultEntityManagerAgent(String txAspectId) {
        Assert.notNull(txAspectId, "txAspectId must not be null");
        this.txAspectId = txAspectId;
    }

    /**
     * Returns the ID of the aspect that provides the EntityManagerAdvice.
     * @return the aspect ID
     */
    public String getTxAspectId() {
        return txAspectId;
    }

    @Override
    @NonNull
    public EntityManagerAdvice getEntityManagerAdvice() {
        return resolveEntityManagerAdvice(txAspectId);
    }

    @Override
    public void initialize() {
        registerEntityManagerAdvice(txAspectId, getEntityManagerFactoryBeanId(),
                isReadOnly(), null, null);
        setInitialized(true);
    }

}
