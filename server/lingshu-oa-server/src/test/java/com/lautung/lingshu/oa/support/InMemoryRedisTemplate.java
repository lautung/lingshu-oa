package com.lautung.lingshu.oa.support;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisServerCommands;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.connection.SetCondition;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.core.types.Expiration;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 合同测试共用的内存 Redis：值、hash、TTL、SET NX EX 与 SCAN 都能工作。
 *
 * <p>ADR 0060 之后每次认证请求都会走会话节流（{@code SET NX EX 60} + {@code HSET}），
 * 只有值操作的旧 fake 会抛 {@code UnsupportedOperationException}。这里把同一份实现给所有
 * {@code @SpringBootTest} 使用，避免每个套件各抄一份互不兼容的代理。
 *
 * <p>#237 补齐缓存监控面需要的三块：{@code getExpire}（缓存列表逐键 TTL）、
 * {@code execute(RedisCallback)} 与连接级 {@code serverCommands().info()}（INFO 五段，
 * 测试用 {@code setInfo} 注入形状）、{@code clear} 一并复位 INFO。
 *
 * <p>#527：与
 * {@code server/lingshu-oa-security/src/test/java/com/lautung/lingshu/oa/security/InMemoryRedisTemplate.java}
 * 是两份独立夹具（security 模块不依赖 server，不为共享测试夹具拆 test-jar）；修改 TTL / SET NX /
 * INCR 等语义时两处同步核对，至少保持本类的完整实现覆盖安全侧所需的并发语义。
 */
public class InMemoryRedisTemplate extends RedisTemplate<String, String> {

    private final Map<String, String> values = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> hashes = new ConcurrentHashMap<>();
    private final Map<String, Long> expiresAt = new ConcurrentHashMap<>();
    private final Properties infoProperties = new Properties();
    private final Object mutationLock = new Object();

    public void clear() {
        synchronized (mutationLock) {
            values.clear();
            hashes.clear();
            expiresAt.clear();
            infoProperties.clear();
        }
    }

    /** 注入 {@code INFO} 的解析后形状（驱动语义：仅 {@code key:value} 行，无段头）。 */
    public void setInfo(Properties info) {
        infoProperties.clear();
        if (info != null) {
            infoProperties.putAll(info);
        }
    }

    /** 按 INFO 原文形状注入（{@code key:value} 行，{@code # 段头} 与空行被忽略）。 */
    public void setInfoText(String infoText) {
        Properties parsed = new Properties();
        if (infoText != null) {
            for (String line : infoText.split("\\r?\\n")) {
                String trimmed = line.trim();
                int separator = trimmed.indexOf(':');
                if (trimmed.isEmpty() || trimmed.startsWith("#") || separator <= 0) {
                    continue;
                }
                parsed.setProperty(trimmed.substring(0, separator), trimmed.substring(separator + 1));
            }
        }
        setInfo(parsed);
    }

    /** 剩余 TTL；没有设置过期时间时返回 null，已过期返回 {@link Duration#ZERO}。 */
    public Duration ttl(String key) {
        if (!alive(key)) {
            return Duration.ZERO;
        }
        Long deadline = expiresAt.get(key);
        if (deadline == null) {
            return null;
        }
        return Duration.ofMillis(Math.max(0L, deadline - System.currentTimeMillis()));
    }

    public Set<String> keys(String pattern) {
        return matching(pattern);
    }

