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
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PersistenceUnitTransactionType;
import org.eclipse.persistence.logging.SessionLog;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest
class EntityManagerFactoryBeanTest {

    @Test
    void testDeclarativeConfigurationAndManagedClassScanning(@NonNull ActivityTester tester) throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:emf_bean_scan_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean();
        factoryBean.setActivityContext(tester.getActivityContext());
        factoryBean.setPersistenceUnitName("declarative-test-pu");
        factoryBean.setProviderClass(HibernatePersistenceProvider.class);
        factoryBean.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        factoryBean.setNonJtaDataSource(dataSource);
        factoryBean.setPackagesToScan(EntityManagerFactoryBeanTest.class.getPackageName());
        factoryBean.setProperty(AvailableSettings.JTA_PLATFORM, NoJtaPlatform.INSTANCE);
        factoryBean.setProperty(AvailableSettings.HBM2DDL_AUTO, Action.ACTION_CREATE_THEN_DROP);
        factoryBean.initialize();

        EntityManagerFactory emf = factoryBean.getObject();
        assertNotNull(emf);
        assertTrue(emf.isOpen());

        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            PackagePrivateScannedEntity entity = new PackagePrivateScannedEntity();
            entity.setId(1L);
            entity.setLabel("aspectran");
            entity.setAddress(new ScannedEmbeddable("Seoul"));
            em.persist(entity);
            em.getTransaction().commit();

            em.clear();
            PackagePrivateScannedEntity found = em.find(PackagePrivateScannedEntity.class, 1L);
            assertNotNull(found);
            assertEquals("ASPECTRAN", found.getLabel());
            assertNotNull(found.getAddress());
            assertEquals("Seoul", found.getAddress().getCity());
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
    public abstract static class AbstractScannedSuperclass {

        @Id
        private Long id;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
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

}
