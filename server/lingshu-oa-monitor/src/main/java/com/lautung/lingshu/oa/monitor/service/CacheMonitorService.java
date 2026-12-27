package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.security.cache.PermissionCacheKey;
import com.lautung.lingshu.oa.vo.monitor.CacheKeyPageVo;
import com.lautung.lingshu.oa.vo.monitor.CacheKeyVo;
import com.lautung.lingshu.oa.vo.monitor.CacheMonitorVo;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/**
 * 缓存监控与缓存列表（#237/#475，ADR 0060/0089）：
 *
 * <ul>
 *   <li>INFO：一次 {@code INFO} 取回后只解析 server/memory/clients/stats/keyspace 五段为
 *       字段，不整段回传；读不到时各段为空，不 500。</li>
 *   <li>列表：{@code SCAN}（不用 {@code KEYS}）+ 前缀白名单六个；对 {@code token:} / {@code satoken:}
 *       敏感前缀做不可逆脱敏后再按展示键去重并排序，最后按游标窗口切页（与在线列表同口径），
 *       单页上限 {@link #MAX_KEY_COUNT}（超界 201），每键附原键 TTL（秒，-1 无过期）。</li>
 *   <li>清理：单键删除只收 {@code perm:} 前缀，清空只收 {@code perm:cache:*}；
 *       其余前缀只读——禁止通过清理端点误删 Sa-Token 会话与令牌键（{@code token:*} / {@code satoken:*}）。</li>
 * </ul>
 */
@Service
public class CacheMonitorService {

    /** 缓存列表的浏览白名单（ADR 0060/0062，#353 切至 Sa-Token 键前缀）：六个前缀，空值或白名单外一律 201。 */
    static final Set<String> LIST_PREFIXES = Set.of(
            "perm:", "token:", "satoken:", "login:attempt:", "config:", "dict:");

    /** 敏感前缀：令牌/会话与刷新映射键禁止原样下发（#475，ADR 0089）。 */
    private static final List<String> SENSITIVE_NAMESPACES = List.of(
            "token:login:token-session:",
            "token:login:last-active:",
            "token:login:token:",
            "token:login:session:",
            "token:raw:temp-token:",
            "token:temp-token:",
            "satoken:refresh-pair:",
            "satoken:session-refresh:",
            "satoken:session-lock:user:",
            "satoken:refresh-lock:");

    private static final List<String> SCOPED_SENSITIVE_NAMESPACES = List.of(
            "token:login:safe:",
            "token:login:disable:");

    /** 单键删除的清理白名单：只允许权限缓存家族（perm:*），ADR 0060。 */
    static final String DELETE_PREFIX = "perm:";

    /**
     * 列表单页条数上限（超界 201，与 count&lt;1 同一条消息，对齐 #238 logs 上限先例）。
     * 取 1000 而非更小的轻量档：客户端删除键后会把 count 设成已累计行数、整段重读累计窗口，
     * 上限必须容纳窗口里的累计行数，太小会打断删除后重读路径；再大的浏览量走游标翻页。
     */
    static final long MAX_KEY_COUNT = 1000;

    private static final int SCAN_HINT = 200;

    private final RedisTemplate<String, String> redisTemplate;

