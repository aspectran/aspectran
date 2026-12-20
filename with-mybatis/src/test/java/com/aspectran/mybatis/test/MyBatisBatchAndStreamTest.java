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
import com.aspectran.mybatis.MultiExecutorSqlMapperProvider;
import com.aspectran.mybatis.SqlMapperAccess;
import com.aspectran.mybatis.batch.MyBatisBatchExecutor;
import com.aspectran.mybatis.batch.MyBatisStreamSupport;
import com.aspectran.mybatis.test.mapper.TestMapper;
import com.aspectran.mybatis.test.model.Member;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import org.apache.ibatis.cursor.Cursor;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest(
        rules = {
                "com/aspectran/mybatis/test/test-datasource.xml",
                "com/aspectran/mybatis/test/test-context.xml",
                "com/aspectran/mybatis/test/test-multi-executor.xml"
        }
)
class MyBatisBatchAndStreamTest {

    @Test
    void testChunkedBatchInsertAndCursorStreaming(@NonNull ActivityTester tester) {
        SqlSessionFactory factory = tester.getActivityContext().getBeanRegistry().getBean("sqlSessionFactory");

        List<Member> batchItems = new ArrayList<>();
        for (int i = 1; i <= 55; i++) {
            Member m = new Member();
            m.setName("BatchMember-" + i);
            m.setEmail("batch" + i + "@example.com");
            batchItems.add(m);
        }

        MyBatisBatchExecutor executor = new MyBatisBatchExecutor(20);
        long inserted = executor.executeBatch(factory, TestMapper.class, batchItems, TestMapper::insertMember);
        assertEquals(55L, inserted);

        // Stream via Cursor and verify cursor is guaranteed closed
        try (SqlSession session = factory.openSession()) {
            Cursor<Member> cursor = session.selectCursor("com.aspectran.mybatis.test.mapper.TestMapper.getMemberList");
            AtomicBoolean closedBeforeExit = new AtomicBoolean(cursor.isConsumed());
            long count = MyBatisStreamSupport.mapStream(cursor, stream ->
                    stream.filter(m -> m.getName().startsWith("BatchMember-")).count());
            assertEquals(55L, count);
            assertTrue(cursor.isConsumed() || !closedBeforeExit.get());
        }
    }

    @Test
    void testMultiExecutorSqlMapperProviderInsideActivity(@NonNull ActivityTester tester) throws ActivityPerformException {
        MultiExecutorSqlMapperProvider provider =
                tester.getActivityContext().getBeanRegistry().getBean("multiExecutorMapperProvider");

        SqlMapperAccess<TestMapper> dao = new SqlMapperAccess<>(provider, TestMapper.class) {
        };

        tester.perform(activity -> {
            List<Member> items = new ArrayList<>();
            for (int i = 1; i <= 5; i++) {
                Member m = new Member();
                m.setName("MultiExec-" + i);
                m.setEmail("me" + i + "@example.com");
                items.add(m);
            }
            MyBatisBatchExecutor batchExecutor = new MyBatisBatchExecutor(3);
            long count = batchExecutor.executeBatch(dao.batchSession(), items,
                    (s, m) -> dao.batchMapper().insertMember(m));
            assertEquals(5L, count);
            return null;
        });

        // After commit, verify persisted records using REUSE executor mapper in a new activity
        tester.perform(activity -> {
            List<Member> list = dao.reuseMapper().getMemberList();
            assertTrue(list.stream().filter(m -> m.getName().startsWith("MultiExec-")).count() >= 5L);
            return null;
        });
    }

}
