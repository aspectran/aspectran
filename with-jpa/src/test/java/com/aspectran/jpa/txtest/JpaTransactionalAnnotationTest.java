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

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.test.routing.dao.JpaTestDao;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test",
                "com.aspectran.jpa.txtest"
        }
)
class JpaTransactionalAnnotationTest {

    @Test
    void testCaughtServiceExceptionDoesNotCommitPartialWrites(@NonNull ActivityTester tester)
            throws ActivityPerformException {
        tester.perform(activity -> {
            JpaTransactionalTestService service = activity.getBean(JpaTransactionalTestService.class);
            try {
                service.insertTwoThenFail(
                        vet("JpaPartial1", "Test"),
                        vet("JpaPartial2", "Test"));
            } catch (IllegalStateException expected) {
                // Caught by controller without rethrowing
            }
            return null;
        });

        JpaTransactionalTestService service = tester.getActivityContext().getBeanRegistry()
                .getBean(JpaTransactionalTestService.class);
        List<Vet> vets = service.findAllReadOnly();
        assertFalse(vets.stream().anyMatch(v -> "JpaPartial1".equals(v.getFirstName())));
        assertFalse(vets.stream().anyMatch(v -> "JpaPartial2".equals(v.getFirstName())));
    }

    @Test
    void testPropagationReadOnlyAndRollbackOnlyConvenience(@NonNull ActivityTester tester) {
        JpaTransactionalTestService service = tester.getActivityContext().getBeanRegistry()
                .getBean(JpaTransactionalTestService.class);
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());

        assertThrows(IllegalStateException.class, () ->
                template.executeWithoutResult(status -> {
                    JpaTestDao dao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");
                    dao.insertVet(vet("JpaOuter", "Test"));
                    service.insertRequiresNew(vet("JpaInnerReqNew", "Test"));
                    throw new IllegalStateException("Rollback outer");
                }));

        assertThrows(IllegalStateException.class, () ->
                service.attemptWriteInReadOnly(vet("JpaBlockedRo", "Test")));

        service.insertThenMarkRollbackOnlyViaProvider(vet("JpaProvRb", "Test"));
        service.insertThenMarkRollbackOnlyViaContext(vet("JpaCtxRb", "Test"));

        List<Vet> vets = service.findAllReadOnly();
        assertTrue(vets.stream().anyMatch(v -> "JpaInnerReqNew".equals(v.getFirstName())));
        assertFalse(vets.stream().anyMatch(v -> "JpaOuter".equals(v.getFirstName())));
        assertFalse(vets.stream().anyMatch(v -> "JpaBlockedRo".equals(v.getFirstName())));
        assertFalse(vets.stream().anyMatch(v -> "JpaProvRb".equals(v.getFirstName())));
        assertFalse(vets.stream().anyMatch(v -> "JpaCtxRb".equals(v.getFirstName())));
    }

    private static Vet vet(String firstName, String lastName) {
        Vet vet = new Vet();
        vet.setFirstName(firstName);
        vet.setLastName(lastName);
        return vet;
    }

}
