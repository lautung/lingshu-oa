package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublishSchedule;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplatePublishScheduleMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 审批模板预约发布持久化入口（#604，ADR 0086）：行锁读、到期扫描与状态 CAS 收在这里。
 * 状态流转一律条件更新（WHERE status = 'PENDING'），数据库层保证同一预约只生效一次。
 */
@Repository
public class OaProcessTemplatePublishScheduleRepository
        extends CrudRepository<OaProcessTemplatePublishScheduleMapper, ProcessTemplatePublishSchedule> {

    /** 某版本当前待执行预约（最多一条，active_slot 唯一索引兜底）。 */
    public Optional<ProcessTemplatePublishSchedule> findPendingByVersionId(Long versionId) {
        if (versionId == null) return Optional.empty();
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<ProcessTemplatePublishSchedule>()
                .eq(ProcessTemplatePublishSchedule::getProcessTemplateId, versionId)
                .eq(ProcessTemplatePublishSchedule::getStatus,
                        ProcessTemplatePublishSchedule.STATUS_PENDING)));
    }

    /** 待执行预约行锁读：必须排在版本行与模板层行锁之后（全局锁序）。 */
    public Optional<ProcessTemplatePublishSchedule> findPendingByVersionIdForUpdate(Long versionId) {
        if (versionId == null) return Optional.empty();
        return Optional.ofNullable(baseMapper.selectPendingByVersionIdForUpdate(versionId));
    }

    public Optional<ProcessTemplatePublishSchedule> findByIdForUpdate(Long id) {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 某版本最近一条预约（含已执行/失败/取消，后台提醒与历史展示用）。 */
    public Optional<ProcessTemplatePublishSchedule> findLatestByVersionId(Long versionId) {
        if (versionId == null) return Optional.empty();
        return Optional.ofNullable(baseMapper.selectLatestByVersionId(versionId));
    }

    /** 一批版本的最近一条预约（列表页批量装配，避免逐行查询）。 */
    public Map<Long, ProcessTemplatePublishSchedule> findLatestByVersionIds(Collection<Long> versionIds) {
        if (versionIds == null || versionIds.isEmpty()) return Map.of();
        List<ProcessTemplatePublishSchedule> rows = list(new LambdaQueryWrapper<ProcessTemplatePublishSchedule>()
                .in(ProcessTemplatePublishSchedule::getProcessTemplateId, versionIds)
                .orderByAsc(ProcessTemplatePublishSchedule::getId));
        Map<Long, ProcessTemplatePublishSchedule> latest = new LinkedHashMap<>();
        for (ProcessTemplatePublishSchedule row : rows) {
            latest.put(row.getProcessTemplateId(), row);
        }
        return latest;
    }

    /** 到期待执行预约（不含行锁，供调度扫描；逐条在事务内按锁序重新锁定并复核状态）。 */
    public List<ProcessTemplatePublishSchedule> listDuePending(LocalDateTime now) {
        if (now == null) return List.of();
        return baseMapper.selectDuePending(now);
    }

    /** 模板层是否存在待执行预约（用途变更等模板层写动作的锁定判定）。 */
    public boolean existsPendingByTemplateId(Long templateId) {
        if (templateId == null) return false;
        return baseMapper.countPendingByTemplateId(templateId) > 0;
    }

    /** 条件更新：仅 PENDING → EXECUTED，返回 false 表示已被其他实例/取消处理。 */
    public boolean markExecuted(Long id, LocalDateTime executedAt) {
        return transition(id, ProcessTemplatePublishSchedule.STATUS_EXECUTED, executedAt, null);
    }

    /** 条件更新：仅 PENDING → FAILED，记录失败原因（后台提醒）。 */
    public boolean markFailed(Long id, LocalDateTime executedAt, String reason) {
        return transition(id, ProcessTemplatePublishSchedule.STATUS_FAILED, executedAt, reason);
    }

    /** 条件更新：仅 PENDING → CANCELLED，解除版本锁定。 */
    public boolean markCancelled(Long id) {
        return transition(id, ProcessTemplatePublishSchedule.STATUS_CANCELLED, null, null);
    }

    private boolean transition(Long id, String status, LocalDateTime executedAt, String failureReason) {
        if (id == null) return false;
        LambdaUpdateWrapper<ProcessTemplatePublishSchedule> update = new LambdaUpdateWrapper<>();
        update.eq(ProcessTemplatePublishSchedule::getId, id)
                .eq(ProcessTemplatePublishSchedule::getStatus,
                        ProcessTemplatePublishSchedule.STATUS_PENDING)
                .set(ProcessTemplatePublishSchedule::getStatus, status);
        if (executedAt != null) {
            update.set(ProcessTemplatePublishSchedule::getExecutedAt, executedAt);
        }
        if (failureReason != null) {
            update.set(ProcessTemplatePublishSchedule::getFailureReason, failureReason);
        }
        return baseMapper.update(new ProcessTemplatePublishSchedule(), update) > 0;
    }
}
