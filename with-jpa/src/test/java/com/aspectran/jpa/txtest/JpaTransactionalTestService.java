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
package com.aspectran.jpa.txtest;

import com.aspectran.core.component.bean.annotation.Autowired;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.Qualifier;
import com.aspectran.jpa.EntityManagerProvider;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.test.routing.dao.JpaTestDao;
import com.aspectran.jpa.tx.TransactionContext;
import com.aspectran.jpa.tx.TransactionPropagation;
import com.aspectran.jpa.tx.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Component
public class JpaTransactionalTestService {

    private final JpaTestDao dao;
    private final EntityManagerProvider provider;

    @Autowired
    public JpaTransactionalTestService(@Qualifier("singleDao") JpaTestDao dao,
                                       @Qualifier("singleEntityManager") EntityManagerProvider provider) {
        this.dao = dao;
        this.provider = provider;
    }

    @Transactional
    public void insertTwoThenFail(Vet first, Vet second) {
        dao.insertVet(first);
        dao.insertVet(second);
        throw new IllegalStateException("Failure after multiple inserts");
    }

    @Transactional(propagation = TransactionPropagation.REQUIRES_NEW)
    public void insertRequiresNew(Vet vet) {
        dao.insertVet(vet);
    }

    @Transactional(readOnly = true)
    public List<Vet> findAllReadOnly() {
        return dao.getVetList();
    }

    @Transactional(readOnly = true)
    public void attemptWriteInReadOnly(Vet vet) {
        dao.insertVet(vet);
    }

    @Transactional
    public void insertThenMarkRollbackOnlyViaProvider(Vet vet) {
        dao.insertVet(vet);
        provider.setRollbackOnly();
        assertTrue(provider.isRollbackOnly());
    }

    @Transactional
    public void insertThenMarkRollbackOnlyViaContext(Vet vet) {
        dao.insertVet(vet);
        assertTrue(TransactionContext.setRollbackOnly());
        assertTrue(TransactionContext.isRollbackOnly());
    }

}
