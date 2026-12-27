package com.lautung.lingshu.oa.monitor.service;

import com.lautung.lingshu.oa.vo.monitor.CacheKeyPageVo;
import com.lautung.lingshu.oa.vo.monitor.CacheKeyVo;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CacheMonitorServiceTest {

    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, String> redisTemplate = mock(RedisTemplate.class);
    private final CacheMonitorService service = new CacheMonitorService(redisTemplate);

    @Test
    void masksTokenAndSatokenKeysWithoutExposingRawCredentialsAndPreservesRawKeyTtlLookup() {
        List<String> tokenKeys = List.of(
                "token:login:token:secret-access-123456",
                "token:login:token-session:secret-access-123456",
                "token:login:last-active:secret-access-123456",
                "token:login:safe:important:secret-access-123456",
                "token:login:disable:login:42",
                "token:login:session:42",
                "token:temp-token:secret-refresh-7890",
                "token:raw:temp-token:42",
                "token:login:token:colon:part",
                "token:bareSecret");
        List<String> satokenKeys = List.of(
                "satoken:refresh-pair:secret-refresh-7890",
                "satoken:session-refresh:session-id-99",
                "satoken:session-lock:user:42",
                "satoken:refresh-lock:secret-refresh-7890",
                "satoken:custom:inner:secret");

        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(tokenKeys))
                .thenReturn(cursorOf(satokenKeys));
        when(redisTemplate.getExpire("token:login:token:secret-access-123456", TimeUnit.SECONDS)).thenReturn(7100L);
        when(redisTemplate.getExpire("token:temp-token:secret-refresh-7890", TimeUnit.SECONDS)).thenReturn(604000L);
        when(redisTemplate.getExpire("satoken:refresh-pair:secret-refresh-7890", TimeUnit.SECONDS)).thenReturn(604000L);

        CacheKeyPageVo tokenPage = service.keys("token:", 0, 100);
        assertEquals(tokenKeys.size(), tokenPage.getKeys().size());
        assertEquals(0L, tokenPage.getNextCursor());

        for (CacheKeyVo vo : tokenPage.getKeys()) {
            String masked = vo.getKey();
            assertTrue(masked.startsWith("token:"), "应保留前缀 token:: " + masked);
            assertTrue(masked.matches(".+\\*\\*\\*\\*#[0-9a-f]{8}$"), "应采用 ****#<8位hex> 脱敏格式: " + masked);
            assertFalse(masked.contains("secret-access-123456"), "不得包含完整 access 令牌: " + masked);
            assertFalse(masked.contains("secret-refresh-7890"), "不得包含完整 refresh 令牌: " + masked);
            assertFalse(masked.contains("colon"), "带冒号令牌不得泄露片段: " + masked);
            assertFalse(masked.contains("bareSecret"), "单段键不得泄露明文: " + masked);
            assertFalse(masked.endsWith(":42"), "会话/禁用键不得暴露原样尾段: " + masked);
        }

        assertTrue(tokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("token:login:token:****#") && Long.valueOf(7100L).equals(vo.getTtl())));
        assertTrue(tokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("token:temp-token:****#") && Long.valueOf(604000L).equals(vo.getTtl())));
        assertTrue(tokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("token:login:safe:important:****#")));

        CacheKeyPageVo satokenPage = service.keys("satoken:", 0, 100);
        assertEquals(satokenKeys.size(), satokenPage.getKeys().size());
        for (CacheKeyVo vo : satokenPage.getKeys()) {
            String masked = vo.getKey();
            assertTrue(masked.startsWith("satoken:"), "应保留前缀 satoken:: " + masked);
            assertTrue(masked.matches(".+\\*\\*\\*\\*#[0-9a-f]{8}$"), "应采用 ****#<8位hex> 脱敏格式: " + masked);
            assertFalse(masked.contains("secret-refresh-7890"), "不得包含完整 refresh 令牌: " + masked);
            assertFalse(masked.contains("session-id-99"), "不得包含原始 sessionId: " + masked);
            assertFalse(masked.contains("inner:secret"), "不得泄露尾部段: " + masked);
        }
        assertTrue(satokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("satoken:refresh-pair:****#") && Long.valueOf(604000L).equals(vo.getTtl())));
        assertTrue(satokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("satoken:session-refresh:****#")));
        assertTrue(satokenPage.getKeys().stream().anyMatch(
                vo -> vo.getKey().startsWith("satoken:session-lock:user:****#")));
    }

    @Test
    void deduplicatesDuplicateScanKeysAndPaginatesConsistentlyAcrossPages() {
        List<String> scanWithDuplicates = List.of(
                "token:login:token:t-alpha",
                "token:login:token:t-alpha",
                "token:login:token:t-beta",
                "token:login:token:t-gamma",
                "token:login:token:t-beta");
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(scanWithDuplicates))
                .thenReturn(cursorOf(scanWithDuplicates));

        CacheKeyPageVo page1 = service.keys("token:", 0, 2);
        CacheKeyPageVo page2 = service.keys("token:", page1.getNextCursor(), 2);

        assertEquals(2, page1.getKeys().size());
        assertEquals(2L, page1.getNextCursor());
        assertEquals(1, page2.getKeys().size());
        assertEquals(0L, page2.getNextCursor());

        List<String> allKeys = new ArrayList<>();
        page1.getKeys().forEach(k -> allKeys.add(k.getKey()));
        page2.getKeys().forEach(k -> allKeys.add(k.getKey()));
        assertEquals(3, allKeys.size());
        assertEquals(3, new HashSet<>(allKeys).size(), "分页合并后不应含重复键");
        for (String masked : allKeys) {
            verify(redisTemplate, never()).getExpire(masked, TimeUnit.SECONDS);
        }
    }

    @Test
    void keepsNonSensitivePrefixesUnmaskedAndDeduplicated() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(List.of("perm:cache:admin", "perm:cache:admin", "perm:cache:alice")))
                .thenReturn(cursorOf(List.of("login:attempt:admin")))
                .thenReturn(cursorOf(List.of("config:sys.account.registerUser")))
                .thenReturn(cursorOf(List.of("dict:sys_notice_type")));

        CacheKeyPageVo permPage = service.keys("perm:", 0, 100);
        assertEquals(List.of("perm:cache:admin", "perm:cache:alice"),
                permPage.getKeys().stream().map(CacheKeyVo::getKey).toList());

        assertEquals(List.of("login:attempt:admin"),
                service.keys("login:attempt:", 0, 100).getKeys().stream().map(CacheKeyVo::getKey).toList());
        assertEquals(List.of("config:sys.account.registerUser"),
                service.keys("config:", 0, 100).getKeys().stream().map(CacheKeyVo::getKey).toList());
        assertEquals(List.of("dict:sys_notice_type"),
                service.keys("dict:", 0, 100).getKeys().stream().map(CacheKeyVo::getKey).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void clearPermissionCacheDeduplicatesDuplicateScanKeysBeforeDeleting() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(List.of("perm:cache:alice", "perm:cache:bob", "perm:cache:alice")));
        when(redisTemplate.delete(anyCollection())).thenReturn(2L);

        long deleted = service.clearPermissionCache();

        assertEquals(2L, deleted);
        var targetsCaptor = forClass((Class<Collection<String>>) (Class<?>) Collection.class);
        verify(redisTemplate).delete(targetsCaptor.capture());
        Collection<String> targets = targetsCaptor.getValue();
        assertEquals(2, targets.size(), "clearPermissionCache 应对 SCAN 重复键去重后再删除");
        assertEquals(Set.of("perm:cache:alice", "perm:cache:bob"), Set.copyOf(targets));
    }

    private static Cursor<String> cursorOf(List<String> keys) {
        Iterator<String> iterator = keys.iterator();
        return new Cursor<>() {
            private boolean closed;

            @Override
            public CursorId getId() {
                return CursorId.initial();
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
            public String next() {
                return iterator.next();
            }

            @Override
            public void remove() {
                throw new UnsupportedOperationException();
            }

            @Override
            public void close() {
                closed = true;
            }
        };
    }
}
