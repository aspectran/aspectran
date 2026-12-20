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
package com.aspectran.jpa.querydsl;

import com.aspectran.core.component.bean.annotation.Advisable;
import com.aspectran.jpa.AbstractEntityManagerProvider;
import com.aspectran.jpa.EntityManagerAdvice;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.Expression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.JPQLQueryFactory;
import com.querydsl.jpa.JPQLTemplates;
import com.querydsl.jpa.impl.JPADeleteClause;
import com.querydsl.jpa.impl.JPAInsertClause;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAUpdateClause;
import jakarta.persistence.EntityManager;

/**
 * Base support class for integrated {@link EntityManager} and {@link JPQLQueryFactory}.
 *
 * <p>This class provides Querydsl's fluent API for building JPQL queries
 * while maintaining the capabilities of a context-bound JPA EntityManager.</p>
 *
 * <p>Created: 2025-04-24</p>
 */
public abstract class AbstractEntityQuery extends AbstractEntityManagerProvider implements EntityQuery {

    private JPQLTemplates templates;

    /**
     * Returns the Querydsl templates used for query construction.
     * @return the JPQL templates, or {@code null} if default templates are used
     */
    public JPQLTemplates getTemplates() {
        return templates;
    }

    /**
     * Sets the Querydsl templates to use for query construction.
     * @param templates the JPQL templates
     */
    public void setTemplates(JPQLTemplates templates) {
        checkNotInitialized();
        this.templates = templates;
    }

    @Advisable
    @Override
    public JPADeleteClause delete(EntityPath<?> path) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        if (templates != null) {
            return new JPADeleteClause(advice.getEntityManager(), path, templates);
        } else {
            return new JPADeleteClause(advice.getEntityManager(), path);
        }
    }

    @Advisable
    @Override
    public <T> JPAQuery<T> select(Expression<T> expr) {
        return query().select(expr);
    }

    @Advisable
    @Override
    public JPAQuery<Tuple> select(Expression<?>... exprs) {
        return query().select(exprs);
    }

    @Advisable
    @Override
    public <T> JPAQuery<T> selectDistinct(Expression<T> expr) {
        return select(expr).distinct();
    }

    @Advisable
    @Override
    public JPAQuery<Tuple> selectDistinct(Expression<?>... exprs) {
        return select(exprs).distinct();
    }

    @Advisable
    @Override
    public JPAQuery<Integer> selectOne() {
        return select(Expressions.ONE);
    }

    @Advisable
    @Override
    public JPAQuery<Integer> selectZero() {
        return select(Expressions.ZERO);
    }

    @Advisable
    @Override
    public <T> JPAQuery<T> selectFrom(EntityPath<T> from) {
        return select(from).from(from);
    }

    @Advisable
    @Override
    public JPAQuery<?> from(EntityPath<?> from) {
        return query().from(from);
    }

    @Advisable
    @Override
    public JPAQuery<?> from(EntityPath<?>... from) {
        return query().from(from);
    }

    @Advisable
    @Override
    public JPAUpdateClause update(EntityPath<?> path) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        if (templates != null) {
            return new JPAUpdateClause(advice.getEntityManager(), path, templates);
        } else {
            return new JPAUpdateClause(advice.getEntityManager(), path);
        }
    }

    @Advisable
    @Override
    public JPAInsertClause insert(EntityPath<?> path) {
        assertNotReadOnly();
        EntityManagerAdvice advice = getTransactionalEntityManagerAdvice();
        advice.transactional();
        if (templates != null) {
            return new JPAInsertClause(advice.getEntityManager(), path, templates);
        } else {
            return new JPAInsertClause(advice.getEntityManager(), path);
        }
    }

    @Advisable
    @Override
    public JPAQuery<?> query() {
        if (templates != null) {
            return new JPAQuery<Void>(getEntityManager(), templates);
        } else {
            return new JPAQuery<Void>(getEntityManager());
        }
    }

}
