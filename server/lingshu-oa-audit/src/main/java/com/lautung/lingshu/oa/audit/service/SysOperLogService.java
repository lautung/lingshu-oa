package com.lautung.lingshu.oa.audit.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.repository.SysOperLogRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.system.SysOperLogQueryVo;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 操作日志的查询面（ADR 0054/0057，#214；#448 四层化）。
 *
 * <p>审计表是历史事实：所有读都直接打 {@code sys_oper_log}，没有 {@code is_deleted} 逻辑，
 * 删除与清空都是物理删除。数据范围只接参数——部门列 {@code dept_id}、本人列 {@code oper_id}，
 * 条件查询、分页、排序与数据范围封装在 {@link SysOperLogRepository} 的语义方法里。
 */
@Service
public class SysOperLogService {

    private final SysOperLogRepository operLogRepository;

    public SysOperLogService(SysOperLogRepository operLogRepository) {
        this.operLogRepository = operLogRepository;
    }

    /** 分页列表：稳定排序 {@code create_time DESC, id DESC}（ADR 0045 的纪律）。 */
    public IPage<SysOperLog> page(Page<SysOperLog> page, SysOperLogQueryVo query, DataScope scope) {
        return operLogRepository.pageByFilter(page, query, scope);
    }

    /**
     * 详情：范围条件与列表同源，范围外的 id 返回 {@code null}，不先读整行再丢弃。
     */
    public SysOperLog get(Long id, DataScope scope) {
        if (id == null) {
            return null;
        }
        return operLogRepository.findByIdInScope(id, scope).orElse(null);
    }

    /**
     * 按 id 批量物理删除。空列表（含全 null 元素）是明确拒绝，不是幂等无操作（ADR 0040）。
     *
     * @return 至少删掉一行时为 {@code true}；id 全不存在时为 {@code false}（控制器落 201「失败」）。
     */
    public boolean removeByIds(List<Long> idList) {
        Set<Long> ids = new LinkedHashSet<>();
        if (idList != null) {
            idList.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            throw new BusinessException(201, "删除列表不能为空");
        }
        return operLogRepository.deleteByIds(ids);
    }

    /** 清空：物理 {@code DELETE} 全表，返回删除行数（0 行也算成功清空）。 */
    public int clean() {
        return operLogRepository.clean();
    }
}
