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

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.mybatis.tx.MyBatisTransactionalInterceptor;
import com.aspectran.mybatis.tx.SqlSessionTransactionTemplate;
import com.aspectran.mybatis.tx.TransactionContext;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-datasource.xml",
                "com/aspectran/mybatis/txtest/custom-aspect-context.xml"
        },
        basePackages = "com.aspectran.mybatis.txtest"
)
class CustomAspectTransactionalTest {

    @Test
    void testTransactionalAndTemplateWithCustomAspect(@NonNull ActivityTester tester)
            throws ActivityPerformException {
        assertTrue(TransactionContext.hasAdviceFactory(tester.getActivityContext(), "singleTxAspect"));
        assertTrue(TransactionContext.hasAdviceFactory(tester.getActivityContext(), "customOnlyTxAspect"));
        assertTrue(tester.getActivityContext().getBeanMethodInterceptors().stream()
                .anyMatch(MyBatisTransactionalInterceptor.class::isInstance));

        tester.perform(activity -> {
            TransactionalTestService service = activity.getBean(TransactionalTestService.class);
            try {
                service.insertTwoThenFail(
                        member("CustomPartial1", "cp1@example.com"),
                        member("CustomPartial2", "cp2@example.com"));
            } catch (IllegalStateException expected) {
                // Caught by controller without rethrowing
            }
            return null;
        });

        TransactionalTestService service = tester.getActivityContext().getBeanRegistry()
                .getBean(TransactionalTestService.class);

        SqlSessionTransactionTemplate template = new SqlSessionTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(status -> {
                    TestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");
                    dao.insertMember(member("CustomOuterTx", "co@example.com"));
                    service.insertRequiresNew(member("CustomInnerReqNew", "cirn@example.com"));
                    throw new IllegalStateException("Rollback outer");
                }));

        // Activity-level custom aspect rollback-only via TransactionContext
        tester.perform(activity -> {
            TestDao dao = activity.getBean("singleDao");
            dao.insertMember(member("CustomActivityRb", "carb@example.com"));
            assertTrue(TransactionContext.isTransactionActive(activity));
            TransactionContext.setRollbackOnly(tester.getActivityContext());
            assertTrue(TransactionContext.isRollbackOnly(activity));
            return null;
        });

        List<Member> members = service.findAllReadOnly();
        assertFalse(members.stream().anyMatch(m -> "CustomPartial1".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "CustomPartial2".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "CustomOuterTx".equals(m.getName())));
        assertTrue(members.stream().anyMatch(m -> "CustomInnerReqNew".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "CustomActivityRb".equals(m.getName())));
    }

    private static Member member(String name, String email) {
        Member m = new Member();
        m.setName(name);
        m.setEmail(email);
        return m;
    }

}
