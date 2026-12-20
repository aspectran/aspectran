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
package com.aspectran.mybatis.test;

import com.aspectran.mybatis.SqlSessionProvider;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.mybatis.tx.SqlSessionTransactionTemplate;
import com.aspectran.mybatis.tx.TransactionDefinition;
import com.aspectran.mybatis.tx.TransactionPropagation;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.apache.ibatis.session.ExecutorType;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-datasource.xml",
                "com/aspectran/mybatis/test/test-context.xml",
                "com/aspectran/mybatis/test/test-routing.xml"
        }
)
class SqlSessionTransactionTemplateTest {

    @Test
    void testRequiredAndRequiresNew(@NonNull ActivityTester tester) {
        SqlSessionTransactionTemplate template = new SqlSessionTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        TestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        // Outer transaction throws and rolls back, while REQUIRES_NEW commits independently
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(status -> {
                    assertTrue(status.isNewTransaction());
                    dao.insertMember(createMember("Outer RolledBack", "outer@example.com"));

                    template.executeWithoutResult(TransactionDefinition.requiresNew(), innerStatus -> {
                        assertTrue(innerStatus.isNewTransaction());
                        dao.insertMember(createMember("Inner Committed", "inner@example.com"));
                    });

                    throw new IllegalStateException("Force outer rollback");
                }));

        List<Member> members = template.execute(TransactionDefinition.readOnly(), status -> {
            assertTrue(status.isReadOnly());
            return dao.getMemberList();
        });
        assertTrue(members.stream().anyMatch(m -> "Inner Committed".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "Outer RolledBack".equals(m.getName())));
    }

    @Test
    void testPropagationModesAndRollbackRules(@NonNull ActivityTester tester) {
        SqlSessionTransactionTemplate template = new SqlSessionTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        TestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        // MANDATORY outside transaction throws
        TransactionDefinition mandatoryDef = TransactionDefinition.builder()
                .propagation(TransactionPropagation.MANDATORY)
                .build();
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(mandatoryDef, status -> dao.getMemberList()));

        // SUPPORTS outside transaction runs non-transactionally
        TransactionDefinition supportsDef = TransactionDefinition.builder()
                .propagation(TransactionPropagation.SUPPORTS)
                .build();
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(supportsDef, status -> {
                    assertFalse(status.isNewTransaction());
                    assertTrue(status.isReadOnly());
                    dao.insertMember(createMember("Blocked In Supports", "supports@example.com"));
                }));

        // NEVER inside an active transaction throws
        TransactionDefinition neverDef = TransactionDefinition.builder()
                .propagation(TransactionPropagation.NEVER)
                .build();
        template.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () ->
                        template.executeWithoutResult(neverDef, inner -> {})));

        // setRollbackOnly marks active transaction for rollback without exception
        template.executeWithoutResult(status -> {
            dao.insertMember(createMember("Marked RollbackOnly", "ro@example.com"));
            status.setRollbackOnly();
            assertTrue(status.isRollbackOnly());
        });

        // noRollbackFor preserves commit despite thrown RuntimeException
        TransactionDefinition noRollbackDef = TransactionDefinition.builder()
                .noRollbackFor(IllegalArgumentException.class)
                .build();
        assertThrows(IllegalArgumentException.class, () ->
                template.executeWithoutResult(noRollbackDef, status -> {
                    dao.insertMember(createMember("Committed On Allowed Ex", "norb@example.com"));
                    throw new IllegalArgumentException("Allowed business exception");
                }));

        // rollbackFor rolls back on checked exception
        TransactionDefinition rollbackCheckedDef = TransactionDefinition.builder()
                .rollbackFor(CustomCheckedException.class)
                .build();
        assertThrows(Exception.class, () ->
                template.execute(rollbackCheckedDef, status -> {
                    dao.insertMember(createMember("RolledBack Checked", "checked@example.com"));
                    throw new CustomCheckedException("Checked failure");
                }));

        List<Member> members = template.execute(TransactionDefinition.readOnly(), status -> dao.getMemberList());
        assertFalse(members.stream().anyMatch(m -> "Marked RollbackOnly".equals(m.getName())));
        assertTrue(members.stream().anyMatch(m -> "Committed On Allowed Ex".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "RolledBack Checked".equals(m.getName())));
    }

    @Test
    void testBatchExecutorTypeAndTimeout(@NonNull ActivityTester tester) {
        SqlSessionTransactionTemplate template = new SqlSessionTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        TestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");
        SqlSessionProvider provider = tester.getActivityContext().getBeanRegistry().getBean("singleSqlSession");

        TransactionDefinition batchDef = TransactionDefinition.builder()
                .executorType(ExecutorType.BATCH)
                .timeoutSeconds(5)
                .build();
        template.executeWithoutResult(batchDef, status -> {
            dao.insertMember(createMember("Batch-Tx-1", "b1@example.com"));
            dao.insertMember(createMember("Batch-Tx-2", "b2@example.com"));
            assertEquals(ExecutorType.BATCH, provider.getSqlSessionAdvice().getExecutorType());
            status.flush();
        });

        List<Member> members = template.execute(TransactionDefinition.readOnly(), status -> dao.getMemberList());
        assertTrue(members.stream().anyMatch(m -> "Batch-Tx-1".equals(m.getName())));
        assertTrue(members.stream().anyMatch(m -> "Batch-Tx-2".equals(m.getName())));
    }

    private static Member createMember(String name, String email) {
        Member member = new Member();
        member.setName(name);
        member.setEmail(email);
        return member;
    }

    private static class CustomCheckedException extends Exception {
        CustomCheckedException(String message) {
            super(message);
        }
    }

}
