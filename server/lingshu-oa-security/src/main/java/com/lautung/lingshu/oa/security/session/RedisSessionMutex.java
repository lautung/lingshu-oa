package com.lautung.lingshu.oa.security.session;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * 基于 Redis 的跨实例用户会话互斥锁：为双令牌的签发、刷新、登出、强退与全端作废提供同一互斥域，
 * 支持同线程可重入（避免 {@code SaTokenSessionListener} 回调自锁）与 Lua 校验持有者后原子释放。
 */
final class RedisSessionMutex {

    static final String LOCK_KEY_PREFIX = "satoken:session-lock:user:";
    private static final Duration LOCK_LEASE = Duration.ofSeconds(10);
    private static final Duration ACQUIRE_TIMEOUT = Duration.ofSeconds(5);
    private static final long BACKOFF_NANOS = TimeUnit.MILLISECONDS.toNanos(5);

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final RedisTemplate<String, String> redisTemplate;
    private final ThreadLocal<Map<String, HeldLock>> heldLocks = ThreadLocal.withInitial(HashMap::new);

    RedisSessionMutex(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
    }

    <T> T withUserLock(Long userId, Supplier<T> action) {
        Objects.requireNonNull(userId, "userId");
        String lockKey = LOCK_KEY_PREFIX + userId;
        Map<String, HeldLock> threadHeld = heldLocks.get();
        HeldLock existing = threadHeld.get(lockKey);
        if (existing != null) {
            existing.depth++;
            try {
                return action.get();
            } finally {
                existing.depth--;
            }
        }

        String ownerToken;
        try {
            ownerToken = acquire(lockKey);
        } catch (RuntimeException | Error e) {
            if (threadHeld.isEmpty()) {
                heldLocks.remove();
            }
            throw e;
        }
        threadHeld.put(lockKey, new HeldLock(ownerToken));
        try {
            return action.get();
        } finally {
            HeldLock held = threadHeld.get(lockKey);
            if (held != null && held.depth <= 1) {
                threadHeld.remove(lockKey);
                if (threadHeld.isEmpty()) {
                    heldLocks.remove();
                }
                release(lockKey, ownerToken);
            } else if (held != null) {
                held.depth--;
            }
        }
    }

    void withUserLock(Long userId, Runnable action) {
        withUserLock(userId, () -> {
            action.run();
            return null;
        });
    }

    void withUserLocks(Collection<Long> userIds, Runnable action) {
        if (userIds == null || userIds.isEmpty()) {
            action.run();
            return;
        }
        TreeSet<Long> ordered = new TreeSet<>();
        for (Long userId : userIds) {
            if (userId != null) {
                ordered.add(userId);
            }
        }
        acquireSequentially(List.copyOf(ordered), 0, action);
    }

    private void acquireSequentially(List<Long> orderedUserIds, int index, Runnable action) {
        if (index >= orderedUserIds.size()) {
            action.run();
            return;
        }
        withUserLock(orderedUserIds.get(index), () -> acquireSequentially(orderedUserIds, index + 1, action));
    }

    private String acquire(String lockKey) {
        String ownerToken = UUID.randomUUID().toString();
        long deadlineNanos = System.nanoTime() + ACQUIRE_TIMEOUT.toNanos();
        while (true) {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, ownerToken, LOCK_LEASE);
            if (Boolean.TRUE.equals(acquired)) {
                return ownerToken;
            }
            if (System.nanoTime() >= deadlineNanos) {
                throw new IllegalStateException("会话互斥锁获取超时: " + lockKey);
            }
            LockSupport.parkNanos(BACKOFF_NANOS);
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("等待会话互斥锁时线程被中断: " + lockKey);
            }
        }
    }

    private void release(String lockKey, String ownerToken) {
        try {
            redisTemplate.execute(UNLOCK_SCRIPT, List.of(lockKey), ownerToken);
        } catch (RuntimeException ignored) {
            // 锁已带租约 TTL；释放异常时依赖租约自动过期而不覆盖业务结果。
        }
    }

    private static final class HeldLock {
        private final String ownerToken;
        private int depth = 1;

        private HeldLock(String ownerToken) {
            this.ownerToken = ownerToken;
        }
    }
}
