package com.lautung.lingshu.oa.security.cache;

/**
 * 权限缓存键的唯一构造点（#237/#476，ADR 0060）：{@code perm:cache:<username>}。
 *
 * <p>写（{@code IndexController}）、读与失效（{@code PermissionCacheInvalidator}）共用，
 * 缓存列表页也按这个前缀浏览与清理；所有操作均收敛在 {@code perm:cache:} 命名空间内，
 * 不再触碰裸 username 键。
 */
public final class PermissionCacheKey {

    public static final String PREFIX = "perm:cache:";

    private PermissionCacheKey() {
    }

    public static String of(String username) {
        return PREFIX + username;
    }

    /** 缓存列表页的浏览/清理白名单以这个前缀判断「是不是权限缓存键」。 */
    public static boolean isPermissionCacheKey(String key) {
        return key != null && key.startsWith(PREFIX);
    }
}
