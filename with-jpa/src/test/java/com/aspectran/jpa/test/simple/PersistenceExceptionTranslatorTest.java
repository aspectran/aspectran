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
package com.aspectran.jpa.test.simple;

import com.aspectran.jpa.EntityManagerFactoryBean;
import com.aspectran.jpa.exception.DefaultPersistenceExceptionTranslator;
import com.aspectran.jpa.exception.JpaDataIntegrityViolationException;
import com.aspectran.jpa.exception.JpaEntityNotFoundException;
import com.aspectran.jpa.exception.JpaNonUniqueResultException;
import com.aspectran.jpa.exception.JpaOptimisticLockingException;
import com.aspectran.jpa.exception.JpaPessimisticLockingException;
import com.aspectran.jpa.exception.JpaQueryTimeoutException;
import com.aspectran.jpa.exception.JpaSystemException;
import com.aspectran.jpa.test.common.model.Vet;
import com.aspectran.jpa.test.routing.dao.JpaTestDao;
import com.aspectran.jpa.tx.JpaTransactionTemplate;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.Id;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.NoResultException;
import jakarta.persistence.NonUniqueResultException;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.PessimisticLockException;
import jakarta.persistence.QueryTimeoutException;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Version;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.exceptions.IntegrityChecker;
import org.eclipse.persistence.exceptions.IntegrityException;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@AspectranTest(
        rules = "com/aspectran/jpa/test/routing/routing-test-context.xml",
        profiles = {"h2", "hibernate"},
        basePackages = {
                "com.aspectran.jpa.test.common",
                "com.aspectran.jpa.test.routing"
        }
)
class PersistenceExceptionTranslatorTest {

    @Test
    void testStandardAndSqlStateExceptionTranslation() {
        DefaultPersistenceExceptionTranslator translator = DefaultPersistenceExceptionTranslator.INSTANCE;

        assertInstanceOf(JpaOptimisticLockingException.class,
                translator.translateExceptionIfPossible(new OptimisticLockException("opt")));
        assertInstanceOf(JpaPessimisticLockingException.class,
                translator.translateExceptionIfPossible(new PessimisticLockException("pess")));
        assertInstanceOf(JpaPessimisticLockingException.class,
                translator.translateExceptionIfPossible(new LockTimeoutException("lock")));
        assertInstanceOf(JpaDataIntegrityViolationException.class,
                translator.translateExceptionIfPossible(new EntityExistsException("exists")));
        assertInstanceOf(JpaEntityNotFoundException.class,
                translator.translateExceptionIfPossible(new EntityNotFoundException("not found")));
        assertInstanceOf(JpaEntityNotFoundException.class,
                translator.translateExceptionIfPossible(new NoResultException("no result")));
        assertInstanceOf(JpaNonUniqueResultException.class,
                translator.translateExceptionIfPossible(new NonUniqueResultException("non unique")));
        assertInstanceOf(JpaQueryTimeoutException.class,
                translator.translateExceptionIfPossible(new QueryTimeoutException("timeout")));
        assertInstanceOf(JpaSystemException.class,
                translator.translateExceptionIfPossible(new PersistenceException("generic")));

        // SQLState wrapped in PersistenceException
        PersistenceException sqlConstraint = new PersistenceException(
                new SQLException("Duplicate", "23505"));
        assertInstanceOf(JpaDataIntegrityViolationException.class,
                translator.translateExceptionIfPossible(sqlConstraint));

        PersistenceException sqlDeadlock = new PersistenceException(
                new SQLException("Deadlock", "40001"));
        assertInstanceOf(JpaPessimisticLockingException.class,
                translator.translateExceptionIfPossible(sqlDeadlock));

        PersistenceException sqlTimeout = new PersistenceException(
                new SQLException("Timeout", "57014"));
        assertInstanceOf(JpaQueryTimeoutException.class,
                translator.translateExceptionIfPossible(sqlTimeout));

        // EclipseLink provider exceptions
        assertInstanceOf(JpaOptimisticLockingException.class,
                translator.translateExceptionIfPossible(
                        new RollbackException(org.eclipse.persistence.exceptions.OptimisticLockException
                                .batchStatementExecutionFailure())));
        assertInstanceOf(JpaPessimisticLockingException.class,
                translator.translateExceptionIfPossible(
                        new PersistenceException(ConcurrencyException.signalAttemptedBeforeWait())));
        assertInstanceOf(JpaDataIntegrityViolationException.class,
                translator.translateExceptionIfPossible(
                        new PersistenceException(new IntegrityException(new IntegrityChecker()))));

        // Non-persistence runtime exception returns null
        assertNull(translator.translateExceptionIfPossible(new IllegalArgumentException("unrelated")));
    }

