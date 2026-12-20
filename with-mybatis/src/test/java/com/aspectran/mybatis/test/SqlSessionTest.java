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
import com.aspectran.mybatis.SqlMapperAccess;
import com.aspectran.mybatis.test.dao.TestDao;
import com.aspectran.mybatis.test.mapper.TestMapper;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.apache.ibatis.session.SqlSession;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-datasource.xml",
                "com/aspectran/mybatis/test/test-context.xml"
        }
)
class SqlSessionTest {

    @Test
    void testReadOnlySession(@NonNull ActivityTester tester) throws ActivityPerformException {
        // 1. Initial count
        Integer initialCount = tester.perform(activity -> {
            TestDao intelligentDao = activity.getBean("singleDao");
            return intelligentDao.getMemberList().size();
        });

        // 2. Attempt a write operation in a Read-Only session
        tester.perform(activity -> {
            TestDao readOnlyDao = activity.getBean("readOnlyDao");

            Member member = new Member();
            member.setName("Should Not Persist");
            member.setEmail("fail@example.com");

            try {
                // Calling any method on readOnlyDao triggers the single Read-Only aspect.
                readOnlyDao.insertMember(member);
            } catch (Exception e) {
                System.out.println("Caught exception in Read-Only session: " + e.getMessage());
            }
            return null;
        });

        // 3. Verify that the member count has not increased
        tester.perform(activity -> {
            TestDao intelligentDao = activity.getBean("singleDao");
            assertEquals(initialCount, intelligentDao.getMemberList().size(),
                    "Member count should not have increased after a Read-Only session");
            return null;
        });
    }

    @Test
    void testSingleTransaction(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            TestDao singleDao = activity.getBean("singleDao");

            Member member = new Member();
            member.setName("Jane Doe");
            member.setEmail("jane@example.com");
            int result = singleDao.insertMember(member);
            assertEquals(1, result);

            Member foundMember = singleDao.getMember(member.getId());
            assertNotNull(foundMember);
            assertEquals("Jane Doe", foundMember.getName());

            return null;
        });
    }

    @Test
    void testSerializableTransaction(@NonNull ActivityTester tester) throws ActivityPerformException {
        tester.perform(activity -> {
            TestDao serializableDao = activity.getBean("serializableDao");

            Member member = new Member();
            member.setName("Serializable User");
            member.setEmail("serial@example.com");
            int result = serializableDao.insertMember(member);
            assertEquals(1, result);

            Member foundMember = serializableDao.getMember(member.getId());
            assertNotNull(foundMember);
            assertEquals("Serializable User", foundMember.getName());

            return null;
        });
    }

    @Test
    void testRollbackOnException(@NonNull ActivityTester tester) throws ActivityPerformException {
        // 1. Initial count
        Integer initialCount = tester.perform(activity -> {
            TestDao singleDao = activity.getBean("singleDao");
            return singleDao.getMemberList().size();
        });

        // 2. Attempt to insert both in one transaction (should fail and rollback)
        try {
            tester.perform(activity -> {
                TestDao singleDao = activity.getBean("singleDao");

                Member goodMember = new Member();
                goodMember.setName("Good Member");
                goodMember.setEmail("good@example.com");

                Member badMember = new Member(); // name is null -> triggers DB exception

                // This should throw an exception that bubbles up to CoreActivity
                singleDao.insertMembers(goodMember, badMember);
                return null;
            });
            fail("Should have thrown an ActivityPerformException");
        } catch (ActivityPerformException e) {
            // Expected rollback
        }

        // 3. Verify rollback
        tester.perform(activity -> {
            TestDao singleDao = activity.getBean("singleDao");
            assertEquals(initialCount, singleDao.getMemberList().size());
            return null;
        });
    }

    @Test
    void testDirectSqlSessionMapperAccess(@NonNull ActivityTester tester) throws ActivityPerformException {
        SqlSession singleSqlSession = tester.getActivityContext().getBeanRegistry().getBean("singleSqlSession");

        // Null guard checks
        assertThrows(IllegalArgumentException.class, () -> new SqlMapperAccess<TestMapper>((SqlSession) null) {});
        assertThrows(IllegalArgumentException.class, () -> new SqlMapperAccess<TestMapper>((SqlSession) null, TestMapper.class) {});

        tester.perform(activity -> {
            // 1. XML bean wired directly with SqlSession (no SqlMapperProvider bean)
            TestDao directDao = activity.getBean("directSessionDao");
            assertSame(singleSqlSession, directDao.session());

            Member member = new Member();
            member.setName("Direct Session User");
            member.setEmail("direct@example.com");
            assertEquals(1, directDao.insertMember(member));

            Member found = directDao.getMember(member.getId());
            assertNotNull(found);
            assertEquals("Direct Session User", found.getName());

            // Batch and reuse modes throw UnsupportedOperationException cleanly
            assertThrows(UnsupportedOperationException.class, directDao::batchMapper);
            assertThrows(UnsupportedOperationException.class, directDao::reuseMapper);

            // 2. Explicit mapper class constructor with SqlSession directly
            SqlMapperAccess<TestMapper> explicitAccess = new SqlMapperAccess<>(singleSqlSession, TestMapper.class) {};
            Member foundExplicit = explicitAccess.mapper().getMember(member.getId());
            assertNotNull(foundExplicit);
            assertEquals("Direct Session User", foundExplicit.getName());

            return null;
        });
    }

}
