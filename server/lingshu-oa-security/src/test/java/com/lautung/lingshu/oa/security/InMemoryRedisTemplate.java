package com.lautung.lingshu.oa.security;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 安全模块单测共用的内存 Redis：值、TTL、SET NX 与 INCR 在同一把锁内原子完成。
 * 与原测试内嵌 fake 的差异：increment 尊重过期时间（过期后从 1 重新计数），
 * setIfAbsent 在同键并发下只有一个调用者返回 true。
 *
 * <p>#527：安全模块不依赖 lingshu-oa-server，这是一份独立的最小夹具，与
 * {@code server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/support/InMemoryRedisTemplate.java}
 * 并存（不为共享测试夹具引入 test-jar 构建复杂度）；修改 TTL / SET NX / INCR 语义时两处同步核对。
 */
final class InMemoryRedisTemplate extends RedisTemplate<String, String> {

    private final Map<String, String> store = new ConcurrentHashMap<>();
    private final Map<String, Long> expiresAt = new ConcurrentHashMap<>();
    private final Object lock = new Object();

    boolean contains(String key) {
        synchronized (lock) {
            return alive(key);
        }
    }

    void clear() {
        synchronized (lock) {
            store.clear();
            expiresAt.clear();
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public ValueOperations<String, String> opsForValue() {
        return (ValueOperations<String, String>) Proxy.newProxyInstance(
                ValueOperations.class.getClassLoader(),
                new Class<?>[]{ValueOperations.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (args == null || args.length == 0) {
                        if ("toString".equals(name)) {
                            return "InMemoryValueOperations";
                        }
                        throw new UnsupportedOperationException(name);
                    }
                    String key = String.valueOf(args[0]);
                    synchronized (lock) {
                        switch (name) {
                            case "get":
                                return alive(key) ? store.get(key) : null;
                            case "set":
                                store.put(key, String.valueOf(args[1]));
                                setTtl(key, args);
                                return null;
                            case "setIfAbsent":
                                if (alive(key)) {
                                    return false;
                                }
                                store.put(key, String.valueOf(args[1]));
                                setTtl(key, args);
                                return true;
                            case "increment": {
                                long delta = args.length > 1 && args[1] instanceof Number number
                                        ? number.longValue() : 1L;
                                boolean present = alive(key);
                                long base = present ? Long.parseLong(store.get(key)) : 0L;
                                long next = base + delta;
                                store.put(key, String.valueOf(next));
                                if (!present) {
                                    expiresAt.remove(key);
                                }
                                return next;
                            }
                            case "toString":
                                return "InMemoryValueOperations";
                            default:
                                throw new UnsupportedOperationException(name);
                        }
                    }
                });
    }

    @Override
    public Boolean hasKey(String key) {
        synchronized (lock) {
            return alive(key);
        }
    }

    @Override
    public Boolean delete(String key) {
        synchronized (lock) {
            boolean existed = alive(key);
            store.remove(key);
            expiresAt.remove(key);
            return existed;
        }
    }

    @Override
    public Boolean expire(String key, long timeout, TimeUnit unit) {
        synchronized (lock) {
            if (!alive(key)) {
                return false;
            }
            expiresAt.put(key, System.currentTimeMillis() + unit.toMillis(timeout));
            return true;
        }
    }

    @Override
    public Boolean expire(String key, Duration timeout) {
        synchronized (lock) {
            if (!alive(key)) {
                return false;
            }
            expiresAt.put(key, System.currentTimeMillis() + timeout.toMillis());
            return true;
        }
    }

    @Override
    public void afterPropertiesSet() {
    }

    private void setTtl(String key, Object[] args) {
        if (args.length == 4 && args[2] instanceof Number amount && args[3] instanceof TimeUnit unit) {
            expiresAt.put(key, System.currentTimeMillis() + unit.toMillis(amount.longValue()));
        } else if (args.length == 3 && args[2] instanceof Duration duration) {
            expiresAt.put(key, System.currentTimeMillis() + duration.toMillis());
        } else {
            expiresAt.remove(key);
        }
    }

    private boolean alive(String key) {
        Long deadline = expiresAt.get(key);
        if (deadline != null && deadline <= System.currentTimeMillis()) {
            store.remove(key);
            expiresAt.remove(key);
            return false;
        }
        return store.containsKey(key);
    }
}
