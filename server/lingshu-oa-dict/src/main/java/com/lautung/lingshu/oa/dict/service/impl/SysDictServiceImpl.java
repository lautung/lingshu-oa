package com.lautung.lingshu.oa.dict.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.dict.cache.DictCacheKey;
import com.lautung.lingshu.oa.dict.repository.DictDataRepository;
import com.lautung.lingshu.oa.dict.repository.DictTypeRepository;
import com.lautung.lingshu.oa.dict.service.SysDictService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDictData;
import com.lautung.lingshu.oa.model.system.SysDictType;
import com.lautung.lingshu.oa.vo.system.DictDataVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 字典服务实现（#251，ADR 0062）：库是真相，{@code dict:<dictType>} 键只是读缓存。
 *
 * <p>读路径先命中缓存、未命中查库并回填；写动作按类型失效，手动刷新用 {@code SCAN}
 * 清掉全部 {@code dict:} 键（不用 {@code KEYS}）。类型/数据行软删前让出唯一键，
 * 允许同一编码或同名值重新创建。持久化经 Repository（#447，ADR 0086）。
 */
@Service
public class SysDictServiceImpl implements SysDictService {

    private static final TypeReference<List<DictDataVo>> DICT_LIST_TYPE =
            new TypeReference<>() {
            };

    /** 扫描提示，与监控缓存列表同档；实际结果不依赖这个数。 */
    private static final int SCAN_HINT = 200;

    /** 软删前让出唯一键：删除行不再占用原编码/值，同一编码可以重新创建。 */
    private static final String DELETED_PREFIX = "__deleted__";

    /** 标签缓存 TTL：字典读多写少，脏键最多滞留一小时；写动作仍即时失效。 */
    private static final Duration CACHE_TTL = Duration.ofHours(1);

    /** 空类型或未知类型缓存 TTL：既挡住缓存穿透，又限制恶意探测键驻留时间（#483）。 */
    private static final Duration EMPTY_CACHE_TTL = Duration.ofMinutes(5);

    /** 与 {@code sys_dict_type.dict_type VARCHAR(100)} 对齐，挡住任意长度/形状的缓存键。 */
    private static final int DICT_TYPE_MAX_LENGTH = 100;

    private static final Pattern DICT_TYPE_PATTERN = Pattern.compile("[A-Za-z0-9_.-]+");

    /** 批量标签读一次最多解析的类型数：挡住一次请求放大成上千次存在性查询。 */
    private static final int DICT_TYPE_BATCH_LIMIT = 50;

    /** 预读到加锁期间若并发修改了 dict_type，退避重跑以维持父->子全局锁序（#483）。 */
    private static final int MAX_LOCK_RETRIES = 3;

    private static final String DICT_TYPE_SHAPE_MESSAGE =
            "字典类型只能包含字母、数字、下划线、点和短横线，且不能超过100个字符";

    private final DictTypeRepository dictTypeRepository;

    private final DictDataRepository dictDataRepository;

    private final RedisTemplate<String, String> redisTemplate;