    @Override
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
                    if ("multiGet".equals(name)) {
                        synchronized (mutationLock) {
                            Collection<?> rawKeys = (Collection<?>) args[0];
                            List<String> result = new ArrayList<>(rawKeys.size());
                            for (Object item : rawKeys) {
                                String k = String.valueOf(item);
                                result.add(alive(k) ? values.get(k) : null);
                            }
                            return result;
                        }
                    }
                    String key = String.valueOf(args[0]);
                    switch (name) {
                        case "set" -> {
                            synchronized (mutationLock) {
                                values.put(key, String.valueOf(args[1]));
                                applyTtl(key, args.length == 4
                                        ? new Ttl(args[2], args[3]) : (args.length > 2 ? args[2] : null));
                                return null;
                            }
                        }
                        case "setIfAbsent" -> {
                            synchronized (mutationLock) {
                                if (alive(key)) {
                                    return false;
                                }
                                values.put(key, String.valueOf(args[1]));
                                applyTtl(key, args.length == 4
                                        ? new Ttl(args[2], args[3]) : (args.length > 2 ? args[2] : null));
                                return true;
                            }
                        }
                        case "get" -> {
                            synchronized (mutationLock) {
                                return alive(key) ? values.get(key) : null;
                            }
                        }
                        case "increment" -> {
                            synchronized (mutationLock) {
                                long delta = args.length > 1 && args[1] instanceof Number number
                                        ? number.longValue() : 1L;
                                boolean present = alive(key);
                                long base = present ? Long.parseLong(values.get(key)) : 0L;
                                long next = base + delta;
                                values.put(key, String.valueOf(next));
                                if (!present) {
                                    expiresAt.remove(key);
                                }
                                return next;
                            }
                        }
                        case "toString" -> {
                            return "InMemoryValueOperations";
                        }
                        default -> throw new UnsupportedOperationException(name);
                    }
                });
    }

    @Override
    @SuppressWarnings("unchecked")
    public <HK, HV> HashOperations<String, HK, HV> opsForHash() {
        return (HashOperations<String, HK, HV>) Proxy.newProxyInstance(
                HashOperations.class.getClassLoader(),
                new Class<?>[]{HashOperations.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (args == null || args.length == 0) {
                        if ("toString".equals(name)) {
                            return "InMemoryHashOperations";
                        }
                        throw new UnsupportedOperationException(name);
                    }
                    if ("multiGet".equals(name)) {
                        synchronized (mutationLock) {
                            Collection<?> rawKeys = (Collection<?>) args[0];
                            List<String> result = new ArrayList<>(rawKeys.size());
                            for (Object item : rawKeys) {
                                String k = String.valueOf(item);
                                result.add(alive(k) ? values.get(k) : null);
                            }
                            return result;
                        }
                    }
                    String key = String.valueOf(args[0]);
                    switch (name) {
                        case "putAll" -> {
                            Map<String, String> target =
                                    hashes.computeIfAbsent(key, ignored -> new ConcurrentHashMap<>());
                            ((Map<Object, Object>) args[1]).forEach(
                                    (field, value) -> target.put(String.valueOf(field), String.valueOf(value)));
                            return null;
                        }
                        case "put" -> {
                            hashes.computeIfAbsent(key, ignored -> new ConcurrentHashMap<>())
                                    .put(String.valueOf(args[1]), String.valueOf(args[2]));
                            return null;
                        }
                        case "putIfAbsent" -> {
                            Map<String, String> target =
                                    hashes.computeIfAbsent(key, ignored -> new ConcurrentHashMap<>());
                            if (target.containsKey(String.valueOf(args[1]))) {
                                return false;
                            }
                            target.put(String.valueOf(args[1]), String.valueOf(args[2]));
                            return true;
                        }
                        case "get" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target == null ? null : target.get(String.valueOf(args[1]));
                        }
                        case "entries" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target == null ? Map.of() : new LinkedHashMap<>(target);
                        }
                        case "hasKey" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target != null && target.containsKey(String.valueOf(args[1]));
                        }
                        case "delete" -> {
                            Map<String, String> target = hashes.get(key);
                            if (target == null) {
                                return 0L;
                            }
                            long removed = args.length > 1 && args[1] instanceof Object[] fields
                                    ? deleteFields(target, fields)
                                    : target.size();
                            return removed;
                        }
                        case "size" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target == null ? 0L : (long) target.size();
                        }
                        case "keys" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target == null ? Set.of() : Set.copyOf(target.keySet());
                        }
                        case "values" -> {
                            Map<String, String> target = alive(key) ? hashes.get(key) : null;
                            return target == null ? List.of() : List.copyOf(target.values());
                        }
                        case "toString" -> {
                            return "InMemoryHashOperations";
                        }
                        default -> throw new UnsupportedOperationException(name);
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
            hashes.remove(key);
            expiresAt.remove(key);
            return existed;
        }
    }

    @Override
    public Long delete(Collection<String> keys) {
        synchronized (mutationLock) {
            long removed = 0;
            for (String key : keys) {
                if (Boolean.TRUE.equals(delete(key))) {
                    removed += 1;
                }
            }
            return removed;
        }
    }

    @Override
    public Boolean expire(String key, long timeout, TimeUnit unit) {
        synchronized (mutationLock) {
            if (!alive(key)) {
                return false;
            }
            expiresAt.put(key, System.currentTimeMillis() + unit.toMillis(timeout));
            return true;
        }
    }

    @Override
    public Boolean expire(String key, Duration timeout) {
        synchronized (mutationLock) {
            if (!alive(key)) {
                return false;
            }
            expiresAt.put(key, System.currentTimeMillis() + timeout.toMillis());
            return true;
        }
    }

    @Override
    public Cursor<String> scan(ScanOptions options) {
        String pattern = options == null ? "*" : options.getPattern();
        return cursor(new ArrayList<>(matching(pattern == null ? "*" : pattern)));
    }

    @Override
    public Long getExpire(String key, TimeUnit unit) {
        synchronized (mutationLock) {
            Long deadline = expiresAt.get(key);
            if (deadline != null && deadline <= System.currentTimeMillis()) {
                values.remove(key);
                hashes.remove(key);
                expiresAt.remove(key);
                return -2L;
            }
            if (!values.containsKey(key) && !hashes.containsKey(key)) {
                return -2L;
            }
            if (deadline == null) {
                return -1L;
            }
            long remainingMillis = Math.max(0L, deadline - System.currentTimeMillis());
            return unit.convert(remainingMillis, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public <T> T execute(RedisCallback<T> callback) {
        return callback.doInRedis(newConnectionProxy());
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
            throw new UnsupportedOperationException("Unsupported RedisScript in InMemoryRedisTemplate: " + lua);
        }
    }

    public RedisConnection newConnectionProxy() {
        return (RedisConnection) Proxy.newProxyInstance(
                RedisConnection.class.getClassLoader(),
                new Class<?>[]{RedisConnection.class},
                new ConnectionInvocationHandler());
    }

    private final class ConnectionInvocationHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "serverCommands":
                    return serverCommands();
                case "stringCommands":
                case "keyCommands":
                    return proxy;
                case "close":
                    return null;
                case "isClosed":
                case "isQueueing":
                case "isPipelined":
                    return false;
                case "toString":
                    return "InMemoryRedisConnection";
                case "get": {
                    String k = utf8((byte[]) args[0]);
                    if (!alive(k)) {
                        return null;
                    }
                    String v = values.get(k);
                    return v == null ? null : v.getBytes(StandardCharsets.UTF_8);
                }
                case "set":
                    return handleByteSet(args);
                case "setEx": {
                    String k = utf8((byte[]) args[0]);
                    long seconds = ((Number) args[1]).longValue();
                    String v = utf8((byte[]) args[2]);
                    values.put(k, v);
                    expiresAt.put(k, System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(seconds));
                    return true;
                }
                case "del":
                    return handleByteDel(args);
                case "exists":
                    return handleByteExists(args);
                case "expire": {
                    String k = utf8((byte[]) args[0]);
                    if (args[1] instanceof Duration d) {
                        return expire(k, d);
                    }
                    long seconds = ((Number) args[1]).longValue();
                    return expire(k, seconds, TimeUnit.SECONDS);
                }
                case "pExpire": {
                    String k = utf8((byte[]) args[0]);
                    if (args[1] instanceof Duration d) {
                        return expire(k, d);
                    }
                    long millis = ((Number) args[1]).longValue();
                    return expire(k, millis, TimeUnit.MILLISECONDS);
                }
                case "ttl": {
                    String k = utf8((byte[]) args[0]);
                    TimeUnit unit = args.length > 1 && args[1] instanceof TimeUnit u ? u : TimeUnit.SECONDS;
                    return getExpire(k, unit);
                }
                case "pTtl": {
                    String k = utf8((byte[]) args[0]);
                    TimeUnit unit = args.length > 1 && args[1] instanceof TimeUnit u ? u : TimeUnit.MILLISECONDS;
                    return getExpire(k, unit);
                }
                case "scan": {
                    ScanOptions options = (ScanOptions) args[0];
                    String pattern = options == null || options.getPattern() == null ? "*" : options.getPattern();
                    List<byte[]> bytes = new ArrayList<>();
                    for (String k : matching(pattern)) {
                        bytes.add(k.getBytes(StandardCharsets.UTF_8));
                    }
                    return cursor(bytes);
                }
                default:
                    if (method.isDefault()) {
                        return InvocationHandler.invokeDefault(proxy, method, args);
                    }
                    throw new UnsupportedOperationException(name);
            }
        }
    }

    private Boolean handleByteSet(Object[] args) {
        String k = utf8((byte[]) args[0]);
        String v = utf8((byte[]) args[1]);
        if (args.length == 2) {
            values.put(k, v);
            expiresAt.remove(k);
            return true;
        }
        Expiration expiration = null;
        boolean requirePresent = false;
        boolean requireAbsent = false;
        for (int i = 2; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Expiration exp) {
                expiration = exp;
            } else if (arg instanceof RedisStringCommands.SetOption opt) {
                requirePresent = opt == RedisStringCommands.SetOption.SET_IF_PRESENT;
                requireAbsent = opt == RedisStringCommands.SetOption.SET_IF_ABSENT;
            } else if (arg instanceof SetCondition cond) {
                requirePresent = SetCondition.ifPresent().equals(cond);
                requireAbsent = SetCondition.ifAbsent().equals(cond);
            }
        }
        if (requirePresent && !alive(k)) {
            return false;
        }
        if (requireAbsent && alive(k)) {
            return false;
        }
        values.put(k, v);
        if (expiration != null) {
            if (expiration.isPersistent()) {
                expiresAt.remove(k);
            } else if (!expiration.isKeepTtl()) {
                expiresAt.put(k, System.currentTimeMillis() + expiration.getExpirationTimeInMilliseconds());
            }
        } else if (!requirePresent) {
            expiresAt.remove(k);
        }
        return true;
    }

    private Long handleByteDel(Object[] args) {
        long removed = 0;
        if (args != null && args.length > 0) {
            if (args[0] instanceof byte[][] multi) {
                for (byte[] key : multi) {
                    if (Boolean.TRUE.equals(delete(utf8(key)))) {
                        removed++;
                    }
                }
            } else if (args[0] instanceof byte[] single) {
                if (Boolean.TRUE.equals(delete(utf8(single)))) {
                    removed++;
                }
            }
        }
        return removed;
    }

    private Object handleByteExists(Object[] args) {
        if (args[0] instanceof byte[] single) {
            return alive(utf8(single));
        }
        long count = 0;
        if (args[0] instanceof byte[][] multi) {
            for (byte[] key : multi) {
                if (alive(utf8(key))) {
                    count++;
                }
            }
        }
        return count;
    }

    private static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Object serverCommands() {
        return Proxy.newProxyInstance(
                RedisServerCommands.class.getClassLoader(),
                new Class<?>[]{RedisServerCommands.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("info".equals(name)) {
                        Properties snapshot = new Properties();
                        snapshot.putAll(infoProperties);
                        return snapshot;
                    }
                    if ("toString".equals(name)) {
                        return "InMemoryRedisServerCommands";
                    }
                    throw new UnsupportedOperationException(name);
                });
    }

    /** 直接删字段的 Redis 语义；本 fake 只支持 {@code delete(key, Object... fields)} 的常见形状。 */
    private static long deleteFields(Map<String, String> target, Object[] fields) {
        long removed = 0;
        for (Object field : fields) {
            if (target.remove(String.valueOf(field)) != null) {
                removed += 1;
            }
        }
        return removed;
    }

    private boolean alive(String key) {
        synchronized (mutationLock) {
            Long deadline = expiresAt.get(key);
            if (deadline != null && deadline <= System.currentTimeMillis()) {
                values.remove(key);
                hashes.remove(key);
                expiresAt.remove(key);
                return false;
            }
            return values.containsKey(key) || hashes.containsKey(key);
        }
    }

    private Set<String> matching(String pattern) {
        Pattern glob = glob(pattern);
        Set<String> matched = new java.util.LinkedHashSet<>();
        for (String key : values.keySet()) {
            if (alive(key) && glob.matcher(key).matches()) {
                matched.add(key);
            }
        }
        for (String key : hashes.keySet()) {
            if (alive(key) && glob.matcher(key).matches()) {
                matched.add(key);
            }
        }
        return matched;
    }

    private void applyTtl(String key, Object ttl) {
        if (ttl == null) {
            expiresAt.remove(key);
            return;
        }
        if (ttl instanceof Ttl custom
                && custom.amount() instanceof Number amount
                && custom.unit() instanceof TimeUnit unit) {
            expiresAt.put(key, System.currentTimeMillis() + unit.toMillis(amount.longValue()));
        } else if (ttl instanceof Duration duration) {
            expiresAt.put(key, System.currentTimeMillis() + duration.toMillis());
        } else if (ttl instanceof Expiration expiration) {
            expiresAt.put(key, System.currentTimeMillis() + expiration.getExpirationTimeInMilliseconds());
        }
    }

    private record Ttl(Object amount, Object unit) {
    }

    private static Pattern glob(String pattern) {
        StringBuilder regex = new StringBuilder("^");
        for (char character : pattern.toCharArray()) {
            switch (character) {
                case '*' -> regex.append(".*");
                case '?' -> regex.append('.');
                case '.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '[', ']', '\\' ->
                        regex.append('\\').append(character);
                default -> regex.append(character);
            }
        }
        return Pattern.compile(regex.append('$').toString());
    }

    private static <T> Cursor<T> cursor(List<T> items) {
        Iterator<T> iterator = items.iterator();
        return new Cursor<>() {
            private boolean closed;

            @Override
            public CursorId getId() {
                return null;
            }

            @Override
            public long getCursorId() {
                return 0;
            }

            @Override
            public boolean isClosed() {
                return closed;
            }

            @Override
            public long getPosition() {
                return 0;
            }

            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public T next() {
                return iterator.next();
            }

            @Override
            public void remove() {
                throw new UnsupportedOperationException("remove");
            }

            @Override
            public void close() {
                closed = true;
            }
        };
    }

    @Override
    public void afterPropertiesSet() {
    }
}
