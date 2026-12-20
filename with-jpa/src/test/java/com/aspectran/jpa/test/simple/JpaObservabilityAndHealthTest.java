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
import com.aspectran.jpa.metrics.JpaHealthCheck;
import com.aspectran.jpa.metrics.JpaHealthStatus;
import com.aspectran.jpa.metrics.JpaQueryMonitor;
import com.aspectran.jpa.metrics.JpaQueryStatistics;
import com.aspectran.jpa.routing.TenantContext;
import com.aspectran.test.ActivityTester;
import com.aspectran.test.AspectranTest;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceUnitTransactionType;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AspectranTest
class JpaObservabilityAndHealthTest {

    @Test
    void testHibernateQueryMonitorAndHealthCheckAndStatistics(@NonNull ActivityTester tester) throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:hibernate_observability_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean("hib-obs-pu");
        factoryBean.setActivityContext(tester.getActivityContext());
        factoryBean.setProviderClass(HibernatePersistenceProvider.class);
        factoryBean.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        factoryBean.setNonJtaDataSource(dataSource);
        factoryBean.setManagedClasses(MonitoredEntity.class);
        factoryBean.setPackagesToScan();
        factoryBean.setQueryMonitorEnabled(true);
        factoryBean.setProperty(AvailableSettings.JTA_PLATFORM, NoJtaPlatform.INSTANCE);
        factoryBean.setProperty(AvailableSettings.HBM2DDL_AUTO, Action.ACTION_CREATE_THEN_DROP);
        factoryBean.setProperty(AvailableSettings.GENERATE_STATISTICS, "true");
        factoryBean.initialize();

        EntityManagerFactory emf = factoryBean.getObject();
        assertNotNull(emf);

        try {
            // 1. Track SQL counts with JpaQueryMonitor
            try (JpaQueryMonitor.Scope scope = JpaQueryMonitor.start(10, true)) {
                try (EntityManager em = emf.createEntityManager()) {
                    em.getTransaction().begin();
                    MonitoredEntity e = new MonitoredEntity();
                    e.setId(1L);
                    e.setName("Monitor-1");
                    em.persist(e);
                    em.getTransaction().commit();

                    em.clear();
                    MonitoredEntity found = em.find(MonitoredEntity.class, 1L);
                    assertNotNull(found);
                }

                JpaQueryStatistics stats = scope.getStatistics();
                assertEquals(1L, stats.getInsertCount());
                assertEquals(1L, stats.getSelectCount());
                assertEquals(2L, stats.getTotalCount());
                assertEquals(2, stats.getSqlStatements().size());

                stats.assertTotalCountAtMost(2);
                stats.assertSelectCountAtMost(1);
                assertThrows(AssertionError.class, () -> stats.assertTotalCountAtMost(1));
                assertThrows(AssertionError.class, () -> stats.assertSelectCountAtMost(0));
            }
            assertFalse(JpaQueryMonitor.isActive());

            // 2. Health check with Hibernate Statistics
            JpaHealthStatus healthy = JpaHealthCheck.check(emf);
            assertTrue(healthy.isUp());
            assertEquals("hib-obs-pu", healthy.getPersistenceUnitName());
            assertTrue(healthy.getLatencyMillis() >= 0L);
            assertFalse(healthy.getDetails().isEmpty());
            assertTrue(((Long) healthy.getDetails().get("entityInsertCount")) >= 1L);
        } finally {
            factoryBean.destroy();
        }

        // 3. Health check after close reports down
        JpaHealthStatus closed = JpaHealthCheck.check(emf);
        assertFalse(closed.isUp());
    }

    @Test
    void testEclipseLinkQueryMonitorAndHealthCheck(@NonNull ActivityTester tester) throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:eclipselink_observability_test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        EntityManagerFactoryBean factoryBean = new EntityManagerFactoryBean("el-obs-pu");
        factoryBean.setActivityContext(tester.getActivityContext());
        factoryBean.setProvider("org.eclipse.persistence.jpa.PersistenceProvider");
        factoryBean.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        factoryBean.setNonJtaDataSource(dataSource);
        factoryBean.setManagedClasses(MonitoredEntity.class);
        factoryBean.setPackagesToScan();
        factoryBean.setQueryMonitorEnabled(true);
        factoryBean.setProperty(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE);
        factoryBean.setProperty(PersistenceUnitProperties.LOGGING_LOGGER, Slf4jSessionLogger.class.getName());
        factoryBean.initialize();

        EntityManagerFactory emf = factoryBean.getObject();
        assertNotNull(emf);

        try {
            try (JpaQueryMonitor.Scope scope = JpaQueryMonitor.start(10, true)) {
                try (EntityManager em = emf.createEntityManager()) {
                    em.getTransaction().begin();
                    MonitoredEntity e = new MonitoredEntity();
                    e.setId(1L);
                    e.setName("EclipseLink-1");
                    em.persist(e);
                    em.getTransaction().commit();

                    em.clear();
                    emf.getCache().evictAll();
                    MonitoredEntity found = em.find(MonitoredEntity.class, 1L);
                    assertNotNull(found);
                }

                JpaQueryStatistics stats = scope.getStatistics();
                assertTrue(stats.getInsertCount() >= 1L);
                assertTrue(stats.getSelectCount() >= 1L);
            }

            JpaHealthStatus healthy = JpaHealthCheck.check(emf);
            assertTrue(healthy.isUp());
        } finally {
            factoryBean.destroy();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void testHibernateTenantIdentifierResolverProxy() {
        Object resolverObj = TenantContext.createHibernateTenantIdentifierResolver(
                "public", getClass().getClassLoader());
        assertNotNull(resolverObj);
        CurrentTenantIdentifierResolver<String> resolver =
                (CurrentTenantIdentifierResolver<String>) resolverObj;

        assertEquals("public", resolver.resolveCurrentTenantIdentifier());
        TenantContext.runWithTenant("acme", () ->
                assertEquals("acme", resolver.resolveCurrentTenantIdentifier()));
        assertEquals("public", resolver.resolveCurrentTenantIdentifier());
    }

    @Entity
    public static class MonitoredEntity {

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
