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

import com.aspectran.mybatis.SqlSessionAdvice;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = "com/aspectran/mybatis/test/test-datasource.xml"
)
class SqlSessionAdviceTest {

    @Test
    void testRollbackOnlyTriggersRollbackOnCommit(@NonNull ActivityTester tester) {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("sqlSessionFactory");

        int beforeCount;
        try (SqlSession session = factory.openSession()) {
            beforeCount = session.selectList("com.aspectran.mybatis.test.mapper.TestMapper.getMemberList").size();
        }

        SqlSessionAdvice advice = new SqlSessionAdvice(factory);
        Member member = new Member();
        member.setName("RollbackOnly User");
        member.setEmail("rollback-only@example.com");

        advice.getSqlSession().insert("com.aspectran.mybatis.test.mapper.TestMapper.insertMember", member);
        advice.setRollbackOnly();
        assertTrue(advice.isRollbackOnly());
        advice.commit();
        assertFalse(advice.isRollbackOnly());
        advice.close();
        assertFalse(advice.isOpen());

        try (SqlSession session = factory.openSession()) {
            int afterCount = session.selectList("com.aspectran.mybatis.test.mapper.TestMapper.getMemberList").size();
            assertEquals(beforeCount, afterCount);
        }
    }

    @Test
    void testTimeoutExpiredThrowsAndRollsBack(@NonNull ActivityTester tester) throws InterruptedException {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("sqlSessionFactory");

        SqlSessionAdvice advice = new SqlSessionAdvice(factory);
        advice.setTimeoutSeconds(1);
        assertEquals(1, advice.getTimeoutSeconds());

        Member member = new Member();
        member.setName("Timeout User");
        member.setEmail("timeout@example.com");
        advice.getSqlSession().insert("com.aspectran.mybatis.test.mapper.TestMapper.insertMember", member);

        Thread.sleep(1150L);
        assertThrows(IllegalStateException.class, advice::commit);
        advice.close();
    }

    @Test
    void testLazySupplierResolvesFactoryOnDemand(@NonNull ActivityTester tester) {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("sqlSessionFactory");
        SqlSessionAdvice advice = new SqlSessionAdvice(() -> factory);
        assertFalse(advice.isOpen());
        assertTrue(advice.getSqlSession() != null);
        assertTrue(advice.isOpen());
        advice.close();
        assertFalse(advice.isOpen());
    }

}
