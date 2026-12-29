package com.lautung.lingshu.oa.config.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.config.repository.ConfigRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.Cursor.CursorId;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 参数软删（PR #260 审查）：让出唯一键的更新失败时不得继续删行，且整个动作在事务内。
 * 分页筛选与键查重经 Repository 语义方法（#445，ADR 0086）。
 * 读缓存 TTL、提交后失效与联合类型校验（#483）。
 */
class SysConfigServiceImplTest {

    private final ConfigRepository configRepository = mock(ConfigRepository.class);

    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, String> redisTemplate = mock(RedisTemplate.class);

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);

    private final SysConfigServiceImpl service =
            new SysConfigServiceImpl(configRepository, redisTemplate);

    @BeforeEach
    void setUpRedis() {
        when(redisTemplate.opsForValue()).thenReturn(values);
    }

    @AfterEach
    void clearTransactionSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void removeConfigIsTransactionalAndStopsWhenReleaseUpdateAffectsNoRow() throws Exception {
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(config(5L, "t252_key")));
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.removeConfig(5L));

        assertEquals(201, error.getCode());
        assertEquals("参数不存在", error.getMsg());
        verify(configRepository, never()).removeById(any(java.io.Serializable.class));
        assertNotNull(SysConfigServiceImpl.class.getMethod("removeConfig", Long.class)
                .getAnnotation(Transactional.class));
    }

    @Test
    void removeConfigDeletesWhenReleaseUpdateSucceeds() {
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(config(5L, "t252_key")));
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(true);
        when(configRepository.removeById(5L)).thenReturn(true);

        service.removeConfig(5L);

        verify(configRepository).removeById(5L);
        verify(redisTemplate).delete("config:t252_key");
    }

    @Test
    void getValueCachesLoadedConfigWithTtl() {
        when(values.get("config:t252_key")).thenReturn(null);
        when(configRepository.findByKey("t252_key")).thenReturn(Optional.of(config(1L, "t252_key")));

        assertEquals("value", service.getValue("t252_key"));

        verify(values).set("config:t252_key", "value", Duration.ofHours(1));
    }

    @Test
    void saveConfigInvalidatesOldCacheKeyAfterCommit() {
        SysConfig config = config(null, "t252_new");
        when(configRepository.existsByKey("t252_new", null)).thenReturn(false);
        when(configRepository.save(config)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.saveConfig(config);

        verify(redisTemplate, never()).delete("config:t252_new");
        triggerAfterCommit();
        verify(redisTemplate).delete("config:t252_new");
    }

    @Test
    void updateConfigDefersInvalidationOfOldAndNewKeysUntilAfterCommit() {
        SysConfig existing = config(5L, "t252_old");
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(configRepository.existsByKey("t252_new", 5L)).thenReturn(false);
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(true);

        SysConfig update = new SysConfig();
        update.setId(5L);
        update.setConfigKey("t252_new");

        TransactionSynchronizationManager.initSynchronization();
        service.updateConfig(update);

        verify(redisTemplate, never()).delete("config:t252_old");
        verify(redisTemplate, never()).delete("config:t252_new");
        triggerAfterCommit();
        verify(redisTemplate).delete("config:t252_old");
        verify(redisTemplate).delete("config:t252_new");
    }

    @Test
    void removeConfigDefersInvalidationUntilAfterCommit() {
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(config(5L, "t252_key")));
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(true);
        when(configRepository.removeById(5L)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.removeConfig(5L);

        verify(redisTemplate, never()).delete("config:t252_key");
        triggerAfterCommit();
        verify(redisTemplate).delete("config:t252_key");
    }

    @Test
    void refreshCacheDeduplicatesScannedKeysWithSet() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(List.of("config:a", "config:a", "config:b")));
        when(redisTemplate.delete(any(Collection.class))).thenReturn(2L);

        assertEquals(2L, service.refreshCache());

        verify(redisTemplate).delete(argThat((Collection<String> keys) ->
                keys instanceof Set && keys.size() == 2
                        && keys.containsAll(List.of("config:a", "config:b"))));
    }

    @Test
    void saveConfigRejectsDuplicateKeyBeforeWriting() {
        when(configRepository.existsByKey("t252_dup", null)).thenReturn(true);
        SysConfig config = config(null, "t252_dup");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.saveConfig(config));

        assertEquals(201, error.getCode());
        assertEquals("参数键已存在", error.getMsg());
        verify(configRepository, never()).save(any(SysConfig.class));
    }

    @Test
    void pageConfigsDelegatesFiltersAndPageToRepository() {
        Page<SysConfig> page = new Page<>(1, 10);
        Page<SysConfig> expected = new Page<>(1, 10, 1);
        expected.setRecords(List.of(config(1L, "t252_page")));
        when(configRepository.pageByFilter(page, "t252_", "参数")).thenReturn(expected);

        assertSame(expected, service.pageConfigs(page, "t252_", "参数"));
    }

    @Test
    void updateConfigValidatesStoredValueWhenOnlyValueTypeChanges() {
        SysConfig existing = config(5L, "t252_type_change");
        existing.setValueType(SysConfig.TYPE_STRING);
        existing.setConfigValue("not-a-number");
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));

        SysConfig updateNumber = new SysConfig();
        updateNumber.setId(5L);
        updateNumber.setValueType(SysConfig.TYPE_NUMBER);

        BusinessException numberErr = assertThrows(BusinessException.class,
                () -> service.updateConfig(updateNumber));
        assertEquals(201, numberErr.getCode());
        assertEquals("数字类型的参数值必须是数字", numberErr.getMsg());

        SysConfig updateBool = new SysConfig();
        updateBool.setId(5L);
        updateBool.setValueType(SysConfig.TYPE_BOOLEAN);

        BusinessException boolErr = assertThrows(BusinessException.class,
                () -> service.updateConfig(updateBool));
        assertEquals(201, boolErr.getCode());
        assertEquals("布尔类型的参数值只能是 true 或 false", boolErr.getMsg());
        verify(configRepository, never()).updateById(any(SysConfig.class));
    }

    @Test
    void updateConfigAllowsTypeChangeWhenStoredValueMatchesNewType() {
        SysConfig existing = config(5L, "t252_type_ok");
        existing.setValueType(SysConfig.TYPE_STRING);
        existing.setConfigValue("42.5");
        when(configRepository.lockByIdForUpdate(5L)).thenReturn(Optional.of(existing));
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(true);

        SysConfig update = new SysConfig();
        update.setId(5L);
        update.setValueType("NUMBER");

        service.updateConfig(update);

        verify(configRepository).updateById(update);
        assertEquals(SysConfig.TYPE_NUMBER, update.getValueType());
    }

    @Test
    void saveConfigAndGetValueTrimKeysAndRejectBlankConfigName() {
        SysConfig blankName = config(null, "t252_blank_name");
        blankName.setConfigName("   ");
        BusinessException nameErr = assertThrows(BusinessException.class,
                () -> service.saveConfig(blankName));
        assertEquals(201, nameErr.getCode());
        assertEquals("参数名称不能为空", nameErr.getMsg());

        SysConfig padded = config(null, " t252_padded ");
        padded.setConfigName(" 边界名称 ");
        padded.setRemark(" 边界备注 ");
        when(configRepository.existsByKey("t252_padded", null)).thenReturn(false);
        when(configRepository.save(padded)).thenReturn(true);

        service.saveConfig(padded);

        assertEquals("t252_padded", padded.getConfigKey());
        assertEquals("边界名称", padded.getConfigName());
        assertEquals("边界备注", padded.getRemark());
        verify(redisTemplate).delete("config:t252_padded");

        when(values.get("config:t252_padded")).thenReturn("value");
        assertEquals("value", service.getValue(" t252_padded "));
    }

    private static SysConfig config(Long id, String key) {
        SysConfig config = new SysConfig();
        config.setId(id);
        config.setConfigKey(key);
        config.setConfigValue("value");
        config.setConfigName("t252 参数");
        config.setValueType(SysConfig.TYPE_STRING);
        config.setBuiltin(SysConfig.BUILTIN_NO);
        return config;
    }

    private static void triggerAfterCommit() {
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
    }

    private static Cursor<String> cursorOf(List<String> items) {
        Iterator<String> iterator = items.iterator();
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
            public String next() {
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
}
