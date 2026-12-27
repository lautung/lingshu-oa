package com.lautung.lingshu.oa.dict.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.dict.repository.DictDataRepository;
import com.lautung.lingshu.oa.dict.repository.DictTypeRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDictData;
import com.lautung.lingshu.oa.model.system.SysDictType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.Cursor.CursorId;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 字典软删与标签缓存边界（PR #260 审查）：软删让出唯一键的更新失败时不得继续删行；
 * 类型改名不得留下不可达的数据行；标签缓存只对真实类型落键并带 TTL。
 * 持久化经 Repository（#447，ADR 0086）。
 */
class SysDictServiceImplTest {

    private final DictTypeRepository typeRepository = mock(DictTypeRepository.class);

    private final DictDataRepository dataRepository = mock(DictDataRepository.class);

    private final RedisTemplate<String, String> redisTemplate = mock(RedisTemplate.class);

    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);

    private final SysDictServiceImpl service =
            new SysDictServiceImpl(typeRepository, dataRepository, redisTemplate, txManager);

    @BeforeEach
    void setUpRedis() {
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearTransactionSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void removeTypeIsTransactionalAndStopsWhenReleaseUpdateAffectsNoRow() throws Exception {
        SysDictType existing = type(7L, "t251_type");
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(dataRepository.countByType("t251_type")).thenReturn(0L);
        when(typeRepository.updateById(any(SysDictType.class))).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class, () -> service.removeType(7L));

        assertEquals(201, error.getCode());
        assertEquals("字典类型不存在", error.getMsg());
        verify(typeRepository, never()).removeById(any(java.io.Serializable.class));
        assertNotNull(SysDictServiceImpl.class.getMethod("removeType", Long.class)
                .getAnnotation(Transactional.class));
    }

    @Test
    void removeDataStopsWhenReleaseUpdateAffectsNoRowAndPreReadsOutsideTransaction() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_type", "1"));
        when(typeRepository.lockByTypeForUpdate("t251_type"))
                .thenReturn(Optional.of(type(7L, "t251_type")));
        when(dataRepository.lockByIdForUpdate(9L)).thenReturn(Optional.of(data(9L, "t251_type", "1")));
        when(dataRepository.updateById(any(SysDictData.class))).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class, () -> service.removeData(9L));

        assertEquals(201, error.getCode());
        assertEquals("字典数据不存在", error.getMsg());
        verify(dataRepository, never()).removeById(any(java.io.Serializable.class));

        var order = inOrder(dataRepository, txManager, typeRepository);
        order.verify(dataRepository).getById(9L);
        order.verify(txManager).getTransaction(any());
        order.verify(typeRepository).lockByTypeForUpdate("t251_type");
        order.verify(dataRepository).lockByIdForUpdate(9L);
    }

    @Test
    void updateTypeRejectsRenamingATypeThatStillHasData() {
        SysDictType existing = type(7L, "t251_old");
        SysDictType update = new SysDictType();
        update.setId(7L);
        update.setDictType("t251_new");
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(dataRepository.countByType("t251_old")).thenReturn(2L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.updateType(update));

        assertEquals(201, error.getCode());
        assertEquals("字典类型下仍有数据，不能修改类型编码", error.getMsg());
        verify(typeRepository, never()).updateById(any(SysDictType.class));
    }

    @Test
    void updateTypeAllowsRenamingAnEmptyType() {
        SysDictType existing = type(7L, "t251_old");
        SysDictType update = new SysDictType();
        update.setId(7L);
        update.setDictType("t251_new");
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(dataRepository.countByType("t251_old")).thenReturn(0L);
        when(typeRepository.updateById(update)).thenReturn(true);

        service.updateType(update);

        verify(typeRepository).updateById(update);
    }

    @Test
    void findEnabledDataCachesKnownTypeWithTtl() {
        when(values.get("dict:t251_type")).thenReturn(null);
        when(dataRepository.listEnabledByType("t251_type"))
                .thenReturn(List.of(data(1L, "t251_type", "1")));

        assertEquals(1, service.findEnabledData("t251_type").size());

        verify(values).set(eq("dict:t251_type"), anyString(), eq(Duration.ofHours(1)));
        verifyNoInteractions(typeRepository);
    }

    @Test
    void findEnabledDataCachesUnknownOrEmptyTypeWithShortTtl() {
        when(values.get("dict:t251_missing")).thenReturn(null);
        when(dataRepository.listEnabledByType("t251_missing")).thenReturn(List.of());

        assertTrue(service.findEnabledData("t251_missing").isEmpty());

        verify(values).set("dict:t251_missing", "[]", Duration.ofMinutes(5));
        verifyNoInteractions(typeRepository);
    }

    @Test
    void findEnabledDataRejectsOverlongOrMalformedTypeWithoutTouchingStorage() {
        assertTrue(service.findEnabledData("a".repeat(101)).isEmpty());
        assertTrue(service.findEnabledData("bad type").isEmpty());

        verifyNoInteractions(typeRepository);
        verifyNoInteractions(dataRepository);
        verifyNoInteractions(values);
    }

    @Test
    void findEnabledDataServesCacheWithoutExistenceQuery() {
        when(values.get("dict:t251_type")).thenReturn("[]");

        assertTrue(service.findEnabledData(" t251_type ").isEmpty());

        verify(typeRepository, never()).existsByType(anyString());
        verify(dataRepository, never()).listEnabledByType(anyString());
    }

    @Test
    void findEnabledDataBatchRejectsMoreThanFiftyTypesBeforeAnyRead() {
        List<String> types = java.util.stream.IntStream.rangeClosed(1, 51)
                .mapToObj(index -> "t251_" + index)
                .toList();

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.findEnabledData(types));

        assertEquals(201, error.getCode());
        assertEquals("字典类型一次最多查询 50 个", error.getMsg());
        verifyNoInteractions(values);
        verifyNoInteractions(typeRepository);
        verifyNoInteractions(dataRepository);
    }

    @Test
    void findEnabledDataBatchAcceptsFiftyTypesAndTrimsDuplicates() {
        when(values.multiGet(anyCollection())).thenReturn(Collections.nCopies(50, "[]"));
        List<String> fifty = java.util.stream.IntStream.rangeClosed(1, 50)
                .mapToObj(index -> "t251_" + index)
                .toList();

        assertEquals(50, service.findEnabledData(fifty).size());

        when(values.multiGet(List.of("dict:t251_type"))).thenReturn(List.of("[]"));
        var deduplicated = service.findEnabledData(List.of(" t251_type ", "t251_type", "", " "));
        assertEquals(Set.of("t251_type"), deduplicated.keySet());
        verify(values, org.mockito.Mockito.times(1)).multiGet(List.of("dict:t251_type"));
        verifyNoInteractions(typeRepository);
        verifyNoInteractions(dataRepository);
    }

    @Test
    void findEnabledDataBatchEliminates2NQueriesAndCachesUnknownTypes() {
        when(values.multiGet(List.of("dict:t251_cached", "dict:t251_known", "dict:t251_unknown")))
                .thenReturn(java.util.Arrays.asList(
                        "[{\"dictLabel\":\"缓存\",\"dictValue\":\"c\",\"sortValue\":1}]",
                        null,
                        null));
        when(dataRepository.listEnabledByTypes(List.of("t251_known", "t251_unknown")))
                .thenReturn(List.of(data(2L, "t251_known", "k")));

        Map<String, List<com.lautung.lingshu.oa.vo.system.DictDataVo>> result =
                service.findEnabledData(List.of(
                        "t251_cached", "bad:type", "t251_known", "t251_unknown"));

        assertEquals(List.of("t251_cached", "bad:type", "t251_known", "t251_unknown"),
                List.copyOf(result.keySet()));
        assertEquals(1, result.get("t251_cached").size());
        assertTrue(result.get("bad:type").isEmpty());
        assertEquals(1, result.get("t251_known").size());
        assertTrue(result.get("t251_unknown").isEmpty());

        verify(values, org.mockito.Mockito.times(1))
                .multiGet(List.of("dict:t251_cached", "dict:t251_known", "dict:t251_unknown"));
        verify(dataRepository, org.mockito.Mockito.times(1))
                .listEnabledByTypes(List.of("t251_known", "t251_unknown"));
        verify(dataRepository, never()).listEnabledByType(anyString());
        verifyNoInteractions(typeRepository);
        verify(values).set(eq("dict:t251_known"), anyString(), eq(Duration.ofHours(1)));
        verify(values).set("dict:t251_unknown", "[]", Duration.ofMinutes(5));
    }

    @Test
    void saveTypeRejectsMalformedOrOverlongDictType() {
        for (String dictType : List.of("中文类型", "bad:type", "a".repeat(101))) {
            SysDictType type = type(null, dictType);
            BusinessException error = assertThrows(BusinessException.class,
                    () -> service.saveType(type));

            assertEquals(201, error.getCode());
            assertEquals("字典类型只能包含字母、数字、下划线、点和短横线，且不能超过100个字符",
                    error.getMsg());
        }
        verify(typeRepository, never()).save(any(SysDictType.class));
    }

    @Test
    void updateTypeRejectsMalformedDictTypeBeforeWriting() {
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(type(7L, "t251_old")));
        SysDictType update = new SysDictType();
        update.setId(7L);
        update.setDictType("bad:type");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateType(update));

        assertEquals(201, error.getCode());
        assertEquals("字典类型只能包含字母、数字、下划线、点和短横线，且不能超过100个字符",
                error.getMsg());
        verify(typeRepository, never()).updateById(any(SysDictType.class));
    }

    @Test
    void saveDataRejectsMalformedOrUnknownDictType() {
        SysDictData malformed = data(null, "bad:type", "1");
        BusinessException shape = assertThrows(BusinessException.class,
                () -> service.saveData(malformed));
        assertEquals(201, shape.getCode());
        assertEquals("字典类型只能包含字母、数字、下划线、点和短横线，且不能超过100个字符",
                shape.getMsg());

        when(typeRepository.lockByTypeForUpdate("t251_missing")).thenReturn(Optional.empty());
        SysDictData unknown = data(null, "t251_missing", "1");
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.saveData(unknown));
        assertEquals(201, missing.getCode());
        assertEquals("字典类型不存在", missing.getMsg());
        verify(dataRepository, never()).save(any(SysDictData.class));
    }

    @Test
    void updateDataRejectsUnknownTargetDictType() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_old", "1"));
        when(typeRepository.lockByTypeForUpdate("t251_missing")).thenReturn(Optional.empty());
        when(typeRepository.lockByTypeForUpdate("t251_old")).thenReturn(Optional.of(type(7L, "t251_old")));
        SysDictData update = data(9L, "t251_missing", "1");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateData(update));

        assertEquals(201, error.getCode());
        assertEquals("字典类型不存在", error.getMsg());
        verify(dataRepository, never()).updateById(any(SysDictData.class));
    }

    @Test
    void saveTypeIsTransactionalAndInvalidatesCacheAfterCommit() throws Exception {
        assertNotNull(SysDictServiceImpl.class.getMethod("saveType", SysDictType.class)
                .getAnnotation(Transactional.class));
        SysDictType created = type(null, "t251_new");
        when(typeRepository.existsByName("t251 字典", null)).thenReturn(false);
        when(typeRepository.existsByType("t251_new", null)).thenReturn(false);
        when(typeRepository.save(created)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.saveType(created);

        verify(redisTemplate, never()).delete("dict:t251_new");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_new");
    }

    @Test
    void updateTypeIsTransactionalLocksRowAndDefersInvalidationUntilAfterCommit() throws Exception {
        assertNotNull(SysDictServiceImpl.class.getMethod("updateType", SysDictType.class)
                .getAnnotation(Transactional.class));
        SysDictType existing = type(7L, "t251_old");
        SysDictType update = new SysDictType();
        update.setId(7L);
        update.setDictType("t251_new");
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(dataRepository.countByType("t251_old")).thenReturn(0L);
        when(typeRepository.updateById(update)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.updateType(update);

        verify(redisTemplate, never()).delete("dict:t251_old");
        verify(redisTemplate, never()).delete("dict:t251_new");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_old");
        verify(redisTemplate).delete("dict:t251_new");
    }

    @Test
    void removeTypeDefersInvalidationUntilAfterCommit() {
        SysDictType existing = type(7L, "t251_type");
        when(typeRepository.lockByIdForUpdate(7L)).thenReturn(Optional.of(existing));
        when(dataRepository.countByType("t251_type")).thenReturn(0L);
        when(typeRepository.updateById(any(SysDictType.class))).thenReturn(true);
        when(typeRepository.removeById(7L)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.removeType(7L);

        verify(redisTemplate, never()).delete("dict:t251_type");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_type");
    }

    @Test
    void saveDataIsTransactionalLocksParentTypeAndDefersInvalidationUntilAfterCommit() throws Exception {
        assertNotNull(SysDictServiceImpl.class.getMethod("saveData", SysDictData.class)
                .getAnnotation(Transactional.class));
        when(typeRepository.lockByTypeForUpdate("t251_type"))
                .thenReturn(Optional.of(type(7L, "t251_type")));
        when(dataRepository.existsByTypeAndValue("t251_type", "1", null)).thenReturn(false);
        SysDictData entry = data(null, "t251_type", "1");
        when(dataRepository.save(entry)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.saveData(entry);

        verify(redisTemplate, never()).delete("dict:t251_type");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_type");
    }

    @Test
    void updateDataPreReadsOutsideTxLocksParentTypesInSortedOrderBeforeChildAndDefersInvalidation() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_old", "1"));
        when(typeRepository.lockByTypeForUpdate("t251_new"))
                .thenReturn(Optional.of(type(8L, "t251_new")));
        when(typeRepository.lockByTypeForUpdate("t251_old"))
                .thenReturn(Optional.of(type(7L, "t251_old")));
        when(dataRepository.lockByIdForUpdate(9L)).thenReturn(Optional.of(data(9L, "t251_old", "1")));
        when(dataRepository.existsByTypeAndValue("t251_new", "1", 9L)).thenReturn(false);
        SysDictData update = data(9L, "t251_new", "1");
        when(dataRepository.updateById(update)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.updateData(update);

        var order = inOrder(dataRepository, txManager, typeRepository);
        order.verify(dataRepository).getById(9L);
        order.verify(txManager).getTransaction(any());
        order.verify(typeRepository).lockByTypeForUpdate("t251_new");
        order.verify(typeRepository).lockByTypeForUpdate("t251_old");
        order.verify(dataRepository).lockByIdForUpdate(9L);
        order.verify(dataRepository).existsByTypeAndValue("t251_new", "1", 9L);
        order.verify(dataRepository).updateById(update);
        order.verify(txManager).commit(any(TransactionStatus.class));

        verify(redisTemplate, never()).delete("dict:t251_old");
        verify(redisTemplate, never()).delete("dict:t251_new");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_old");
        verify(redisTemplate).delete("dict:t251_new");
    }

    @Test
    void updateDataRetriesWhenConcurrentUpdateChangedDictTypeBeforeTypeLock() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_a", "1"));
        // 第一次进事务时并发事务已将数据从 t251_a 迁往 t251_b 并删除了 t251_a。
        when(typeRepository.lockByTypeForUpdate("t251_a")).thenReturn(Optional.empty());
        when(typeRepository.lockByTypeForUpdate("t251_b")).thenReturn(Optional.of(type(7L, "t251_b")));
        when(typeRepository.lockByTypeForUpdate("t251_c")).thenReturn(Optional.of(type(8L, "t251_c")));
        when(dataRepository.lockByIdForUpdate(9L))
                .thenReturn(Optional.of(data(9L, "t251_b", "1")))
                .thenReturn(Optional.of(data(9L, "t251_b", "1")));
        when(dataRepository.existsByTypeAndValue("t251_c", "1", 9L)).thenReturn(false);
        SysDictData update = data(9L, "t251_c", "1");
        when(dataRepository.updateById(update)).thenReturn(true);

        service.updateData(update);

        var order = inOrder(dataRepository, txManager, typeRepository);
        order.verify(dataRepository).getById(9L);
        // 第 1 次尝试：先锁 t251_a, t251_c，再锁 data(9)，发现实际类型已变为 t251_b。
        order.verify(txManager).getTransaction(any());
        order.verify(typeRepository).lockByTypeForUpdate("t251_a");
        order.verify(typeRepository).lockByTypeForUpdate("t251_c");
        order.verify(dataRepository).lockByIdForUpdate(9L);
        order.verify(txManager).commit(any(TransactionStatus.class));
        // 第 2 次尝试：按新观测到的 t251_b 与 t251_c 排序先锁父表，再锁子表并完成更新。
        order.verify(txManager).getTransaction(any());
        order.verify(typeRepository).lockByTypeForUpdate("t251_b");
        order.verify(typeRepository).lockByTypeForUpdate("t251_c");
        order.verify(dataRepository).lockByIdForUpdate(9L);
        order.verify(dataRepository).updateById(update);
        order.verify(txManager).commit(any(TransactionStatus.class));
    }

    @Test
    void updateDataRejectsWhenConcurrentDictTypeMovesExceedRetries() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_a", "1"));
        when(typeRepository.lockByTypeForUpdate(anyString())).thenReturn(Optional.of(type(7L, "t251_any")));
        when(dataRepository.lockByIdForUpdate(9L))
                .thenReturn(Optional.of(data(9L, "t251_b", "1")))
                .thenReturn(Optional.of(data(9L, "t251_c", "1")))
                .thenReturn(Optional.of(data(9L, "t251_d", "1")));

        SysDictData update = data(9L, "t251_target", "1");
        BusinessException error = assertThrows(BusinessException.class, () -> service.updateData(update));

        assertEquals(201, error.getCode());
        verify(dataRepository, never()).updateById(any(SysDictData.class));
    }

    @Test
    void removeDataDefersInvalidationUntilAfterCommit() {
        when(dataRepository.getById(9L)).thenReturn(data(9L, "t251_type", "1"));
        when(typeRepository.lockByTypeForUpdate("t251_type"))
                .thenReturn(Optional.of(type(7L, "t251_type")));
        when(dataRepository.lockByIdForUpdate(9L)).thenReturn(Optional.of(data(9L, "t251_type", "1")));
        when(dataRepository.updateById(any(SysDictData.class))).thenReturn(true);
        when(dataRepository.removeById(9L)).thenReturn(true);

        TransactionSynchronizationManager.initSynchronization();
        service.removeData(9L);

        verify(redisTemplate, never()).delete("dict:t251_type");
        triggerAfterCommit();
        verify(redisTemplate).delete("dict:t251_type");
    }

    @Test
    void refreshCacheDeduplicatesScannedKeysWithSet() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(cursorOf(List.of("dict:a", "dict:a", "dict:b")));
        when(redisTemplate.delete(any(Collection.class))).thenReturn(2L);

        assertEquals(2L, service.refreshCache());

        verify(redisTemplate).delete(argThat((Collection<String> keys) ->
                keys instanceof Set && keys.size() == 2
                        && keys.containsAll(List.of("dict:a", "dict:b"))));
    }

    @Test
    void pageTypesDelegatesFiltersAndPageToRepository() {
        Page<SysDictType> page = new Page<>(1, 10);
        Page<SysDictType> expected = new Page<>(1, 10, 1);
        expected.setRecords(List.of(type(1L, "t251_page_type")));
        when(typeRepository.pageByFilter(page, "t251", "dict", 1)).thenReturn(expected);

        assertSame(expected, service.pageTypes(page, "t251", "dict", 1));
    }

    @Test
    void pageDataDelegatesFiltersAndPageToRepository() {
        Page<SysDictData> page = new Page<>(1, 10);
        Page<SysDictData> expected = new Page<>(1, 10, 1);
        expected.setRecords(List.of(data(1L, "t251_type", "1")));
        when(dataRepository.pageByType(page, "t251_type", "标签", 1)).thenReturn(expected);

        assertSame(expected, service.pageData(page, "t251_type", "标签", 1));
    }

    private static SysDictType type(Long id, String dictType) {
        SysDictType type = new SysDictType();
        type.setId(id);
        type.setDictName("t251 字典");
        type.setDictType(dictType);
        type.setStatus(SysDictType.STATUS_ENABLED);
        return type;
    }

    private static SysDictData data(Long id, String dictType, String value) {
        SysDictData data = new SysDictData();
        data.setId(id);
        data.setDictType(dictType);
        data.setDictLabel("t251 标签");
        data.setDictValue(value);
        data.setStatus(SysDictData.STATUS_ENABLED);
        return data;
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
