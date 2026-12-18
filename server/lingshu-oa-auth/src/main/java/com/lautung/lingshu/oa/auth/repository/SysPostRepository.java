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
            wrapper.like(SysPost::getPostCode, query.getPostCode());
        }
        if (StringUtils.hasText(query.getName())) {
            wrapper.like(SysPost::getName, query.getName());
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

    /** 按 id 批量取未删除岗位。 */
    public List<SysPost> findByIds(Collection<? extends Serializable> ids) {
        return list(new LambdaQueryWrapper<SysPost>().in(SysPost::getId, ids));
    }
}
