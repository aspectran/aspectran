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
package com.aspectran.mybatis.batch;

import com.aspectran.utils.Assert;
import org.apache.ibatis.executor.BatchResult;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.jspecify.annotations.NonNull;

import java.sql.Statement;
import java.util.Iterator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/**
 * Utility and executor for chunked MyBatis batch operations that keep JDBC batch
 * buffers and the local session cache bounded during bulk writes.
 *
 * <p>Supports both active {@link SqlSession} instances (typically opened with
 * {@link ExecutorType#BATCH}) and standalone {@link SqlSessionFactory} batch
 * transactions.</p>
 */
public class MyBatisBatchExecutor {

    public static final int DEFAULT_BATCH_SIZE = 500;

    private int batchSize = DEFAULT_BATCH_SIZE;

    private boolean clearCacheOnFlush = true;

    /**
     * Constructs a {@code MyBatisBatchExecutor} with the default batch size ({@value #DEFAULT_BATCH_SIZE}).
     */
    public MyBatisBatchExecutor() {
    }

    /**
     * Constructs a {@code MyBatisBatchExecutor} with the specified batch size.
     * @param batchSize number of items to accumulate before calling {@code flushStatements()}
     */
    public MyBatisBatchExecutor(int batchSize) {
        setBatchSize(batchSize);
    }

    /**
     * Returns the chunk batch size.
     * @return the batch size
     */
    public int getBatchSize() {
        return batchSize;
    }

    /**
     * Sets the chunk batch size (must be at least 1).
     * @param batchSize the batch size
     */
    public void setBatchSize(int batchSize) {
        Assert.isTrue(batchSize >= 1, "batchSize must be at least 1");
        this.batchSize = batchSize;
    }

    /**
     * Returns whether {@link SqlSession#clearCache()} is called after each chunk flush.
     * @return {@code true} if local cache is cleared on flush (default), {@code false} otherwise
     */
    public boolean isClearCacheOnFlush() {
        return clearCacheOnFlush;
    }

    /**
     * Sets whether {@link SqlSession#clearCache()} is called after each chunk flush.
     * @param clearCacheOnFlush {@code true} to clear cache on flush, {@code false} otherwise
     */
    public void setClearCacheOnFlush(boolean clearCacheOnFlush) {
        this.clearCacheOnFlush = clearCacheOnFlush;
    }

    /**
     * Executes batch inserts for {@code statement} on an active {@link SqlSession}.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param statement the MyBatis mapped statement ID
     * @param items the items to insert
     * @return total affected row count across flushed batches
     */
    public <T> long insert(@NonNull SqlSession sqlSession,
                           @NonNull String statement,
                           @NonNull Iterable<T> items) {
        Assert.hasText(statement, "statement must not be null or empty");
        return executeBatch(sqlSession, items, (session, item) -> session.insert(statement, item));
    }

    /**
     * Executes batch updates for {@code statement} on an active {@link SqlSession}.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param statement the MyBatis mapped statement ID
     * @param items the items to update
     * @return total affected row count across flushed batches
     */
    public <T> long update(@NonNull SqlSession sqlSession,
                           @NonNull String statement,
                           @NonNull Iterable<T> items) {
        Assert.hasText(statement, "statement must not be null or empty");
        return executeBatch(sqlSession, items, (session, item) -> session.update(statement, item));
    }

    /**
     * Executes batch deletes for {@code statement} on an active {@link SqlSession}.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param statement the MyBatis mapped statement ID
     * @param items the items to delete
     * @return total affected row count across flushed batches
     */
    public <T> long delete(@NonNull SqlSession sqlSession,
                           @NonNull String statement,
                           @NonNull Iterable<T> items) {
        Assert.hasText(statement, "statement must not be null or empty");
        return executeBatch(sqlSession, items, (session, item) -> session.delete(statement, item));
    }

    /**
     * Executes a per-item operation over {@code items} in chunks on an active {@link SqlSession},
     * flushing batch statements and optionally clearing cache after every {@link #getBatchSize()} items.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param items the items to process
     * @param itemAction operation performed for each item
     * @return total affected row count accumulated from {@link SqlSession#flushStatements()}
     *         (or item count when running on a non-batch executor)
     */
    public <T> long executeBatch(@NonNull SqlSession sqlSession,
                                 @NonNull Iterable<T> items,
                                 @NonNull BiConsumer<SqlSession, T> itemAction) {
        Assert.notNull(items, "items must not be null");
        return executeBatch(sqlSession, items.iterator(), itemAction);
    }

    /**
     * Executes a per-item operation over a {@link Stream} in chunks on an active {@link SqlSession}.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param items the item stream
     * @param itemAction operation performed for each item
     * @return total affected row count accumulated across flushed batches
     */
    public <T> long executeBatch(@NonNull SqlSession sqlSession,
                                 @NonNull Stream<T> items,
                                 @NonNull BiConsumer<SqlSession, T> itemAction) {
        Assert.notNull(items, "items must not be null");
        return executeBatch(sqlSession, items.iterator(), itemAction);
    }

