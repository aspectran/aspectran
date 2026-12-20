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
import com.aspectran.jpa.auditing.AuditingEntityListener;
import com.aspectran.jpa.auditing.CreatedBy;
import com.aspectran.jpa.auditing.CreatedDate;
import com.aspectran.jpa.auditing.LastModifiedBy;
import com.aspectran.jpa.auditing.LastModifiedDate;
import com.aspectran.jpa.eclipselink.logging.Slf4jSessionLogger;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import org.eclipse.persistence.logging.SessionLog;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.EnvironmentSettings;
import org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest
class EntityManagerFactoryBeanTest {

    @Test
    void testDeclarativeConfigurationAndManagedClassScanning(@NonNull ActivityTester tester) throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:emf_bean_scan_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        AtomicReference<String> currentUser = new AtomicReference<>("alice");
        AtomicReference<Instant> currentTime = new AtomicReference<>(Instant.parse("2026-01-01T10:00:00Z"));

        try (ValidatorFactory validatorFactory = Validation.buildDefaultValidatorFactory()) {
            EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean();
            factoryBean.setActivityContext(tester.getActivityContext());
            factoryBean.setPersistenceUnitName("declarative-test-pu");
            factoryBean.setProviderClass(HibernatePersistenceProvider.class);
            factoryBean.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
            factoryBean.setNonJtaDataSource(dataSource);
            factoryBean.setValidationFactory(validatorFactory);
            factoryBean.setAuditorAware(() -> Optional.ofNullable(currentUser.get()));
            factoryBean.setDateTimeProvider(() -> Optional.ofNullable(currentTime.get()));
            factoryBean.setPackagesToScan(EntityManagerFactoryBeanTest.class.getPackageName());
            factoryBean.setProperty(AvailableSettings.JTA_PLATFORM, NoJtaPlatform.INSTANCE);
            factoryBean.setProperty(AvailableSettings.HBM2DDL_AUTO, Action.ACTION_CREATE_THEN_DROP);
            factoryBean.initialize();

            EntityManagerFactory emf = factoryBean.getObject();
            assertNotNull(emf);
            assertTrue(emf.isOpen());
            assertSame(tester.getActivityContext().getClassLoader(),
                    emf.getProperties().get(EnvironmentSettings.CLASSLOADERS));

            try (EntityManager em = emf.createEntityManager()) {
                // 1. Bean Validation integration check
                em.getTransaction().begin();
                PackagePrivateScannedEntity invalid = new PackagePrivateScannedEntity();
                invalid.setId(99L);
                invalid.setLabel("   ");
                assertThrows(ConstraintViolationException.class, () -> {
                    em.persist(invalid);
                    em.flush();
                });
                em.getTransaction().rollback();

                // 2. Persist with Auditing + Converter + Embeddable + Abstract MappedSuperclass
                em.getTransaction().begin();
                PackagePrivateScannedEntity entity = new PackagePrivateScannedEntity();
                entity.setId(1L);
                entity.setLabel("aspectran");
                entity.setAddress(new ScannedEmbeddable("Seoul"));
                em.persist(entity);
                em.getTransaction().commit();

                assertEquals("alice", entity.getCreatedBy());
                assertEquals("alice", entity.getUpdatedBy());
                assertEquals(Instant.parse("2026-01-01T10:00:00Z"), entity.getCreatedAt());
                assertNotNull(entity.getUpdatedAt());
                LocalDateTime createdUpdatedAt = entity.getUpdatedAt();

                // 3. Update with Auditing
                currentUser.set("bob");
                currentTime.set(Instant.parse("2026-01-02T12:30:00Z"));
                em.getTransaction().begin();
                PackagePrivateScannedEntity managed = em.find(PackagePrivateScannedEntity.class, 1L);
                managed.setAddress(new ScannedEmbeddable("Busan"));
                em.getTransaction().commit();

                em.clear();
                PackagePrivateScannedEntity found = em.find(PackagePrivateScannedEntity.class, 1L);
                assertNotNull(found);
                assertEquals("ASPECTRAN", found.getLabel());
                assertNotNull(found.getAddress());
                assertEquals("Busan", found.getAddress().getCity());
                assertEquals("alice", found.getCreatedBy());
                assertEquals("bob", found.getUpdatedBy());
                assertEquals(Instant.parse("2026-01-01T10:00:00Z"), found.getCreatedAt());
                assertNotEquals(createdUpdatedAt, found.getUpdatedAt());
            } finally {
                factoryBean.destroy();
                assertFalse(emf.isOpen());
            }
        }
    }

    @Test
    void testPersistenceXmlBootstrap(@NonNull ActivityTester tester) throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:emf_xml_bootstrap_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean("xml-test-pu");
        factoryBean.setActivityContext(tester.getActivityContext());
        factoryBean.setUsePersistenceXml(true);
        factoryBean.setNonJtaDataSource(dataSource);
        factoryBean.setProperty(AvailableSettings.JTA_PLATFORM, NoJtaPlatform.INSTANCE);
        factoryBean.setProperty(AvailableSettings.HBM2DDL_AUTO, Action.ACTION_CREATE_THEN_DROP);
        factoryBean.initialize();

        EntityManagerFactory emf = factoryBean.getObject();
        assertNotNull(emf);
        assertTrue(emf.isOpen());

        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            XmlConfiguredEntity entity = new XmlConfiguredEntity();
            entity.setId(1L);
            entity.setName("FromXml");
            em.persist(entity);
            em.getTransaction().commit();

            XmlConfiguredEntity found = em.find(XmlConfiguredEntity.class, 1L);
            assertNotNull(found);
            assertEquals("FromXml", found.getName());
        } finally {
            factoryBean.destroy();
            assertFalse(emf.isOpen());
        }
    }

    @Test
    void testSlf4jSessionLoggerOffLevel() {
        Slf4jSessionLogger logger = new Slf4jSessionLogger();
        assertFalse(logger.shouldLog(SessionLog.OFF, Slf4jSessionLogger.DEFAULT_CATEGORY));
    }

    @MappedSuperclass
    @EntityListeners(AuditingEntityListener.class)
    public abstract static class AbstractScannedSuperclass {

        @Id
        private Long id;

        @CreatedDate
        private Instant createdAt;

        @LastModifiedDate
        private LocalDateTime updatedAt;

        @CreatedBy
        private String createdBy;

        @LastModifiedBy
        private String updatedBy;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public Instant getCreatedAt() {
            return createdAt;
        }

        public LocalDateTime getUpdatedAt() {
            return updatedAt;
        }

        public String getCreatedBy() {
            return createdBy;
        }

        public String getUpdatedBy() {
            return updatedBy;
        }

    }

    @Embeddable
    public static class ScannedEmbeddable {

        private String city;

        public ScannedEmbeddable() {
        }

        public ScannedEmbeddable(String city) {
            this.city = city;
        }

        public String getCity() {
            return city;
        }

        public void setCity(String city) {
            this.city = city;
        }

    }

    @Converter
    public static class UpperCaseConverter implements AttributeConverter<String, String> {

        @Override
        public String convertToDatabaseColumn(String attribute) {
            return (attribute != null ? attribute.toUpperCase(Locale.ROOT) : null);
        }

        @Override
        public String convertToEntityAttribute(String dbData) {
            return dbData;
        }

    }

    @Entity
    static class PackagePrivateScannedEntity extends AbstractScannedSuperclass {

        @NotBlank
        @Column(name = "label")
        @Convert(converter = UpperCaseConverter.class)
        private String label;

        @Embedded
        private ScannedEmbeddable address;

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public ScannedEmbeddable getAddress() {
            return address;
        }

        public void setAddress(ScannedEmbeddable address) {
            this.address = address;
        }

    }

    @Entity
    public static class XmlConfiguredEntity {

        @Id
        private Long id;

        private String name;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

    }

}