    private final TransactionTemplate transactions;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public SysDictServiceImpl(DictTypeRepository dictTypeRepository,
                              DictDataRepository dictDataRepository,
                              RedisTemplate<String, String> redisTemplate,
                              PlatformTransactionManager transactionManager) {
        this.dictTypeRepository = dictTypeRepository;
        this.dictDataRepository = dictDataRepository;
        this.redisTemplate = redisTemplate;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    public IPage<SysDictType> pageTypes(
            Page<SysDictType> page, String dictName, String dictType, Integer status) {
        return dictTypeRepository.pageByFilter(page, dictName, dictType, status);
    }

    @Override
    @Transactional
    public void saveType(SysDictType type) {
        String dictName = requireText(type.getDictName(), "字典名称不能为空");
        String dictType = requireDictType(type.getDictType());
        type.setDictName(dictName);
        type.setDictType(dictType);
        type.setStatus(normalizeStatus(type.getStatus()));
        type.setRemark(normalizeText(type.getRemark()));
        assertTypeNameAvailable(dictName, null);
        assertDictTypeAvailable(dictType, null);
        try {
            dictTypeRepository.save(type);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(201, "字典类型或名称已存在");
        }
        invalidateAfterCommit(dictType);
    }

    @Override
    @Transactional
    public void updateType(SysDictType type) {
        if (type.getId() == null) {
            throw typeNotFound();
        }
        SysDictType existing = dictTypeRepository.lockByIdForUpdate(type.getId())
                .orElseThrow(SysDictServiceImpl::typeNotFound);
        String dictName = normalizeText(type.getDictName());
        String dictType = normalizeDictType(type.getDictType());
        String effectiveName = dictName != null ? dictName : existing.getDictName();
        String effectiveType = dictType != null ? dictType : existing.getDictType();
        assertTypeNameAvailable(effectiveName, existing.getId());
        assertDictTypeAvailable(effectiveType, existing.getId());
        boolean typeChanged = dictType != null && !dictType.equals(existing.getDictType());
        if (typeChanged && dataCount(existing.getDictType()) > 0) {
            // 改名会让旧类型下的数据行不可达，也绕过 removeType 的「有数据拒删」。
            throw new BusinessException(201, "字典类型下仍有数据，不能修改类型编码");
        }

        type.setDictName(dictName);
        type.setDictType(typeChanged ? dictType : null);
        type.setStatus(type.getStatus() == null
                ? null : normalizeStatus(type.getStatus()));
        type.setRemark(normalizeText(type.getRemark()));
        try {
            if (!dictTypeRepository.updateById(type)) {
                throw typeNotFound();
            }
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(201, "字典类型或名称已存在");
        }
        invalidateAfterCommit(existing.getDictType(), typeChanged ? dictType : null);
    }

    @Override
    @Transactional
    public void removeType(Long id) {
        SysDictType existing = id == null ? null : dictTypeRepository.lockByIdForUpdate(id).orElse(null);
        if (existing == null) {
            throw typeNotFound();
        }
        if (dataCount(existing.getDictType()) > 0) {
            throw new BusinessException(201, "字典类型下仍有数据，不能删除");
        }
        SysDictType releaseKeys = new SysDictType();
        releaseKeys.setId(id);
        releaseKeys.setDictName(DELETED_PREFIX + id);
        releaseKeys.setDictType(DELETED_PREFIX + id);
        if (!dictTypeRepository.updateById(releaseKeys)) {
            throw typeNotFound();
        }
        if (!dictTypeRepository.removeById(id)) {
            throw typeNotFound();
        }
        invalidateAfterCommit(existing.getDictType());
    }

    @Override
    public IPage<SysDictData> pageData(
            Page<SysDictData> page, String dictType, String dictLabel, Integer status) {
        return dictDataRepository.pageByType(page, dictType, dictLabel, status);
    }

    @Override
    @Transactional
    public void saveData(SysDictData data) {
        String dictType = requireDictType(data.getDictType());
        String dictLabel = requireText(data.getDictLabel(), "字典标签不能为空");
        String dictValue = requireText(data.getDictValue(), "字典值不能为空");
        dictTypeRepository.lockByTypeForUpdate(dictType)
                .orElseThrow(SysDictServiceImpl::typeNotFound);
        data.setDictType(dictType);
        data.setDictLabel(dictLabel);
        data.setDictValue(dictValue);
        data.setSortValue(data.getSortValue() == null ? 0 : data.getSortValue());
        data.setStatus(normalizeStatus(data.getStatus()));
        data.setRemark(normalizeText(data.getRemark()));
        assertDictValueAvailable(dictType, dictValue, null);
        try {
            dictDataRepository.save(data);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateValue();
        }
        invalidateAfterCommit(dictType);
    }

    @Override
    public void updateData(SysDictData data) {
        if (data.getId() == null) {
            throw dataNotFound();
        }
        String requestedType = normalizeDictType(data.getDictType());
        String dictLabel = normalizeText(data.getDictLabel());
        String dictValue = normalizeText(data.getDictValue());
        String normalizedRemark = normalizeText(data.getRemark());
        // 事务外预读，保证进事务后第一条 SQL 即为 FOR UPDATE，避免 InnoDB RR 提前建立读视图。
        SysDictData preRead = dictDataRepository.getById(data.getId());
        if (preRead == null) {
            throw dataNotFound();
        }
        String expectedType = preRead.getDictType();
        for (int attempt = 0; attempt < MAX_LOCK_RETRIES; attempt++) {
            String lockType = expectedType;
            String observedRetryType = transactions.execute(status -> tryUpdateData(
                    data, lockType, requestedType, dictLabel, dictValue, normalizedRemark));
            if (observedRetryType == null) {
                return;
            }
            expectedType = observedRetryType;
        }
        throw new BusinessException(201, "字典数据正在被并发修改，请稍后重试");
    }

    @Override
    public void removeData(Long id) {
        if (id == null) {
            throw dataNotFound();
        }
        SysDictData preRead = dictDataRepository.getById(id);
        if (preRead == null) {
            throw dataNotFound();
        }
        String expectedType = preRead.getDictType();
        for (int attempt = 0; attempt < MAX_LOCK_RETRIES; attempt++) {
            String lockType = expectedType;
            String observedRetryType = transactions.execute(status -> tryRemoveData(id, lockType));
            if (observedRetryType == null) {
                return;
            }
            expectedType = observedRetryType;
        }
        throw new BusinessException(201, "字典数据正在被并发修改，请稍后重试");
    }

    private String tryUpdateData(
            SysDictData data,
            String expectedType,
            String requestedType,
            String dictLabel,
            String dictValue,
            String normalizedRemark) {
        // 全局锁序：按字典序先锁涉及的 sys_dict_type 行，再锁 sys_dict_data 行，杜绝锁环。
        Set<String> typesToLock = new TreeSet<>();
        typesToLock.add(expectedType);
        if (requestedType != null) {
            typesToLock.add(requestedType);
        }
        Map<String, Optional<SysDictType>> lockedTypes = new LinkedHashMap<>();
        for (String dictType : typesToLock) {
            lockedTypes.put(dictType, dictTypeRepository.lockByTypeForUpdate(dictType));
        }
        if (requestedType != null && lockedTypes.get(requestedType).isEmpty()) {
            throw typeNotFound();
        }
        SysDictData existing = dictDataRepository.lockByIdForUpdate(data.getId())
                .orElseThrow(SysDictServiceImpl::dataNotFound);
        if (!Objects.equals(existing.getDictType(), expectedType)) {
            return existing.getDictType();
        }
        if (lockedTypes.get(expectedType).isEmpty()) {
            throw typeNotFound();
        }

        String effectiveType = requestedType != null ? requestedType : existing.getDictType();
        String effectiveValue = dictValue != null ? dictValue : existing.getDictValue();
        assertDictValueAvailable(effectiveType, effectiveValue, existing.getId());

        data.setDictType(requestedType);
        data.setDictLabel(dictLabel);
        data.setDictValue(dictValue);
        data.setStatus(data.getStatus() == null ? null : normalizeStatus(data.getStatus()));
        data.setRemark(normalizedRemark);
        try {
            if (!dictDataRepository.updateById(data)) {
                throw dataNotFound();
            }
        } catch (DuplicateKeyException duplicate) {
            throw duplicateValue();
        }
        invalidateAfterCommit(existing.getDictType(), requestedType);
        return null;
    }

    private String tryRemoveData(Long id, String expectedType) {
        Optional<SysDictType> lockedType = dictTypeRepository.lockByTypeForUpdate(expectedType);
        SysDictData existing = dictDataRepository.lockByIdForUpdate(id)
                .orElseThrow(SysDictServiceImpl::dataNotFound);
        if (!Objects.equals(existing.getDictType(), expectedType)) {
            return existing.getDictType();
        }
        if (lockedType.isEmpty()) {
            throw typeNotFound();
        }
        SysDictData releaseValue = new SysDictData();
        releaseValue.setId(id);
        releaseValue.setDictValue(DELETED_PREFIX + id);
        if (!dictDataRepository.updateById(releaseValue)) {
            throw dataNotFound();
        }
        if (!dictDataRepository.removeById(id)) {
            throw dataNotFound();
        }
        invalidateAfterCommit(existing.getDictType());
        return null;
    }

    @Override
    public List<DictDataVo> findEnabledData(String dictType) {
        String normalizedType = dictType == null ? null : dictType.trim();
        if (!isValidDictType(normalizedType)) {
            return List.of();
        }
        String cacheKey = DictCacheKey.of(normalizedType);
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            List<DictDataVo> hit = parseCachedList(cacheKey, cached);
            if (hit != null) {
                return hit;
            }
        }
        List<DictDataVo> loaded = queryEnabledData(normalizedType);
        cacheLoaded(normalizedType, loaded);
        return loaded;
    }

