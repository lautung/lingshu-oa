package com.lautung.lingshu.oa.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryRedisTemplateTest {

    @Test
    void setIfAbsentAllowsExactlyOneWinnerUnderConcurrency() throws Exception {
        InMemoryRedisTemplate redis = new InMemoryRedisTemplate();
        int parties = 8;
        CountDownLatch ready = new CountDownLatch(parties);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(parties);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < parties; i++) {
                int index = i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return redis.opsForValue().setIfAbsent("lock", "owner-" + index);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (Boolean.TRUE.equals(result.get(15, TimeUnit.SECONDS))) {
                    winners++;
                }
            }
            assertEquals(1, winners, "并发 SET NX 只能有一个赢家");
            assertTrue(redis.opsForValue().get("lock").startsWith("owner-"));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void incrementIsAtomicUnderConcurrency() throws Exception {
        InMemoryRedisTemplate redis = new InMemoryRedisTemplate();
        int parties = 8;
        CountDownLatch ready = new CountDownLatch(parties);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(parties);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < parties; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return redis.opsForValue().increment("counter");
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<Long> values = new ArrayList<>();
            for (Future<Long> result : results) {
                values.add(result.get(15, TimeUnit.SECONDS));
            }
            values.sort(Long::compareTo);
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), values, "并发 INCR 不得丢计数");
            assertEquals("8", redis.opsForValue().get("counter"));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void setIfAbsentAndIncrementRespectTtlExpiry() {
        InMemoryRedisTemplate redis = new InMemoryRedisTemplate();
        assertTrue(redis.opsForValue().setIfAbsent("lease", "a", Duration.ofMillis(40)));
        assertFalse(redis.opsForValue().setIfAbsent("lease", "b"));
        assertTrue(awaitTrue(() -> redis.opsForValue().get("lease") == null, 5_000));
        assertTrue(redis.opsForValue().setIfAbsent("lease", "b"), "租约过期后应可重新获取");

        redis.opsForValue().increment("attempts");
        redis.expire("attempts", 40, TimeUnit.MILLISECONDS);
        assertEquals(2L, redis.opsForValue().increment("attempts"));
        assertTrue(awaitTrue(() -> redis.opsForValue().get("attempts") == null, 5_000));
        assertEquals(1L, redis.opsForValue().increment("attempts"), "过期后计数从 1 重新开始");

        redis.opsForValue().set("preserved", "1", Duration.ofSeconds(5));
        redis.expire("preserved", 80, TimeUnit.MILLISECONDS);
        redis.opsForValue().set("preserved", "2");
        assertTrue(redis.contains("preserved"));
    }

    private static boolean awaitTrue(BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        return condition.getAsBoolean();
    }
}
