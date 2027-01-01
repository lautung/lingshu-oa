package com.lautung.lingshu.oa.dict.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.dict.mapper.DictDataMapper;
import com.lautung.lingshu.oa.model.system.SysDictData;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 字典数据持久化入口（#447，ADR 0086）：管理页筛选分页、启用行读取、类型计数与
 * 同类型值查重收在这里，service 不再构造 Wrapper。
 */
@Repository
public class DictDataRepository extends CrudRepository<DictDataMapper, SysDictData> {

    /** 按主键行锁读（{@code FOR UPDATE}）；不存在或已删返回空。调用方保证为事务内首条 DB 查询。 */
    public Optional<SysDictData> lockByIdForUpdate(Long id) {
        return getOneOpt(new LambdaQueryWrapper<SysDictData>()
                .eq(SysDictData::getId, id)
                .last("FOR UPDATE"), false);
    }

    /** 管理页分页：按类型精确过滤，标签模糊筛选，状态精确匹配，按 sort_value、id 升序。 */
    public IPage<SysDictData> pageByType(
            Page<SysDictData> page, String dictType, String dictLabel, Integer status) {
        LambdaQueryWrapper<SysDictData> wrapper = new LambdaQueryWrapper<SysDictData>()
                .eq(SysDictData::getDictType, dictType.trim());
        if (StringUtils.hasText(dictLabel)) {
            wrapper.apply("LOWER(dict_label) LIKE LOWER(CONCAT('%', {0}, '%'))", dictLabel);
        }
        if (status != null) {
            wrapper.eq(SysDictData::getStatus, status);
        }
        wrapper.orderByAsc(SysDictData::getSortValue).orderByAsc(SysDictData::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 某类型下启用的数据行，按 sort_value、id 升序。 */
    public List<SysDictData> listEnabledByType(String dictType) {
        return baseMapper.selectList(new LambdaQueryWrapper<SysDictData>()
                .eq(SysDictData::getDictType, dictType)
                .eq(SysDictData::getStatus, SysDictData.STATUS_ENABLED)
                .orderByAsc(SysDictData::getSortValue)
                .orderByAsc(SysDictData::getId));
    }

    /** 批量读取多个类型下启用的数据行，按 dict_type、sort_value、id 升序。 */
    public List<SysDictData> listEnabledByTypes(Collection<String> dictTypes) {
        if (dictTypes == null || dictTypes.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<SysDictData>()
                .in(SysDictData::getDictType, dictTypes)
                .eq(SysDictData::getStatus, SysDictData.STATUS_ENABLED)
                .orderByAsc(SysDictData::getDictType)
                .orderByAsc(SysDictData::getSortValue)
                .orderByAsc(SysDictData::getId));
    }

    /** 某类型下的数据行数。 */
    public long countByType(String dictType) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<SysDictData>()
                .eq(SysDictData::getDictType, dictType));
        return count == null ? 0L : count;
    }

    /** 同类型下字典值是否已被占用；编辑时排除自身行。 */
    public boolean existsByTypeAndValue(String dictType, String dictValue, Long excludeId) {
        LambdaQueryWrapper<SysDictData> query = new LambdaQueryWrapper<SysDictData>()
                .eq(SysDictData::getDictType, dictType)
                .eq(SysDictData::getDictValue, dictValue);
        if (excludeId != null) {
            query.ne(SysDictData::getId, excludeId);
        }
        return baseMapper.selectCount(query) > 0;
    }
}
