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
package com.aspectran.jpa.test.routing;

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.core.component.bean.annotation.Autowired;
import com.aspectran.core.component.bean.annotation.Bean;
import com.aspectran.core.component.bean.annotation.Component;
import com.aspectran.core.component.bean.annotation.Hint;
import com.aspectran.core.component.bean.annotation.Qualifier;
import com.aspectran.jpa.querydsl.EntityQuery;
import com.aspectran.jpa.test.common.model.QVet;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test.common",
                "com.aspectran.jpa.test.routing"
        }
)
class JpaHintTest {

    @Test
    void testReadOnlyHint(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            TestHintService hintService = activity.getBean(TestHintService.class);

            List<Vet> initialVets = hintService.getVets();
            assertFalse(initialVets.isEmpty());

            Vet vet = new Vet();
            vet.setFirstName("ReadOnly");
            vet.setLastName("Hint");

            assertThrows(IllegalStateException.class, () -> hintService.addVet(vet));
            assertThrows(IllegalStateException.class, () -> hintService.updateVetLastName(1, "Changed"));

            assertEquals(initialVets.size(), hintService.getVets().size());
            return null;
        });
    }

    @Component
    @Bean
    public static class TestHintService {

        private final EntityManager entityManager;

        private final EntityQuery entityQuery;

        @Autowired
        public TestHintService(@Qualifier("intelligentRoutingEntityManager") EntityManager entityManager,
                               @Qualifier("intelligentRoutingEntityQuery") EntityQuery entityQuery) {
            this.entityManager = entityManager;
            this.entityQuery = entityQuery;
        }

        @Hint(type = "transactional", value = "readOnly: true")
        public List<Vet> getVets() {
            return entityQuery.selectFrom(QVet.vet).fetch();
        }

        @Hint(type = "transactional", value = "readOnly: true")
        public void addVet(@NonNull Vet vet) {
            entityManager.persist(vet);
        }

        @Hint(type = "transactional", value = "readOnly: true")
        public long updateVetLastName(int id, String lastName) {
            QVet qVet = QVet.vet;
            return entityQuery.update(qVet)
                    .set(qVet.lastName, lastName)
                    .where(qVet.id.eq(id))
                    .execute();
        }

    }

}
