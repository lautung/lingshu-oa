package com.lautung.lingshu.oa.config.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.config.repository.ConfigRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysConfig;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 参数软删（PR #260 审查）：让出唯一键的更新失败时不得继续删行，且整个动作在事务内。
 * 分页筛选与键查重经 Repository 语义方法（#445，ADR 0086）。
 */
class SysConfigServiceImplTest {

    private final ConfigRepository configRepository = mock(ConfigRepository.class);

    private final RedisTemplate<String, String> redisTemplate = mock(RedisTemplate.class);

    private final SysConfigServiceImpl service =
            new SysConfigServiceImpl(configRepository, redisTemplate);

    @Test
    void removeConfigIsTransactionalAndStopsWhenReleaseUpdateAffectsNoRow() throws Exception {
        when(configRepository.getById(5L)).thenReturn(config(5L, "t252_key"));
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
        when(configRepository.getById(5L)).thenReturn(config(5L, "t252_key"));
        when(configRepository.updateById(any(SysConfig.class))).thenReturn(true);
        when(configRepository.removeById(5L)).thenReturn(true);

        service.removeConfig(5L);

        verify(configRepository).removeById(5L);
        verify(redisTemplate).delete("config:t252_key");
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
}
