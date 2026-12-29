package com.lautung.lingshu.oa.support;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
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
 * 合同测试共用的并发与行锁辅助（#501）：统一就绪/起跑栅栏、阻塞语句探测与单行锁占用，
 * 让各合同测试只表达自己的并发语义。测试运行在 H2（READ COMMITTED），这些辅助只证明
 * 行锁串行化与阻塞语句形态，不替代 InnoDB 并发语义的人工核查。
 */
public final class ConcurrencyContractSupport {

    private ConcurrencyContractSupport() {
    }

    /** 10 秒内等待栅栏释放，超时或中断按测试失败处理。 */
    public static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同等待中断", interrupted);
        }
    }

    /** 探测当前被阻塞在 {@code table} 行锁上的 SQL 语句（H2 INFORMATION_SCHEMA.SESSIONS）。 */
    public static String awaitBlockedStatement(JdbcTemplate jdbcTemplate, String table,
                                               String failureSubject) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String expectedTable = table.toUpperCase(Locale.ROOT);
        while (System.nanoTime() < deadline) {
            List<String> statements = jdbcTemplate.queryForList(
                    "SELECT EXECUTING_STATEMENT FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE BLOCKER_ID IS NOT NULL AND EXECUTING_STATEMENT IS NOT NULL",
                    String.class);
            for (String statement : statements) {
                if (statement != null
                        && statement.toUpperCase(Locale.ROOT).contains(expectedTable)) {
                    return statement;
                }
            }
            Thread.yield();
        }
        throw new AssertionError(failureSubject + "未在 " + table + " 行锁上等待");
    }

    /** 等待某会话的当前执行语句包含 {@code fragment}（如 H2 唯一键等待时仍标记 RUNNING）。 */
    public static void awaitExecutingStatement(JdbcTemplate jdbcTemplate, String fragment,
                                               String failureSubject) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String expected = fragment.toUpperCase(Locale.ROOT);
        while (System.nanoTime() < deadline) {
            List<String> statements = jdbcTemplate.queryForList(
                    "SELECT EXECUTING_STATEMENT FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE EXECUTING_STATEMENT IS NOT NULL",
                    String.class);
            for (String statement : statements) {
                if (statement != null && statement.toUpperCase(Locale.ROOT).contains(expected)) {
                    return;
                }
            }
            Thread.yield();
        }
        throw new AssertionError(failureSubject + "未进入 " + fragment + " 执行/等待");
    }

    /** 同时起跑 {@code parties} 个相同动作，返回各自异常（成功为 null）。 */
    public static List<Throwable> runConcurrent(int parties, Runnable action) throws Exception {
        return runConcurrent(Collections.nCopies(parties, action));
    }

    /** 同时起跑一组动作，返回各自异常（成功为 null）。 */
    public static List<Throwable> runConcurrent(List<? extends Runnable> actions) throws Exception {
        int parties = actions.size();
        ExecutorService pool = Executors.newFixedThreadPool(parties);
        CountDownLatch ready = new CountDownLatch(parties);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            for (Runnable action : actions) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        action.run();
                        return null;
                    } catch (Throwable ex) {
                        return ex;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发线程未就绪");
            start.countDown();
            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                errors.add(future.get(20, TimeUnit.SECONDS));
            }
            return errors;
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    /**
     * 在另一个事务持有指定行锁期间并发执行一组动作，等全部动作都在 {@code table} 行锁上阻塞后
     * 再放锁，返回各自异常（成功为 null）：新实现应在 {@code SELECT ... FOR UPDATE} 上等待，
     * 旧实现会先在锁外读到旧行。
     */
    public static List<Throwable> runConcurrentlyUnderRowLock(JdbcTemplate jdbcTemplate,
                                                              PlatformTransactionManager transactionManager,
                                                              String table,
                                                              long rowId,
                                                              List<? extends Runnable> actions)
            throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch holderLocked = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(actions.size());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService holderPool = Executors.newSingleThreadExecutor();
        ExecutorService actionPool = Executors.newFixedThreadPool(actions.size());
        Future<?> holder = null;
        try {
            holder = holderPool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", Long.class, rowId);
                holderLocked.countDown();
                await(releaseHolder);
            }));
            assertTrue(holderLocked.await(10, TimeUnit.SECONDS), table + " 行锁未持有");

            List<Future<Throwable>> futures = new ArrayList<>();
            for (Runnable action : actions) {
                futures.add(actionPool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        action.run();
                        return null;
                    } catch (Throwable error) {
                        return error;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发线程未就绪");
            start.countDown();
            awaitBlockedStatements(jdbcTemplate, table, actions.size());
            releaseHolder.countDown();
            holder.get(10, TimeUnit.SECONDS);
            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                errors.add(future.get(20, TimeUnit.SECONDS));
            }
            return errors;
        } finally {
            releaseHolder.countDown();
            holderPool.shutdownNow();
            actionPool.shutdownNow();
            holderPool.awaitTermination(10, TimeUnit.SECONDS);
            actionPool.awaitTermination(10, TimeUnit.SECONDS);
            if (holder != null) {
                try {
                    holder.get(10, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 清理阶段只负责释放行锁，不覆盖测试主失败。
                }
            }
        }
    }

    private static void awaitBlockedStatements(JdbcTemplate jdbcTemplate, String table, int expected)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String pattern = "%" + table.toUpperCase(Locale.ROOT) + "%";
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE BLOCKER_ID IS NOT NULL AND EXECUTING_STATEMENT IS NOT NULL "
                            + "AND UPPER(EXECUTING_STATEMENT) LIKE ?",
                    Integer.class, pattern);
            if (blocked != null && blocked >= expected) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("并发写未进入 " + table + " 行锁等待");
    }

    /**
     * 在另一个事务持有指定行锁期间执行 {@code action}，并断言 {@code action} 必须阻塞在
     * {@code SELECT ... FOR UPDATE} 上（而不是普通读或 UPDATE），保持获锁前无非锁读的契约。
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
                        "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE",
                        Long.class, rowId);
                locked.countDown();
                await(release);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), table + " 行锁未持有");
            Future<T> actor = pool.submit(action::get);
            String blockedTable = table.toUpperCase(Locale.ROOT);
            String waiting = awaitBlockedStatement(jdbcTemplate, blockedTable, failureSubject);
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return actor.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
