package com.lautung.lingshu.oa.audit.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.audit.entity.SysLoginLog;
import com.lautung.lingshu.oa.audit.mapper.SysLoginLogMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysLoginLogQueryVo;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Collection;

/**
 * 登录日志持久化入口（#448，ADR 0086）：条件筛选、分页、数据范围、排序与物理删除
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class SysLoginLogRepository extends CrudRepository<SysLoginLogMapper, SysLoginLog> {

    /** 分页列表：数据范围与过滤条件同源，稳定排序 {@code create_time DESC NULLS LAST, id DESC}（ADR 0045；#639 review）。 */
    public IPage<SysLoginLog> pageByFilter(
            Page<SysLoginLog> page, SysLoginLogQueryVo query, DataScope scope) {
        LambdaQueryWrapper<SysLoginLog> wrapper = new LambdaQueryWrapper<>();
        if (query != null) {
            if (StringUtils.hasText(query.getUsername())) {
                wrapper.apply("LOWER(username) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getUsername());
            }
            if (StringUtils.hasText(query.getIp())) {
                wrapper.apply("LOWER(ip) LIKE LOWER(CONCAT('%', {0}, '%'))", query.getIp());
            }
            if (query.getStatus() != null) {
                wrapper.eq(SysLoginLog::getStatus, query.getStatus());
            }
            if (StringUtils.hasText(query.getEvent())) {
                wrapper.eq(SysLoginLog::getEvent, query.getEvent().trim());
            }
            if (query.getCreateTimeBeginTimestamp() != null) {
                wrapper.ge(SysLoginLog::getCreateTime, query.getCreateTimeBeginTimestamp());
            }
            if (query.getCreateTimeEndTimestamp() != null) {
                wrapper.le(SysLoginLog::getCreateTime, query.getCreateTimeEndTimestamp());
            }
        }
        AuditDataScope.apply(wrapper, scope, SysLoginLog::getDeptId, SysLoginLog::getUserId);
        wrapper.last("ORDER BY create_time DESC NULLS LAST, id DESC");
        return baseMapper.selectPage(page, wrapper);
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
