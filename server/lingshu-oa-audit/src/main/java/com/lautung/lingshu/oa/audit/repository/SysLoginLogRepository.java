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
import java.util.Set;

/**
 * 登录日志持久化入口（#448，ADR 0086）：条件筛选、分页、数据范围、排序与物理删除
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class SysLoginLogRepository extends CrudRepository<SysLoginLogMapper, SysLoginLog> {

    /** 分页列表：数据范围与过滤条件同源，稳定排序 {@code create_time DESC, id DESC}（ADR 0045）。 */
    public IPage<SysLoginLog> pageByFilter(
            Page<SysLoginLog> page, SysLoginLogQueryVo query, DataScope scope) {
        LambdaQueryWrapper<SysLoginLog> wrapper = new LambdaQueryWrapper<>();
        if (query != null) {
            if (StringUtils.hasText(query.getUsername())) {
                wrapper.like(SysLoginLog::getUsername, query.getUsername());
            }
            if (StringUtils.hasText(query.getIp())) {
                wrapper.like(SysLoginLog::getIp, query.getIp());
            }
            if (query.getStatus() != null) {
                wrapper.eq(SysLoginLog::getStatus, query.getStatus());
            }
            if (StringUtils.hasText(query.getEvent())) {
                wrapper.eq(SysLoginLog::getEvent, query.getEvent().trim());
            }
            if (StringUtils.hasText(query.getCreateTimeBegin())) {
                wrapper.ge(SysLoginLog::getCreateTime, query.getCreateTimeBegin());
            }
            if (StringUtils.hasText(query.getCreateTimeEnd())) {
                wrapper.le(SysLoginLog::getCreateTime, query.getCreateTimeEnd());
            }
        }
        applyDataScope(wrapper, scope);
        wrapper.orderByDesc(SysLoginLog::getCreateTime).orderByDesc(SysLoginLog::getId);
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

    /**
     * 查询侧只接受参数（ADR 0053）：部门集用 wrapper 的 {@code in}，本人行用 {@code eq}，
     * 两者并集用 {@code or}；空集用常量 {@code 1 = 0} 得到零行，不是全部。{@code user_id}
     * 为空的历史失败行不落任何部门集，也就只在 {@code unrestricted} 下可见。
     */
    private void applyDataScope(LambdaQueryWrapper<SysLoginLog> wrapper, DataScope scope) {
        if (scope == null || scope.isUnrestricted()) {
            return;
        }
        Set<Long> deptIds = scope.getDeptIds();
        Long selfUserId = scope.getSelfUserId();
        if (deptIds.isEmpty() && selfUserId == null) {
            wrapper.apply("1 = 0");
            return;
        }
        wrapper.and(nested -> {
            if (!deptIds.isEmpty()) {
                nested.in(SysLoginLog::getDeptId, deptIds);
            }
            if (selfUserId != null) {
                if (!deptIds.isEmpty()) {
                    nested.or();
                }
                nested.eq(SysLoginLog::getUserId, selfUserId);
            }
        });
    }
}
