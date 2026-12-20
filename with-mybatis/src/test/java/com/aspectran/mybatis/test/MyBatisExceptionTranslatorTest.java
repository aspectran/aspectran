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

import com.aspectran.mybatis.SqlSessionFactoryBean;
import com.aspectran.mybatis.exception.DefaultMyBatisExceptionTranslator;
import com.aspectran.mybatis.exception.MyBatisDataAccessException;
import com.aspectran.mybatis.exception.MyBatisDataIntegrityViolationException;
import com.aspectran.mybatis.exception.MyBatisPessimisticLockingException;
import com.aspectran.mybatis.exception.MyBatisQueryTimeoutException;
import com.aspectran.mybatis.exception.MyBatisSystemException;
import com.aspectran.mybatis.exception.MyBatisTooManyResultsException;
import com.aspectran.mybatis.test.audited.AuditedRecord;
import com.aspectran.mybatis.test.audited.AuditedRecordMapper;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.exceptions.TooManyResultsException;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@AspectranTest
class MyBatisExceptionTranslatorTest {

    @Test
    void testDirectExceptionAndSqlStateTranslation() {
        DefaultMyBatisExceptionTranslator translator = DefaultMyBatisExceptionTranslator.INSTANCE;

        MyBatisDataAccessException tooMany = translator.translateExceptionIfPossible(
                new PersistenceException(new TooManyResultsException("Expected 1, found 2")));
        assertInstanceOf(MyBatisTooManyResultsException.class, tooMany);

        MyBatisDataAccessException integrity = translator.translateExceptionIfPossible(
                new PersistenceException("Constraint", new SQLException("Duplicate key", "23505")));
        assertInstanceOf(MyBatisDataIntegrityViolationException.class, integrity);

        MyBatisDataAccessException deadlock = translator.translateExceptionIfPossible(
                new PersistenceException("Deadlock", new SQLException("Deadlock detected", "40001")));
        assertInstanceOf(MyBatisPessimisticLockingException.class, deadlock);

        MyBatisDataAccessException timeout = translator.translateExceptionIfPossible(
                new PersistenceException("Timeout", new SQLException("Query timed out", "HYT00")));
        assertInstanceOf(MyBatisQueryTimeoutException.class, timeout);

        MyBatisDataAccessException generic = translator.translateExceptionIfPossible(
                new PersistenceException("General failure"));
        assertInstanceOf(MyBatisSystemException.class, generic);
    }

    @Test
    void testLiveDatabaseUniqueConstraintAndTooManyResults(@NonNull ActivityTester tester) throws Exception {
        HikariConfig config = new HikariConfig();
        config.setDriverClassName("org.h2.Driver");
        config.setJdbcUrl("jdbc:h2:mem:mybatis_ex_test;MODE=MariaDB;AUTOCOMMIT=OFF;DB_CLOSE_DELAY=-1");
        config.setUsername("sa");
        config.setPassword("");

        try (HikariDataSource dataSource = new HikariDataSource(config)) {
            try (Connection conn = dataSource.getConnection();
                 Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE TABLE audited_record ("
                        + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                        + "code VARCHAR(50) NOT NULL UNIQUE, "
                        + "title VARCHAR(100) NOT NULL, "
                        + "created_at TIMESTAMP, "
                        + "updated_at TIMESTAMP, "
                        + "created_by VARCHAR(50), "
                        + "updated_by VARCHAR(50))");
                conn.commit();
            }

            SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
            factoryBean.setActivityContext(tester.getActivityContext());
            factoryBean.setDataSource(dataSource);
            factoryBean.setTypeAliasesPackage("com.aspectran.mybatis.test.audited");
            factoryBean.setMapperLocations("classpath:com/aspectran/mybatis/test/mappers/audited-mapper.xml");
            factoryBean.initialize();

            SqlSessionFactory factory = factoryBean.getObject();

            DefaultMyBatisExceptionTranslator translator = DefaultMyBatisExceptionTranslator.INSTANCE;
            try (SqlSession session = factory.openSession(true)) {
                AuditedRecordMapper mapper = session.getMapper(AuditedRecordMapper.class);

                AuditedRecord r1 = new AuditedRecord();
                r1.setCode("DUP-1");
                r1.setTitle("Shared Title");
                mapper.insertRecord(r1);

                AuditedRecord r2 = new AuditedRecord();
                r2.setCode("UNIQUE-2");
                r2.setTitle("Shared Title");
                mapper.insertRecord(r2);

                // Duplicate unique key -> MyBatisDataIntegrityViolationException
                AuditedRecord dup = new AuditedRecord();
                dup.setCode("DUP-1");
                dup.setTitle("Other");
                assertThrows(MyBatisDataIntegrityViolationException.class, () ->
                        translator.execute(() -> {
                            mapper.insertRecord(dup);
                            return null;
                        }));

                // Multiple results for single-row query -> MyBatisTooManyResultsException
                assertThrows(MyBatisTooManyResultsException.class, () ->
                        translator.execute(() -> mapper.findByTitle("Shared Title")));
            }
        }
    }

}
