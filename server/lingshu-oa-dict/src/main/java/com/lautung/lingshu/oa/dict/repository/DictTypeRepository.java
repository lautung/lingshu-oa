package com.lautung.lingshu.oa.dict.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.dict.mapper.DictTypeMapper;
import com.lautung.lingshu.oa.model.system.SysDictType;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 字典类型持久化入口（#447，ADR 0086）：管理页筛选分页与名称/编码查重收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class DictTypeRepository extends CrudRepository<DictTypeMapper, SysDictType> {

    /** 管理页分页：名称/编码模糊筛选，状态精确匹配，按 id 升序。 */
    public IPage<SysDictType> pageByFilter(
            Page<SysDictType> page, String dictName, String dictType, Integer status) {
        LambdaQueryWrapper<SysDictType> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(dictName)) {
            wrapper.apply("LOWER(dict_name) LIKE LOWER(CONCAT('%', {0}, '%'))", dictName);
        }
        if (StringUtils.hasText(dictType)) {
            wrapper.apply("LOWER(dict_type) LIKE LOWER(CONCAT('%', {0}, '%'))", dictType);
        }
        if (status != null) {
            wrapper.eq(SysDictType::getStatus, status);
        }
        wrapper.orderByAsc(SysDictType::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 按主键行锁读（{@code FOR UPDATE}）；不存在或已删返回空。调用方保证为事务内首条 DB 查询。 */
    public Optional<SysDictType> lockByIdForUpdate(Long id) {
        return getOneOpt(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getId, id)
                .last("FOR UPDATE"), false);
    }

    /** 按类型编码行锁读（{@code FOR UPDATE}）；不存在或已删返回空。 */
    public Optional<SysDictType> lockByTypeForUpdate(String dictType) {
        return getOneOpt(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictType, dictType)
                .last("FOR UPDATE"), false);
    }

    /** 字典类型编码是否存在。 */
    public boolean existsByType(String dictType) {
        return baseMapper.selectCount(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictType, dictType)) > 0;
    }

    /** 字典类型编码是否已被占用；编辑时排除自身行。 */
    public boolean existsByType(String dictType, Long excludeId) {
        LambdaQueryWrapper<SysDictType> query = new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictType, dictType);
        if (excludeId != null) {
            query.ne(SysDictType::getId, excludeId);
        }
        return baseMapper.selectCount(query) > 0;
    }

    /** 字典名称是否已被占用；编辑时排除自身行。 */
    public boolean existsByName(String dictName, Long excludeId) {
        LambdaQueryWrapper<SysDictType> query = new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictName, dictName);
        if (excludeId != null) {
            query.ne(SysDictType::getId, excludeId);
        }
        return baseMapper.selectCount(query) > 0;
    }
}
