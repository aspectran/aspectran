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

import com.aspectran.core.activity.ActivityPerformException;
import com.aspectran.mybatis.SqlSessionProvider;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-datasource.xml",
                "com/aspectran/mybatis/test/test-routing.xml"
        }
)
class SqlSessionRoutingTest {

    @Test
    void testIntelligentRouting(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            TestDao intelligentDao = activity.getBean("intelligentDao");

            // 1. Insert a member (Triggers intelligentTxAspect - Writable)
            Member member = new Member();
            member.setName("Intelligent User");
            member.setEmail("intel@example.com");
            int result = intelligentDao.insertMember(member);
            assertEquals(1, result);
            assertNotNull(member.getId());

            // 2. Get the member (Triggers intelligentReadOnlyTxAspect - ReadOnly)
            // It reuses the open writable session (Intelligent Routing).
            // Therefore, the uncommitted record should be visible.
            Member foundMember = intelligentDao.getMember(member.getId());
            System.out.println("Found member in Intelligent session (reused): " + (foundMember != null));
            assertNotNull(foundMember, "Record should be visible as it reuses the same transaction session");
            assertEquals("Intelligent User", foundMember.getName());

            return null;
        });
    }

    @Test
    void testPhysicalReplicaIsolationAndReadBeforeWrite(@NonNull ActivityTester tester) throws ActivityPerformException {
        SqlSessionFactory primaryEmf = tester.getActivityContext().getBeanRegistry().getBean("sqlSessionFactory");
        SqlSessionFactory replicaEmf = tester.getActivityContext().getBeanRegistry().getBean("replicaSqlSessionFactory");

        // Seed replica DB directly so only replica contains "Replica-Only User"
        try (SqlSession session = replicaEmf.openSession(true)) {
            session.insert("com.aspectran.mybatis.test.mapper.TestMapper.insertMember",
                    createMember("Replica-Only User", "replica-only@example.com"));
        }

        // 1. Pure read activity hits replicaSqlSessionFactory
        tester.perform(activity -> {
            TestDao splitDao = activity.getBean("splitDao");
            SqlSessionProvider provider = activity.getBean("splitRoutingSqlSession");

            List<Member> members = splitDao.getMemberList();
            assertSame(replicaEmf, provider.getSqlSessionAdvice().getSqlSessionFactory());
            assertTrue(provider.getSqlSessionAdvice().isReadOnly());
            assertTrue(members.stream().anyMatch(m -> "Replica-Only User".equals(m.getName())));
            return null;
        });

        // 2. Read-before-Write in a single activity:
        //    First read opens replica; subsequent write switches to primary (NOT failing on read-only replica);
        //    subsequent read in the same activity reuses primary (read-your-own-writes).
        tester.perform(activity -> {
            TestDao splitDao = activity.getBean("splitDao");
            SqlSessionProvider provider = activity.getBean("splitRoutingSqlSession");

            // Read first -> Replica
            List<Member> replicaMembers = splitDao.getMemberList();
            assertFalse(replicaMembers.stream().anyMatch(m -> "Primary-Written User".equals(m.getName())));
            assertSame(replicaEmf, provider.getSqlSessionAdvice().getSqlSessionFactory());

            // Write second -> Primary
            Member newMember = createMember("Primary-Written User", "primary@example.com");
            assertEquals(1, splitDao.insertMember(newMember));
            assertSame(primaryEmf, provider.getSqlSessionAdvice().getSqlSessionFactory());
            assertFalse(provider.getSqlSessionAdvice().isReadOnly());

            // Read third -> Primary (uncommitted insert is visible)
            Member found = splitDao.getMember(newMember.getId());
            assertNotNull(found);
            assertEquals("Primary-Written User", found.getName());
            assertSame(primaryEmf, provider.getSqlSessionAdvice().getSqlSessionFactory());
            return null;
        });
    }

    private static Member createMember(String name, String email) {
        Member member = new Member();
        member.setName(name);
        member.setEmail(email);
        return member;
    }

}
