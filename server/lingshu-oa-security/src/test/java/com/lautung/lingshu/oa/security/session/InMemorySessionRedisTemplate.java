package com.lautung.lingshu.oa.security.session;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * {@code lingshu-oa-security} 单测专用的线程安全内存 {@link RedisTemplate}，支持原子 {@code SET NX}
 * 与 compare-and-delete Lua 释放脚本，用于模拟多实例共享 Redis 互斥域。
 */
public final class InMemorySessionRedisTemplate extends RedisTemplate<String, String> {

    private final Map<String, String> values = new ConcurrentHashMap<>();
    private final Map<String, Long> expiresAt = new ConcurrentHashMap<>();
    private final Object mutationLock = new Object();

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
                            return "InMemorySessionValueOperations";
                        }
                        throw new UnsupportedOperationException(name);
                    }
                    String key = String.valueOf(args[0]);
                    synchronized (mutationLock) {
                        return switch (name) {
                            case "get" -> alive(key) ? values.get(key) : null;
                            case "set" -> {
                                values.put(key, String.valueOf(args[1]));
                                applyTtl(key, args);
                                yield null;
                            }
                            case "setIfAbsent" -> {
                                if (alive(key)) {
                                    yield false;
                                }
                                values.put(key, String.valueOf(args[1]));
                                applyTtl(key, args);
                                yield true;
                            }
                            default -> throw new UnsupportedOperationException(name);
                        };
                    }
                });
    }

    @Override
    public Boolean hasKey(String key) {
        synchronized (mutationLock) {
            return alive(key);
        }
    }

    @Override
    public Boolean delete(String key) {
        synchronized (mutationLock) {
            boolean existed = alive(key);
            values.remove(key);
            expiresAt.remove(key);
            return existed;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
        synchronized (mutationLock) {
            String lua = script == null ? "" : script.getScriptAsString();
            if (lua.contains("redis.call('get', KEYS[1]) == ARGV[1]")
                    && lua.contains("redis.call('del', KEYS[1])")
                    && keys != null && !keys.isEmpty()
                    && args != null && args.length >= 1) {
                String key = keys.get(0);
                String expected = String.valueOf(args[0]);
                if (alive(key) && expected.equals(values.get(key))) {
                    delete(key);
                    return (T) Long.valueOf(1L);
                }
                return (T) Long.valueOf(0L);
            }
            throw new UnsupportedOperationException("Unsupported RedisScript: " + lua);
        }
    }

    @Override
    public void afterPropertiesSet() {
    }

    private boolean alive(String key) {
        Long deadline = expiresAt.get(key);
        if (deadline != null && deadline <= System.currentTimeMillis()) {
            values.remove(key);
            expiresAt.remove(key);
            return false;
        }
        return values.containsKey(key);
    }

    private void applyTtl(String key, Object[] args) {
        if (args.length == 4 && args[2] instanceof Number amount && args[3] instanceof TimeUnit unit) {
            expiresAt.put(key, System.currentTimeMillis() + unit.toMillis(amount.longValue()));
        } else if (args.length > 2 && args[2] instanceof Duration duration) {
            expiresAt.put(key, System.currentTimeMillis() + duration.toMillis());
        } else {
            expiresAt.remove(key);
        }
    }
}
