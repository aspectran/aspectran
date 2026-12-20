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
package com.aspectran.mybatis;

import com.aspectran.utils.Assert;
import org.apache.ibatis.session.SqlSession;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Standard {@link SqlMapperProvider} implementation that supplies separate
 * Aspectran-advised {@link SqlSession} agents for {@code SIMPLE}, {@code BATCH},
 * and {@code REUSE} executor types.
 *
 * <p>Designed to pair with {@link SqlMapperAccess} so DAOs can call
 * {@code mapper()}, {@code batchMapper()}, or {@code reuseMapper()} within the
 * same {@link com.aspectran.core.activity.Activity} without manual boilerplate.</p>
 */
public class MultiExecutorSqlMapperProvider implements SqlMapperProvider {

    private final SqlSession simpleSqlSession;

    @Nullable
    private SqlSession batchSqlSession;

    @Nullable
    private SqlSession reuseSqlSession;

    /**
     * Instantiates a {@code MultiExecutorSqlMapperProvider} with a primary
     * {@code SIMPLE} {@link SqlSession} agent.
     * @param simpleSqlSession the simple executor sql session agent
     */
    public MultiExecutorSqlMapperProvider(@NonNull SqlSession simpleSqlSession) {
        Assert.notNull(simpleSqlSession, "simpleSqlSession must not be null");
        this.simpleSqlSession = simpleSqlSession;
    }

    /**
     * Sets the {@link SqlSession} agent configured with {@code ExecutorType.BATCH}.
     * @param batchSqlSession the batch executor sql session agent
     */
    public void setBatchSqlSession(@Nullable SqlSession batchSqlSession) {
        this.batchSqlSession = batchSqlSession;
    }

    /**
     * Sets the {@link SqlSession} agent configured with {@code ExecutorType.REUSE}.
     * @param reuseSqlSession the reuse executor sql session agent
     */
    public void setReuseSqlSession(@Nullable SqlSession reuseSqlSession) {
        this.reuseSqlSession = reuseSqlSession;
    }

    @Override
    public SqlSession getSimpleSqlSession() {
        return simpleSqlSession;
    }

    @Override
    public SqlSession getBatchSqlSession() {
        if (batchSqlSession == null) {
            throw new UnsupportedOperationException("No batch SqlSession agent configured");
        }
        return batchSqlSession;
    }

    @Override
    public SqlSession getReuseSqlSession() {
        if (reuseSqlSession == null) {
            throw new UnsupportedOperationException("No reuse SqlSession agent configured");
        }
        return reuseSqlSession;
    }

}
