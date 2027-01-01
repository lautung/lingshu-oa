package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysPostMapper;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.vo.system.SysPostQueryVo;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 岗位持久化入口（#455，ADR 0086）：筛选分页、启用选项与批量判存收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class SysPostRepository extends CrudRepository<SysPostMapper, SysPost> {

    /** 岗位管理分页：编码/名称模糊、状态过滤，按 sortValue、id 升序。 */
    public IPage<SysPost> pageByQuery(Page<SysPost> page, SysPostQueryVo query) {
        LambdaQueryWrapper<SysPost> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(query.getPostCode())) {
            wrapper.apply("LOWER(post_code) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getPostCode());
        }
        if (StringUtils.hasText(query.getName())) {
            wrapper.apply("LOWER(name) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getName());
        }
        if (query.getStatus() != null) {
            wrapper.eq(SysPost::getStatus, query.getStatus());
        }
        wrapper.orderByAsc(SysPost::getSortValue).orderByAsc(SysPost::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    /** 用户页岗位多选：只列启用岗位，按 sortValue、id 升序。 */
    public List<SysPost> findEnabledOrderedBySort() {
        return list(new LambdaQueryWrapper<SysPost>()
                .eq(SysPost::getStatus, 1)
                .orderByAsc(SysPost::getSortValue)
                .orderByAsc(SysPost::getId));
    }

    /** 行锁读存活岗位，供删除保护事务串行化占用检查与逻辑删除（#481）。 */
    public Optional<SysPost> findByIdForUpdate(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 按 id 批量取未删除岗位。 */
    public List<SysPost> findByIds(Collection<? extends Serializable> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return list(new LambdaQueryWrapper<SysPost>().in(SysPost::getId, ids));
    }
}