    @Override
    public Map<String, List<DictDataVo>> findEnabledData(Collection<String> dictTypes) {
        Map<String, List<DictDataVo>> result = new LinkedHashMap<>();
        if (dictTypes == null || dictTypes.isEmpty()) {
            return result;
        }
        List<String> requested = dictTypes.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        if (requested.size() > DICT_TYPE_BATCH_LIMIT) {
            throw new BusinessException(201, "字典类型一次最多查询 " + DICT_TYPE_BATCH_LIMIT + " 个");
        }
        List<String> validTypes = new ArrayList<>();
        for (String dictType : requested) {
            result.put(dictType, List.of());
            if (isValidDictType(dictType)) {
                validTypes.add(dictType);
            }
        }
        if (validTypes.isEmpty()) {
            return result;
        }

        List<String> cacheKeys = validTypes.stream().map(DictCacheKey::of).toList();
        List<String> cachedValues = redisTemplate.opsForValue().multiGet(cacheKeys);
        List<String> missedTypes = new ArrayList<>();
        for (int i = 0; i < validTypes.size(); i++) {
            String dictType = validTypes.get(i);
            String cached = cachedValues != null && i < cachedValues.size() ? cachedValues.get(i) : null;
            if (cached != null) {
                List<DictDataVo> hit = parseCachedList(cacheKeys.get(i), cached);
                if (hit != null) {
                    result.put(dictType, hit);
                    continue;
                }
            }
            missedTypes.add(dictType);
        }
        if (missedTypes.isEmpty()) {
            return result;
        }

        Map<String, List<DictDataVo>> grouped = new LinkedHashMap<>();
        for (String missed : missedTypes) {
            grouped.put(missed, new ArrayList<>());
        }
        List<SysDictData> rows = dictDataRepository.listEnabledByTypes(missedTypes);
        if (rows != null) {
            for (SysDictData row : rows) {
                List<DictDataVo> bucket = grouped.get(row.getDictType());
                if (bucket != null) {
                    bucket.add(DictDataVo.of(row));
                }
            }
        }
        for (Map.Entry<String, List<DictDataVo>> entry : grouped.entrySet()) {
            List<DictDataVo> loaded = List.copyOf(entry.getValue());
            result.put(entry.getKey(), loaded);
            cacheLoaded(entry.getKey(), loaded);
        }
        return result;
    }