    /**
     * Executes a per-item operation over an {@link Iterator} in chunks on an active {@link SqlSession}.
     * @param <T> the item type
     * @param sqlSession the active sql session
     * @param iterator the item iterator
     * @param itemAction operation performed for each item
     * @return total affected row count accumulated across flushed batches
     */
    public <T> long executeBatch(@NonNull SqlSession sqlSession,
                                 @NonNull Iterator<T> iterator,
                                 @NonNull BiConsumer<SqlSession, T> itemAction) {
        Assert.notNull(sqlSession, "sqlSession must not be null");
        Assert.notNull(iterator, "iterator must not be null");
        Assert.notNull(itemAction, "itemAction must not be null");

        long processed = 0L;
        long affected = 0L;
        int inBatch = 0;
        while (iterator.hasNext()) {
            T item = iterator.next();
            if (item != null) {
                itemAction.accept(sqlSession, item);
                processed++;
                inBatch++;
                if (inBatch >= batchSize) {
                    affected += flushAndClear(sqlSession);
                    inBatch = 0;
                }
            }
        }
        if (inBatch > 0) {
            affected += flushAndClear(sqlSession);
        }
        return (affected > 0L ? affected : processed);
    }

    /**
     * Opens a standalone {@link ExecutorType#BATCH} session from {@code sqlSessionFactory},
     * executes {@code statement} inserts in chunks, commits, and closes the session.
     * @param <T> the item type
     * @param sqlSessionFactory the sql session factory
     * @param statement the MyBatis mapped statement ID
     * @param items the items to insert
     * @return total affected row count across flushed batches
     */
    public <T> long insert(@NonNull SqlSessionFactory sqlSessionFactory,
                           @NonNull String statement,
                           @NonNull Iterable<T> items) {
        Assert.hasText(statement, "statement must not be null or empty");
        return executeBatch(sqlSessionFactory, items, (session, item) -> session.insert(statement, item));
    }

    /**
     * Opens a standalone {@link ExecutorType#BATCH} session from {@code sqlSessionFactory},
     * executes {@code itemAction} in chunks, commits, and closes the session.
     * @param <T> the item type
     * @param sqlSessionFactory the sql session factory
     * @param items the items to process
     * @param itemAction operation performed for each item
     * @return total affected row count accumulated across flushed batches
     */
    public <T> long executeBatch(@NonNull SqlSessionFactory sqlSessionFactory,
                                 @NonNull Iterable<T> items,
                                 @NonNull BiConsumer<SqlSession, T> itemAction) {
        Assert.notNull(sqlSessionFactory, "sqlSessionFactory must not be null");
        Assert.notNull(items, "items must not be null");
        Assert.notNull(itemAction, "itemAction must not be null");

        try (SqlSession batchSession = sqlSessionFactory.openSession(ExecutorType.BATCH, false)) {
            try {
                long result = executeBatch(batchSession, items, itemAction);
                batchSession.commit();
                return result;
            } catch (RuntimeException | Error ex) {
                try {
                    batchSession.rollback(true);
                } catch (RuntimeException ignored) {
                }
                throw ex;
            }
        }
    }

    /**
     * Opens a standalone {@link ExecutorType#BATCH} session from {@code sqlSessionFactory},
     * obtains a {@code mapperType} proxy bound to that batch session, executes
     * {@code mapperAction} in chunks, commits, and closes the session.
     * @param <M> the mapper interface type
     * @param <T> the item type
     * @param sqlSessionFactory the sql session factory
     * @param mapperType the mapper interface class
     * @param items the items to process
     * @param mapperAction operation performed per item using the batch mapper
     * @return total affected row count accumulated across flushed batches
     */
    public <M, T> long executeBatch(@NonNull SqlSessionFactory sqlSessionFactory,
                                    @NonNull Class<M> mapperType,
                                    @NonNull Iterable<T> items,
                                    @NonNull BiConsumer<M, T> mapperAction) {
        Assert.notNull(mapperType, "mapperType must not be null");
        Assert.notNull(mapperAction, "mapperAction must not be null");
        return executeBatch(sqlSessionFactory, items, (session, item) -> {
            M mapper = session.getMapper(mapperType);
            mapperAction.accept(mapper, item);
        });
    }

    private long flushAndClear(@NonNull SqlSession sqlSession) {
        List<BatchResult> results = sqlSession.flushStatements();
        long affected = sumUpdateCounts(results);
        if (clearCacheOnFlush) {
            sqlSession.clearCache();
        }
        return affected;
    }

    /**
     * Sums row update counts reported by {@link BatchResult#getUpdateCounts()}.
     * @param results the batch results returned by {@link SqlSession#flushStatements()}
     * @return total affected row count
     */
    public static long sumUpdateCounts(List<BatchResult> results) {
        if (results == null || results.isEmpty()) {
            return 0L;
        }
        long total = 0L;
        for (BatchResult br : results) {
            int[] counts = br.getUpdateCounts();
            if (counts != null) {
                for (int c : counts) {
                    if (c >= 0) {
                        total += c;
                    } else if (c == Statement.SUCCESS_NO_INFO) {
                        total += 1L;
                    }
                }
            }
        }
        return total;
    }

}
