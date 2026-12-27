package com.lautung.lingshu.oa.config.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.config.cache.ConfigCacheKey;
import com.lautung.lingshu.oa.config.repository.ConfigRepository;
import com.lautung.lingshu.oa.config.service.ConfigReader;
import com.lautung.lingshu.oa.config.service.SysConfigService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysConfig;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 参数服务实现（#252，ADR 0062）：库是真相，{@code config:} 键只是读缓存。
 *
 * <p>读端口先命中缓存、未命中查库并回填（带 TTL）；写动作在事务提交后按 key 失效，
 * 手动刷新用 {@code SCAN} 去重清掉全部 {@code config:} 键（不用 {@code KEYS}）。
 * 内置项按库里的行判定保护。
 */
@Service
public class SysConfigServiceImpl implements SysConfigService, ConfigReader {

    private static final Set<String> VALUE_TYPES = Set.of(
            SysConfig.TYPE_STRING, SysConfig.TYPE_NUMBER, SysConfig.TYPE_BOOLEAN);

    /** 读缓存 TTL：脏键最多滞留一小时；写动作仍在事务提交后即时失效。 */
    private static final Duration CACHE_TTL = Duration.ofHours(1);

    /** 扫描提示，与监控缓存列表同档；实际结果不依赖这个数。 */
    private static final int SCAN_HINT = 200;

    /** 软删前让出唯一键：删除行不再占用原 config_key，同一键可以重新创建。 */
    private static final String DELETED_KEY_PREFIX = "__deleted__";

    private final ConfigRepository configRepository;

    private final RedisTemplate<String, String> redisTemplate;

    public SysConfigServiceImpl(ConfigRepository configRepository,
                                RedisTemplate<String, String> redisTemplate) {
        this.configRepository = configRepository;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public IPage<SysConfig> pageConfigs(Page<SysConfig> page, String configKey, String configName) {
        return configRepository.pageByFilter(page, configKey, configName);
    }

    @Override
    public String getValue(String configKey) {
        if (!StringUtils.hasText(configKey)) {
            return null;
        }
        String normalizedKey = configKey.trim();
        String cacheKey = ConfigCacheKey.of(normalizedKey);
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            return cached;
        }
        SysConfig config = configRepository.findByKey(normalizedKey).orElse(null);
        if (config == null || config.getConfigValue() == null) {
            return null;
        }
        redisTemplate.opsForValue().set(cacheKey, config.getConfigValue(), CACHE_TTL);
        return config.getConfigValue();
    }

    @Override
    public boolean getBoolean(String configKey, boolean defaultValue) {
        String raw = getValue(configKey);
        if (!StringUtils.hasText(raw)) {
            return defaultValue;
        }
        String normalized = raw.trim();
        if ("true".equalsIgnoreCase(normalized)) {
            return true;
        }
        if ("false".equalsIgnoreCase(normalized)) {
            return false;
        }
        return defaultValue;
    }

    @Override
    @Transactional
    public void saveConfig(SysConfig config) {
        String configKey = normalizeText(config.getConfigKey());
        if (configKey == null) {
            throw new BusinessException(201, "参数键不能为空");
        }
        String configName = normalizeText(config.getConfigName());
        if (configName == null) {
            throw new BusinessException(201, "参数名称不能为空");
        }
        String valueType = normalizeType(config.getValueType(), true);
        config.setConfigKey(configKey);
        config.setConfigName(configName);
        config.setValueType(valueType);
        config.setRemark(normalizeText(config.getRemark()));
        validateValue(valueType, config.getConfigValue());
        assertKeyAvailable(configKey, null);
        config.setBuiltin(SysConfig.BUILTIN_NO);
        try {
            configRepository.save(config);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateKey();
        }
        invalidateAfterCommit(configKey);
    }

