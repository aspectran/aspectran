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

import com.aspectran.mybatis.DefaultSqlSessionAgent;
import com.aspectran.mybatis.SqlSessionFactoryBean;
import com.aspectran.mybatis.auditing.AuditorAware;
import com.aspectran.mybatis.auditing.AuditingHandler;
import com.aspectran.mybatis.auditing.DateTimeProvider;
import com.aspectran.mybatis.mapper.MapperFactoryBean;
import com.aspectran.mybatis.mapper.MapperScanner;
import com.aspectran.mybatis.test.audited.AuditedRecord;
import com.aspectran.mybatis.test.audited.AuditedRecordMapper;
import com.aspectran.mybatis.tx.SqlSessionTransactionTemplate;
import com.aspectran.mybatis.tx.TransactionDefinition;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest
class SqlSessionFactoryBeanAndMapperTest {

    @Test
    void testZeroXmlBootstrapMapperScannerAndAuditing(@NonNull ActivityTester tester) throws Exception {
        HikariConfig config = new HikariConfig();
        config.setDriverClassName("org.h2.Driver");
        config.setJdbcUrl("jdbc:h2:mem:mybatis_phase2_audit;MODE=MariaDB;AUTOCOMMIT=OFF;DB_CLOSE_DELAY=-1");
        config.setUsername("sa");
        config.setPassword("");

        AtomicReference<String> currentUser = new AtomicReference<>("creator-alice");
        AtomicReference<Instant> currentClock = new AtomicReference<>(Instant.parse("2026-12-20T01:00:00Z"));
        AuditorAware<String> auditorAware = () -> Optional.ofNullable(currentUser.get());
        DateTimeProvider dateTimeProvider = () -> Optional.of(currentClock.get());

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

            // 1. Zero-XML SqlSessionFactoryBean bootstrap using DataSource, mapperLocations, typeAliasesPackage
            SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
            factoryBean.setActivityContext(tester.getActivityContext());
            factoryBean.setDataSource(dataSource);
            factoryBean.setEnvironmentId("audit-env");
            factoryBean.setTypeAliasesPackage("com.aspectran.mybatis.test.audited");
            factoryBean.setMapperLocations("classpath*:com/aspectran/mybatis/test/mappers/**/*.xml");
            factoryBean.setAuditorAware(auditorAware);
            factoryBean.setDateTimeProvider(dateTimeProvider);
            factoryBean.initialize();

            SqlSessionFactory factory = factoryBean.getObject();
            assertNotNull(factory);
            assertTrue(factory.getConfiguration().hasMapper(AuditedRecordMapper.class));
            assertEquals(AuditedRecord.class,
                    factory.getConfiguration().getTypeAliasRegistry().resolveAlias("auditedRecord"));

            // 2. Test MapperFactoryBean directly with a custom SqlSessionAgent
            DefaultSqlSessionAgent agent = new DefaultSqlSessionAgent("auditTxAspect") {
                @Override
                public SqlSessionFactory getSqlSessionFactory() {
                    return factory;
                }
            };
            agent.setActivityContext(tester.getActivityContext());

            // Register factory and agent via programmatic MapperFactoryBean & MapperScanner check
            MapperFactoryBean<AuditedRecordMapper> mfb = new MapperFactoryBean<>(AuditedRecordMapper.class);
            mfb.setSqlSessionProvider(agent);
            mfb.initialize();
            AuditedRecordMapper directProxy = mfb.getObject();
            assertNotNull(directProxy);

            // 3. Test MapperScanner scanning @Mapper interfaces
            MapperScanner scanner = new MapperScanner();
            scanner.setActivityContext(tester.getActivityContext());
            scanner.setSqlSessionProvider(agent);
            scanner.setBasePackages("com.aspectran.mybatis.test.audited");
            scanner.initialize();
            assertEquals(1, scanner.getMapperCount());
            assertTrue(scanner.hasMapper(AuditedRecordMapper.class));
            AuditedRecordMapper scannedMapper = scanner.getMapper(AuditedRecordMapper.class);
            assertNotNull(scannedMapper);

            // Verify Auditing on direct SqlSession operations (INSERT and @Param UPDATE)
            AuditedRecord record = new AuditedRecord();
            record.setCode("C-100");
            record.setTitle("Initial Title");

            try (SqlSession session = factory.openSession(true)) {
                AuditedRecordMapper mapper = session.getMapper(AuditedRecordMapper.class);
                mapper.insertRecord(record);
                assertNotNull(record.getId());
                assertEquals(currentClock.get(), record.getCreatedAt());
                assertEquals("creator-alice", record.getCreatedBy());
                assertEquals("creator-alice", record.getUpdatedBy());

                // Advance clock & switch user for UPDATE
                currentUser.set("editor-bob");
                currentClock.set(currentClock.get().plus(2, ChronoUnit.HOURS));
                record.setTitle("Updated Title");
                assertEquals(1, mapper.updateRecord(record));

                AuditedRecord reloaded = mapper.findById(record.getId());
                assertNotNull(reloaded);
                assertEquals("Updated Title", reloaded.getTitle());
                assertEquals("creator-alice", reloaded.getCreatedBy());
                assertEquals("editor-bob", reloaded.getUpdatedBy());
                assertEquals(Instant.parse("2026-12-20T01:00:00Z"), reloaded.getCreatedAt());
            }
        }
    }

    @Test
    void testAuditingHandlerModifyOnCreationFalse() {
        AuditingHandler handler = new AuditingHandler();
        handler.setModifyOnCreation(false);
        handler.setAuditorAware(() -> Optional.of("system-batch"));

        AuditedRecord record = new AuditedRecord();
        handler.markCreated(record);

        assertNotNull(record.getCreatedAt());
        assertEquals("system-batch", record.getCreatedBy());
        assertEquals(null, record.getUpdatedAt());
        assertEquals(null, record.getUpdatedBy());

        handler.markModified(record);
        assertNotNull(record.getUpdatedAt());
        assertEquals("system-batch", record.getUpdatedBy());
    }

}
