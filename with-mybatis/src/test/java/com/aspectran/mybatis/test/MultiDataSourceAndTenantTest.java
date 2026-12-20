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
import com.aspectran.mybatis.routing.MultiDataSourceSqlSessionAgent;
import com.aspectran.mybatis.routing.TenantContext;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.mybatis.test.service.TenantMemberService;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-multi-ds.xml"
        }
)
class MultiDataSourceAndTenantTest {

    @Test
    void testTenantContextRoutingAndLenientFallback(@NonNull ActivityTester tester) throws ActivityPerformException {
        SqlSessionFactory defaultFactory = tester.getActivityContext().getBeanRegistry().getBean("multiDefaultSqlSessionFactory");
        SqlSessionFactory tenantAFactory = tester.getActivityContext().getBeanRegistry().getBean("tenantASqlSessionFactory");
        SqlSessionFactory tenantBFactory = tester.getActivityContext().getBeanRegistry().getBean("tenantBSqlSessionFactory");
        MultiDataSourceSqlSessionAgent agent = tester.getActivityContext().getBeanRegistry().getBean("multiTenantSqlSession");

        // 1. Null tenant falls back to defaultSqlSessionFactory
        TenantContext.clear();
        tester.perform(activity -> {
            TenantMemberService service = activity.getBean("tenantMemberService");
            service.insertUsingContext("Default Tenant User", "default@example.com");
            assertSame(defaultFactory, agent.getSqlSessionAdvice().getSqlSessionFactory());
            return null;
        });

        // 2. TenantA via TenantContext
        TenantContext.runWithTenant("tenantA", () -> {
            try {
                tester.perform(activity -> {
                    TenantMemberService service = activity.getBean("tenantMemberService");
                    service.insertUsingContext("Tenant A User", "a@example.com");
                    assertSame(tenantAFactory, agent.getSqlSessionAdvice().getSqlSessionFactory());
                    return null;
                });
            } catch (ActivityPerformException e) {
                throw new RuntimeException(e);
            }
        });

        // 3. TenantB via @Hint(type = "transactional", value = "target: tenantB")
        tester.perform(activity -> {
            TenantMemberService service = activity.getBean("tenantMemberService");
            service.insertToTenantBByHint("Tenant B User", "b@example.com");
            assertSame(tenantBFactory, agent.getSqlSessionAdvice().getSqlSessionFactory());
            return null;
        });

        // 4. TenantA via @Hint(type = "routing", value = "key: tenantA")
        tester.perform(activity -> {
            TenantMemberService service = activity.getBean("tenantMemberService");
            List<Member> members = service.listFromTenantAByRoutingHint();
            assertEquals(1, members.size());
            assertEquals("Tenant A User", members.get(0).getName());
            return null;
        });

        // 5. Verify data isolation across default, tenantA, and tenantB
        TenantContext.runWithTenant("tenantB", () -> {
            try {
                tester.perform(activity -> {
                    TenantMemberService service = activity.getBean("tenantMemberService");
                    List<Member> members = service.listUsingContext();
                    assertEquals(1, members.size());
                    assertEquals("Tenant B User", members.get(0).getName());
                    return null;
                });
            } catch (ActivityPerformException e) {
                throw new RuntimeException(e);
            }
        });

        // 6. Strict multi-datasource rejects unmapped routing keys
        TenantContext.setCurrentTenant("unknown-tenant");
        try {
            ActivityPerformException ex = assertThrows(ActivityPerformException.class, () ->
                    tester.perform(activity -> {
                        TestDao strictDao = activity.getBean("strictMultiTenantDao");
                        return strictDao.getMemberList();
                    })
            );
            Throwable cause = ex;
            while (cause.getCause() != null && !(cause instanceof IllegalStateException)) {
                cause = cause.getCause();
            }
            assertTrue(cause instanceof IllegalStateException, "Expected IllegalStateException cause, got: " + ex);
            assertTrue(cause.getMessage().contains("unknown-tenant"));
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void testReplicaPoolRoundRobinAndFailover(@NonNull ActivityTester tester) throws ActivityPerformException {
        SqlSessionFactory primaryFactory = tester.getActivityContext().getBeanRegistry().getBean("poolPrimarySqlSessionFactory");
        SqlSessionFactory replica1Factory = tester.getActivityContext().getBeanRegistry().getBean("poolReplica1SqlSessionFactory");
        SqlSessionFactory replica2Factory = tester.getActivityContext().getBeanRegistry().getBean("poolReplica2SqlSessionFactory");
        HikariDataSource replica1Ds = tester.getActivityContext().getBeanRegistry().getBean("poolReplica1Ds");
        HikariDataSource replica2Ds = tester.getActivityContext().getBeanRegistry().getBean("poolReplica2Ds");
        SqlSessionProvider poolProvider = tester.getActivityContext().getBeanRegistry().getBean("poolRoutingSqlSession");

        seedMember(replica1Factory, "Pool Replica 1", "r1@example.com");
        seedMember(replica2Factory, "Pool Replica 2", "r2@example.com");
        seedMember(primaryFactory, "Pool Primary", "p@example.com");

        // 1. Round-robin across replica1 and replica2
        Set<SqlSessionFactory> seenFactories = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            tester.perform(activity -> {
                TestDao poolDao = activity.getBean("poolDao");
                List<Member> members = poolDao.getMemberList();
                assertEquals(1, members.size());
                seenFactories.add(poolProvider.getSqlSessionAdvice().getSqlSessionFactory());
                return null;
            });
        }
        assertEquals(2, seenFactories.size());
        assertTrue(seenFactories.contains(replica1Factory));
        assertTrue(seenFactories.contains(replica2Factory));

        // 2. Close replica1 -> automatically fails over to replica2
        replica1Ds.close();
        for (int i = 0; i < 3; i++) {
            tester.perform(activity -> {
                TestDao poolDao = activity.getBean("poolDao");
                List<Member> members = poolDao.getMemberList();
                assertEquals(1, members.size());
                assertEquals("Pool Replica 2", members.get(0).getName());
                assertSame(replica2Factory, poolProvider.getSqlSessionAdvice().getSqlSessionFactory());
                return null;
            });
        }

        // 3. Close replica2 -> falls back to primary
        replica2Ds.close();
        tester.perform(activity -> {
            TestDao poolDao = activity.getBean("poolDao");
            List<Member> members = poolDao.getMemberList();
            assertNotNull(members);
            assertEquals(1, members.size());
            assertEquals("Pool Primary", members.get(0).getName());
            assertSame(primaryFactory, poolProvider.getSqlSessionAdvice().getSqlSessionFactory());
            return null;
        });
    }

    private void seedMember(@NonNull SqlSessionFactory factory, String name, String email) {
        try (SqlSession session = factory.openSession(true)) {
            Member member = new Member();
            member.setName(name);
            member.setEmail(email);
            session.insert("com.aspectran.mybatis.test.mapper.TestMapper.insertMember", member);
        }
    }

}