    public CacheMonitorService(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public CacheMonitorVo info() {
        try {
            Properties info = redisTemplate.execute(
                    (RedisCallback<Properties>) connection -> connection.serverCommands().info());
            return parseInfo(info);
        } catch (RuntimeException e) {
            // INFO 读不到（Redis 抖动等）按分段降级处理：各段为空，不 500。
            return new CacheMonitorVo();
        }
    }

    public CacheKeyPageVo keys(String prefix, long cursor, long count) {
        if (!StringUtils.hasText(prefix) || !LIST_PREFIXES.contains(prefix)) {
            throw new BusinessException(201, "不支持的前缀");
        }
        if (cursor < 0) {
            throw new BusinessException(201, "游标不合法");
        }
        if (count < 1 || count > MAX_KEY_COUNT) {
            throw new BusinessException(201, "count 不合法");
        }
        Set<String> rawKeys = new TreeSet<>();
        try (Cursor<String> scanned = redisTemplate.scan(
                ScanOptions.scanOptions().match(prefix + "*").count(SCAN_HINT).build())) {
            while (scanned.hasNext()) {
                rawKeys.add(scanned.next());
            }
        }
        // 先按脱敏后的展示键去重并排序，再切分页窗口；TTL 仍查原键以保持准确（#475，ADR 0089）。
        Map<String, String> displayToRaw = new TreeMap<>();
        for (String rawKey : rawKeys) {
            displayToRaw.putIfAbsent(maskKey(rawKey), rawKey);
        }
        List<Map.Entry<String, String>> entries = new ArrayList<>(displayToRaw.entrySet());

        int from = (int) Math.min(cursor, entries.size());
        int to = (int) Math.min(from + count, entries.size());
        List<CacheKeyVo> keys = new ArrayList<>();
        for (Map.Entry<String, String> entry : entries.subList(from, to)) {
            keys.add(new CacheKeyVo(entry.getKey(), ttlOf(entry.getValue())));
        }
        long nextCursor = to < entries.size() ? to : 0L;
        return new CacheKeyPageVo(keys, nextCursor);
    }

    static String maskKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            return rawKey;
        }
        if (!rawKey.startsWith("token:") && !rawKey.startsWith("satoken:")) {
            return rawKey;
        }
        String namespace = resolveSensitiveNamespace(rawKey);
        return namespace + "****#" + fingerprintHex(rawKey);
    }

    private static String resolveSensitiveNamespace(String rawKey) {
        for (String scoped : SCOPED_SENSITIVE_NAMESPACES) {
            if (rawKey.startsWith(scoped)) {
                int nextColon = rawKey.indexOf(':', scoped.length());
                return nextColon >= 0 ? rawKey.substring(0, nextColon + 1) : scoped;
            }
        }
        for (String exact : SENSITIVE_NAMESPACES) {
            if (rawKey.startsWith(exact)) {
                return exact;
            }
        }
        int firstColon = rawKey.indexOf(':');
        int secondColon = rawKey.indexOf(':', firstColon + 1);
        return secondColon >= 0 ? rawKey.substring(0, secondColon + 1) : rawKey.substring(0, firstColon + 1);
    }

    private static String fingerprintHex(String rawKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(8);
            for (int i = 0; i < 4; i++) {
                hex.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                hex.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public void deleteKey(String key) {
        if (!StringUtils.hasText(key) || !key.startsWith(DELETE_PREFIX)) {
            throw new BusinessException(201, "只允许删除 perm: 前缀的键");
        }
        if (!Boolean.TRUE.equals(redisTemplate.delete(key))) {
            throw new BusinessException(201, "键不存在");
        }
    }

    public long clearPermissionCache() {
        Set<String> targets = new LinkedHashSet<>();
        try (Cursor<String> scanned = redisTemplate.scan(
                ScanOptions.scanOptions().match(PermissionCacheKey.PREFIX + "*").count(SCAN_HINT).build())) {
            while (scanned.hasNext()) {
                targets.add(scanned.next());
            }
        }
        if (targets.isEmpty()) {
            return 0L;
        }
        Long deleted = redisTemplate.delete(targets);
        return deleted == null ? 0L : deleted;
    }

    /** 驱动已把 INFO 拆成 {@code key:value}；这里只挑五段的字段，不做整段透传。 */
    private CacheMonitorVo parseInfo(Properties info) {
        CacheMonitorVo vo = new CacheMonitorVo();
        if (info == null || info.isEmpty()) {
            return vo;
        }
        CacheMonitorVo.Server server = new CacheMonitorVo.Server();
        server.setRedisVersion(info.getProperty("redis_version"));
        server.setUptimeSeconds(parseLong(info.getProperty("uptime_in_seconds")));
        vo.setServer(server);

        CacheMonitorVo.Memory memory = new CacheMonitorVo.Memory();
        memory.setUsedMemoryBytes(parseLong(info.getProperty("used_memory")));
        memory.setUsedMemoryHuman(info.getProperty("used_memory_human"));
        memory.setMaxMemoryBytes(parseLong(info.getProperty("maxmemory")));
        vo.setMemory(memory);

        CacheMonitorVo.Clients clients = new CacheMonitorVo.Clients();
        Long connected = parseLong(info.getProperty("connected_clients"));
        clients.setConnectedClients(connected == null ? null : connected.intValue());
        vo.setClients(clients);

        CacheMonitorVo.Stats stats = new CacheMonitorVo.Stats();
        stats.setKeyspaceHits(parseLong(info.getProperty("keyspace_hits")));
        stats.setKeyspaceMisses(parseLong(info.getProperty("keyspace_misses")));
        stats.setExpiredKeys(parseLong(info.getProperty("expired_keys")));
        vo.setStats(stats);

        List<CacheMonitorVo.KeyspaceDb> keyspace = new ArrayList<>();
        Map<String, CacheMonitorVo.KeyspaceDb> dbs = new LinkedHashMap<>();
        for (String name : info.stringPropertyNames()) {
            if (!name.startsWith("db") || name.length() < 3) {
                continue;
            }
            CacheMonitorVo.KeyspaceDb db = parseKeyspaceRow(name, info.getProperty(name));
            if (db != null) {
                dbs.put(name, db);
            }
        }
        dbs.keySet().stream().sorted().forEachOrdered(name -> keyspace.add(dbs.get(name)));
        vo.setKeyspace(keyspace);
        return vo;
    }

    private CacheMonitorVo.KeyspaceDb parseKeyspaceRow(String name, String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        CacheMonitorVo.KeyspaceDb db = new CacheMonitorVo.KeyspaceDb();
        db.setDb(name);
        for (String pair : value.split(",")) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String field = pair.substring(0, equals);
            String raw = pair.substring(equals + 1);
            switch (field) {
                case "keys" -> db.setKeys(parseLong(raw));
                case "expires" -> db.setExpires(parseLong(raw));
                case "avg_ttl" -> db.setAvgTtlMs(parseLong(raw));
                default -> {
                    // 未知子字段忽略。
                }
            }
        }
        return db;
    }

    /** 逐键 TTL（秒）：无过期 -1；扫描与读取之间键消失（-2）也归 -1，不外漏哨兵值。 */
    private Long ttlOf(String key) {
        try {
            Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
            if (ttl == null || ttl < 0) {
                return -1L;
            }
            return ttl;
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    private static Long parseLong(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
