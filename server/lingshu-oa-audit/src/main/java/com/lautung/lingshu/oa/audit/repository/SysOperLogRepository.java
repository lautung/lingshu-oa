package com.lautung.lingshu.oa.audit.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.mapper.SysOperLogMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysOperLogQueryVo;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Optional;

/**
 * 操作日志持久化入口（#448，ADR 0086）：条件筛选、分页、详情数据范围、排序与物理删除
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class SysOperLogRepository extends CrudRepository<SysOperLogMapper, SysOperLog> {

    /** 分页列表：数据范围与过滤条件同源，稳定排序 {@code create_time DESC NULLS LAST, id DESC}（ADR 0045；#639 review）。 */
    public IPage<SysOperLog> pageByFilter(
            Page<SysOperLog> page, SysOperLogQueryVo query, DataScope scope) {
        LambdaQueryWrapper<SysOperLog> wrapper = new LambdaQueryWrapper<>();
        if (query != null) {
            if (query.getOperId() != null) {
                wrapper.eq(SysOperLog::getOperId, query.getOperId());
            }
            if (StringUtils.hasText(query.getOperName())) {
                wrapper.apply("LOWER(oper_name) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getOperName());
            }
            if (StringUtils.hasText(query.getTitle())) {
                wrapper.apply("LOWER(title) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getTitle());
            }
            if (query.getBusinessType() != null) {
                wrapper.eq(SysOperLog::getBusinessType, query.getBusinessType());
            }
            if (query.getStatus() != null) {
                wrapper.eq(SysOperLog::getStatus, query.getStatus());
            }
            if (query.getCreateTimeBeginTimestamp() != null) {
                wrapper.ge(SysOperLog::getCreateTime, query.getCreateTimeBeginTimestamp());
            }
            if (query.getCreateTimeEndTimestamp() != null) {
                wrapper.le(SysOperLog::getCreateTime, query.getCreateTimeEndTimestamp());
            }
        }
        AuditDataScope.apply(wrapper, scope, SysOperLog::getDeptId, SysOperLog::getOperId);
        wrapper.last("ORDER BY create_time DESC NULLS LAST, id DESC");
        return baseMapper.selectPage(page, wrapper);
    }

    /** 详情：范围条件与列表同源，范围外的 id 返回空，不先读整行再丢弃。 */
    public Optional<SysOperLog> findByIdInScope(Long id, DataScope scope) {
        LambdaQueryWrapper<SysOperLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SysOperLog::getId, id);
        AuditDataScope.apply(wrapper, scope, SysOperLog::getDeptId, SysOperLog::getOperId);
        return Optional.ofNullable(baseMapper.selectOne(wrapper));
    }

    /**
     * 按 id 批量物理删除（表无逻辑删除）。
     *
     * @return 至少删掉一行时为 {@code true}
     */
    public boolean deleteByIds(Collection<Long> ids) {
        return baseMapper.deleteByIds(ids) > 0;
    }

    /** 清空：物理 {@code DELETE} 全表，返回删除行数（0 行也算成功清空）。 */
    public int clean() {
        return baseMapper.delete(null);
    }
}