    @Override
    public long refreshCache() {
        Set<String> targets = new LinkedHashSet<>();
        try (Cursor<String> scanned = redisTemplate.scan(
                ScanOptions.scanOptions().match(DictCacheKey.PREFIX + "*").count(SCAN_HINT).build())) {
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

    private List<DictDataVo> queryEnabledData(String dictType) {
        return dictDataRepository.listEnabledByType(dictType)
                .stream()
                .map(DictDataVo::of)
                .toList();
    }

    private List<DictDataVo> parseCachedList(String cacheKey, String cached) {
        try {
            List<DictDataVo> hit = objectMapper.readValue(cached, DICT_LIST_TYPE);
            return hit == null ? List.of() : hit;
        } catch (RuntimeException stale) {
            // 缓存形状脏了（旧版本/手工写入）：回库重建，不让读路径 500。
            redisTemplate.delete(cacheKey);
            return null;
        }
    }

    private void cacheLoaded(String dictType, List<DictDataVo> loaded) {
        Duration ttl = loaded.isEmpty() ? EMPTY_CACHE_TTL : CACHE_TTL;
        redisTemplate.opsForValue().set(
                DictCacheKey.of(dictType), objectMapper.writeValueAsString(loaded), ttl);
    }

    private long dataCount(String dictType) {
        return dictDataRepository.countByType(dictType);
    }

    private void assertTypeNameAvailable(String dictName, Long excludeId) {
        if (dictTypeRepository.existsByName(dictName, excludeId)) {
            throw new BusinessException(201, "字典名称已存在");
        }
    }

    private void assertDictTypeAvailable(String dictType, Long excludeId) {
        if (dictTypeRepository.existsByType(dictType, excludeId)) {
            throw new BusinessException(201, "字典类型已存在");
        }
    }

    private void assertDictValueAvailable(String dictType, String dictValue, Long excludeId) {
        if (dictDataRepository.existsByTypeAndValue(dictType, dictValue, excludeId)) {
            throw duplicateValue();
        }
    }

    private void invalidateAfterCommit(String... dictTypes) {
        List<String> targets = Arrays.stream(dictTypes)
                .filter(StringUtils::hasText)
                .map(DictCacheKey::of)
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

    private static int normalizeStatus(Integer status) {
        if (status == null) {
            return SysDictType.STATUS_ENABLED;
        }
        if (!Objects.equals(status, SysDictType.STATUS_ENABLED)
                && !Objects.equals(status, SysDictType.STATUS_DISABLED)) {
            throw new BusinessException(201, "字典状态不合法");
        }
        return status;
    }

    private static String requireText(String value, String message) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(201, message);
        }
        return value.trim();
    }

    /** 写侧必填类型：空白报「不能为空」，形状/长度与读侧同一校验器。 */
    private static String requireDictType(String value) {
        String normalized = requireText(value, "字典类型不能为空");
        if (!isValidDictType(normalized)) {
            throw new BusinessException(201, DICT_TYPE_SHAPE_MESSAGE);
        }
        return normalized;
    }

    /** 写侧可选类型（update）：空白视为未提供，非空必须过形状校验。 */
    private static String normalizeDictType(String value) {
        String normalized = normalizeText(value);
        if (normalized != null && !isValidDictType(normalized)) {
            throw new BusinessException(201, DICT_TYPE_SHAPE_MESSAGE);
        }
        return normalized;
    }

    /** 读侧与写侧共用：长度对齐列宽，形状对齐缓存键，避免写进去读不出来的类型。 */
    private static boolean isValidDictType(String value) {
        return StringUtils.hasText(value)
                && value.length() <= DICT_TYPE_MAX_LENGTH
                && DICT_TYPE_PATTERN.matcher(value).matches();
    }

    private static String normalizeText(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static BusinessException duplicateValue() {
        return new BusinessException(201, "字典值已存在");
    }

    private static BusinessException typeNotFound() {
        return new BusinessException(201, "字典类型不存在");
    }

    private static BusinessException dataNotFound() {
        return new BusinessException(201, "字典数据不存在");
    }
}
