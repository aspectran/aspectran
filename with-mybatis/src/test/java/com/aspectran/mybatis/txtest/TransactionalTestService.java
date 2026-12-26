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
package com.aspectran.mybatis.txtest;

import com.aspectran.core.component.bean.annotation.Autowired;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.Qualifier;
import com.aspectran.mybatis.SqlSessionProvider;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.mybatis.tx.TransactionContext;
import com.aspectran.mybatis.tx.TransactionPropagation;
import com.aspectran.mybatis.tx.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Component
public class TransactionalTestService {

    private final TestDao dao;
    private final SqlSessionProvider sqlSessionProvider;

    @Autowired
    public TransactionalTestService(@Qualifier("singleDao") TestDao dao,
                                    @Qualifier("singleSqlSession") SqlSessionProvider sqlSessionProvider) {
        this.dao = dao;
        this.sqlSessionProvider = sqlSessionProvider;
    }

    @Transactional
    public void insertTwoThenFail(Member first, Member second) {
        dao.insertMember(first);
        dao.insertMember(second);
        throw new IllegalStateException("Simulated failure after multiple inserts");
    }

    @Transactional(propagation = TransactionPropagation.REQUIRES_NEW)
    public void insertRequiresNew(Member member) {
        dao.insertMember(member);
    }

    @Transactional(readOnly = true)
    public List<Member> findAllReadOnly() {
        return dao.getMemberList();
    }

    @Transactional(readOnly = true)
    public void attemptWriteInReadOnly(Member member) {
        dao.insertMember(member);
    }

    @Transactional(rollbackFor = CheckedFailure.class)
    public void insertThenThrowChecked(Member member) throws CheckedFailure {
        dao.insertMember(member);
        throw new CheckedFailure("Checked rollback");
    }

    @Transactional(noRollbackFor = AllowedBusinessException.class)
    public void insertThenThrowNoRollback(Member member) {
        dao.insertMember(member);
        throw new AllowedBusinessException("Keep committed");
    }

    @Transactional
    public void insertThenMarkRollbackOnlyViaProvider(Member member) {
        dao.insertMember(member);
        sqlSessionProvider.setRollbackOnly();
        assertTrue(sqlSessionProvider.isRollbackOnly());
    }

    @Transactional
    public void insertThenMarkRollbackOnlyViaContext(Member member) {
        dao.insertMember(member);
        assertTrue(TransactionContext.setRollbackOnly());
        assertTrue(TransactionContext.isRollbackOnly());
    }

    public static class CheckedFailure extends Exception {
        public CheckedFailure(String message) {
            super(message);
        }
    }

    public static class AllowedBusinessException extends RuntimeException {
        public AllowedBusinessException(String message) {
            super(message);
        }
    }

}
