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
import com.aspectran.mybatis.tx.SqlSessionTransactionTemplate;
import com.aspectran.mybatis.txtest.TransactionalTestService.AllowedBusinessException;
import com.aspectran.mybatis.txtest.TransactionalTestService.CheckedFailure;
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
                "com/aspectran/mybatis/test/test-context.xml",
                "com/aspectran/mybatis/test/test-routing.xml"
        },
        basePackages = "com.aspectran.mybatis.txtest"
)
class TransactionalAnnotationTest {

    @Test
    void testCaughtServiceExceptionDoesNotCommitPartialDmlInsideActivity(@NonNull ActivityTester tester)
            throws ActivityPerformException {
        tester.perform(activity -> {
            TransactionalTestService service = activity.getBean(TransactionalTestService.class);
            try {
                service.insertTwoThenFail(
                        member("TxPartial1", "partial1@example.com"),
                        member("TxPartial2", "partial2@example.com"));
            } catch (IllegalStateException expected) {
                // Caught by controller without rethrowing
            }
            return null;
        });

        TransactionalTestService service = tester.getActivityContext().getBeanRegistry()
                .getBean(TransactionalTestService.class);
        List<Member> members = service.findAllReadOnly();
        assertFalse(members.stream().anyMatch(m -> "TxPartial1".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "TxPartial2".equals(m.getName())));
    }

    @Test
    void testTransactionalPropagationRollbackRulesAndConvenienceApis(@NonNull ActivityTester tester) {
        TransactionalTestService service = tester.getActivityContext().getBeanRegistry()
                .getBean(TransactionalTestService.class);

        SqlSessionTransactionTemplate template = new SqlSessionTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());
        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(status -> {
                    TestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");
                    dao.insertMember(member("OuterTx", "outer-tx@example.com"));
                    service.insertRequiresNew(member("InnerReqNew", "inner-rn@example.com"));
                    throw new IllegalStateException("Rollback outer");
                }));

        assertThrows(IllegalStateException.class, () ->
                service.attemptWriteInReadOnly(member("BlockedReadOnly", "ro-block@example.com")));

        assertThrows(CheckedFailure.class, () ->
                service.insertThenThrowChecked(member("CheckedRb", "checked-rb@example.com")));

        assertThrows(AllowedBusinessException.class, () ->
                service.insertThenThrowNoRollback(member("AllowedCommit", "allowed@example.com")));

        service.insertThenMarkRollbackOnlyViaProvider(member("ProviderRb", "prov-rb@example.com"));
        service.insertThenMarkRollbackOnlyViaContext(member("ContextRb", "ctx-rb@example.com"));

        List<Member> members = service.findAllReadOnly();
        assertTrue(members.stream().anyMatch(m -> "InnerReqNew".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "OuterTx".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "BlockedReadOnly".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "CheckedRb".equals(m.getName())));
        assertTrue(members.stream().anyMatch(m -> "AllowedCommit".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "ProviderRb".equals(m.getName())));
        assertFalse(members.stream().anyMatch(m -> "ContextRb".equals(m.getName())));
    }

    private static Member member(String name, String email) {
        Member m = new Member();
        m.setName(name);
        m.setEmail(email);
        return m;
    }

}