    @Test
    void testRealHibernateOptimisticLockAndUniqueConstraintTranslation(@NonNull ActivityTester tester) throws Exception {
        // 1. Verify JpaTransactionTemplate translates commit-time SQL integrity violations
        JpaTransactionTemplate template = new JpaTransactionTemplate();
        template.setActivityContext(tester.getActivityContext());
        template.setExceptionTranslator(DefaultPersistenceExceptionTranslator.INSTANCE);
        JpaTestDao singleDao = tester.getActivityContext().getBeanRegistry().getBean("singleDao");

        assertThrows(JpaDataIntegrityViolationException.class, () ->
                template.executeWithoutResult(status -> {
                    Vet invalid = new Vet();
                    invalid.setFirstName("TooLongName".repeat(10));
                    invalid.setLastName("TooLongLastName".repeat(10));
                    singleDao.insertVet(invalid);
                }));

        // 2. Verify unique constraint and @Version optimistic locking translation
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:exception_translator_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean("translator-test-pu");
        factoryBean.setActivityContext(tester.getActivityContext());
        factoryBean.setProviderClass(HibernatePersistenceProvider.class);
        factoryBean.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        factoryBean.setNonJtaDataSource(dataSource);
        factoryBean.setManagedClasses(VersionedItem.class);
        factoryBean.setPackagesToScan();
        factoryBean.setProperty(AvailableSettings.JTA_PLATFORM, NoJtaPlatform.INSTANCE);
        factoryBean.setProperty(AvailableSettings.HBM2DDL_AUTO, Action.ACTION_CREATE_THEN_DROP);
        factoryBean.initialize();

        try {
            EntityManagerFactory emf = factoryBean.getObject();

            // Insert initial item
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                VersionedItem item = new VersionedItem();
                item.setId(1L);
                item.setCode("UNIQUE-01");
                em.persist(item);
                em.getTransaction().commit();
            }

            // Duplicate unique code -> translated to JpaDataIntegrityViolationException
            try (EntityManager em = emf.createEntityManager()) {
                assertThrows(JpaDataIntegrityViolationException.class, () ->
                        DefaultPersistenceExceptionTranslator.INSTANCE.execute(() -> {
                            em.getTransaction().begin();
                            VersionedItem duplicate = new VersionedItem();
                            duplicate.setId(2L);
                            duplicate.setCode("UNIQUE-01");
                            em.persist(duplicate);
                            em.getTransaction().commit();
                            return null;
                        }));
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }

            // Stale optimistic lock conflict -> translated to JpaOptimisticLockingException
            try (EntityManager em1 = emf.createEntityManager();
                 EntityManager em2 = emf.createEntityManager()) {
                VersionedItem v1 = em1.find(VersionedItem.class, 1L);
                VersionedItem v2 = em2.find(VersionedItem.class, 1L);

                em1.getTransaction().begin();
                v1.setCode("UPDATED-BY-1");
                em1.getTransaction().commit();

                assertThrows(JpaOptimisticLockingException.class, () ->
                        DefaultPersistenceExceptionTranslator.INSTANCE.execute(() -> {
                            em2.getTransaction().begin();
                            v2.setCode("UPDATED-BY-2");
                            em2.getTransaction().commit();
                            return null;
                        }));
                if (em2.getTransaction().isActive()) {
                    em2.getTransaction().rollback();
                }
            }
        } finally {
            factoryBean.destroy();
        }
    }

    @Entity
    public static class VersionedItem {

        @Id
        private Long id;

        @Column(unique = true, nullable = false)
        private String code;

        @Version
        private long version;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public long getVersion() {
            return version;
        }

    }

}
