package com.lautung.lingshu.oa.support;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 PostgreSQL 并发测试辅助（#639 T03）：沿用 {@link ConcurrencyContractSupport} 的栅栏语义，
 * 用 {@code pg_stat_activity} 探阻塞语句（替代仅在 H2 可用的 {@code INFORMATION_SCHEMA.SESSIONS}）。
 */
public final class PostgresConcurrencySupport {

    private PostgresConcurrencySupport() {
    }

    /**
     * 在另一事务持有 {@code table.rowId} 的 {@code FOR UPDATE} 行锁期间执行 {@code action}，
     * 断言它阻塞在 {@code oa_process} 等表的锁定读上，释放锁后必须得到结果。
     */
    public static <T> T runUnderRowLock(JdbcTemplate jdbcTemplate,
                                        PlatformTransactionManager transactionManager,
                                        String table,
                                        long rowId,
                                        String failureSubject,
                                        Supplier<T> action) throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", Long.class, rowId);
                locked.countDown();
                ConcurrencyContractSupport.await(release);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), table + " 行锁未持有");
            Future<T> actor = pool.submit(action::get);
            String waiting = awaitBlockedStatement(jdbcTemplate, table, failureSubject);
            assertTrue(waiting.toLowerCase(Locale.ROOT).contains("for update"),
                    "等待语句应为锁定读: " + waiting);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return actor.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    /**
     * 等待有活动会话在 PostgreSQL 锁上阻塞且语句包含 {@code fragment}（如表名或 SQL 片段），
     * 返回被阻塞的 SQL 文本；10 秒超时按测试失败处理。
     */
    public static String awaitBlockedStatement(JdbcTemplate jdbcTemplate, String fragment,
                                               String failureSubject) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String expected = fragment.toLowerCase(Locale.ROOT);
        while (System.nanoTime() < deadline) {
            List<String> queries = jdbcTemplate.queryForList(
                    "SELECT query FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND pid <> pg_backend_pid() "
                            + "AND wait_event_type = 'Lock' AND state = 'active' AND query IS NOT NULL",
                    String.class);
            for (String query : queries) {
                if (query != null && query.toLowerCase(Locale.ROOT).contains(expected)) {
                    return query;
                }
            }
            Thread.yield();
        }
        throw new AssertionError(failureSubject + "未在 " + fragment + " 上等待锁");
    }
}