    @Override
    @Transactional
    public void updateConfig(SysConfig config) {
        if (config.getId() == null) {
            throw notFound();
        }
        SysConfig existing = configRepository.lockByIdForUpdate(config.getId()).orElse(null);
        if (existing == null) {
            throw notFound();
        }

        String requestedKey = normalizeText(config.getConfigKey());
        String requestedName = normalizeText(config.getConfigName());
        String requestedType = normalizeType(config.getValueType(), false);
        String requestedRemark = normalizeText(config.getRemark());
        String effectiveValue = config.getConfigValue() != null
                ? config.getConfigValue()
                : existing.getConfigValue();

        if (isBuiltin(existing)) {
            if (requestedKey != null && !requestedKey.equals(existing.getConfigKey())) {
                throw new BusinessException(201, "内置参数的键不能修改");
            }
            boolean metadataChanged = (requestedName != null
                    && !requestedName.equals(existing.getConfigName()))
                    || (requestedType != null && !requestedType.equals(existing.getValueType()))
                    || (requestedRemark != null && !requestedRemark.equals(existing.getRemark()));
            if (metadataChanged) {
                throw new BusinessException(201, "内置参数只允许修改参数值");
            }
            validateValue(existing.getValueType(), effectiveValue);
            // 内置项只落 value：元数据即使原样提交也不写回，保护不依赖调用方克制。
            config.setConfigKey(null);
            config.setConfigName(null);
            config.setValueType(null);
            config.setRemark(null);
        } else {
            String effectiveType = requestedType != null ? requestedType : existing.getValueType();
            validateValue(effectiveType, effectiveValue);
            if (requestedKey != null && !requestedKey.equals(existing.getConfigKey())) {
                assertKeyAvailable(requestedKey, existing.getId());
            }
            config.setConfigKey(requestedKey);
            config.setConfigName(requestedName);
            config.setValueType(requestedType);
            config.setRemark(requestedRemark);
        }

        config.setBuiltin(null);
        try {
            if (!configRepository.updateById(config)) {
                throw notFound();
            }
        } catch (DuplicateKeyException duplicate) {
            throw duplicateKey();
        }
        invalidateAfterCommit(existing.getConfigKey(), config.getConfigKey());
    }

    @Override
    @Transactional
    public void removeConfig(Long id) {
        SysConfig existing = id == null ? null : configRepository.lockByIdForUpdate(id).orElse(null);
        if (existing == null) {
            throw notFound();
        }
        if (isBuiltin(existing)) {
            throw new BusinessException(201, "内置参数不能删除");
        }
        SysConfig releaseKey = new SysConfig();
        releaseKey.setId(id);
        releaseKey.setConfigKey(DELETED_KEY_PREFIX + id);
        if (!configRepository.updateById(releaseKey)) {
            throw notFound();
        }
        if (!configRepository.removeById(id)) {
            throw notFound();
        }
        invalidateAfterCommit(existing.getConfigKey());
    }

    @Override
    public long refreshCache() {
        Set<String> targets = new LinkedHashSet<>();
        try (Cursor<String> scanned = redisTemplate.scan(
                ScanOptions.scanOptions().match(ConfigCacheKey.PREFIX + "*").count(SCAN_HINT).build())) {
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

    private void assertKeyAvailable(String configKey, Long excludeId) {
        if (!StringUtils.hasText(configKey)) {
            throw new BusinessException(201, "参数键不能为空");
        }
        if (configRepository.existsByKey(configKey, excludeId)) {
            throw duplicateKey();
        }
    }

    private void invalidateAfterCommit(String... configKeys) {
        List<String> targets = Arrays.stream(configKeys)
                .filter(StringUtils::hasText)
                .map(ConfigCacheKey::of)
                .distinct()
                .toList();
        if (targets.isEmpty()) {
            return;
        }
        Runnable deleteKeys = () -> targets.forEach(redisTemplate::delete);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteKeys.run();
                }
            });
        } else {
            deleteKeys.run();
        }
    }

    private static boolean isBuiltin(SysConfig config) {
        return Objects.equals(config.getBuiltin(), SysConfig.BUILTIN_YES);
    }

    private static String normalizeText(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String normalizeType(String valueType, boolean defaultWhenBlank) {
        if (!StringUtils.hasText(valueType)) {
            return defaultWhenBlank ? SysConfig.TYPE_STRING : null;
        }
        String normalized = valueType.trim().toLowerCase(Locale.ROOT);
        if (!VALUE_TYPES.contains(normalized)) {
            throw new BusinessException(201, "参数类型不合法");
        }
        return normalized;
    }

    private static void validateValue(String valueType, String value) {
        if (!StringUtils.hasText(value) || valueType == null) {
            return;
        }
        String normalized = value.trim();
        if (SysConfig.TYPE_BOOLEAN.equals(valueType)
                && !"true".equalsIgnoreCase(normalized)
                && !"false".equalsIgnoreCase(normalized)) {
            throw new BusinessException(201, "布尔类型的参数值只能是 true 或 false");
        }
        if (SysConfig.TYPE_NUMBER.equals(valueType)) {
            try {
                new BigDecimal(normalized);
            } catch (NumberFormatException invalidNumber) {
                throw new BusinessException(201, "数字类型的参数值必须是数字");
            }
        }
    }

    private static BusinessException duplicateKey() {
        return new BusinessException(201, "参数键已存在");
    }

    private static BusinessException notFound() {
        return new BusinessException(201, "参数不存在");
    }
}
