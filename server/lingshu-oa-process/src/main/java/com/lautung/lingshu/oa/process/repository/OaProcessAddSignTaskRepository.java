package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.process.mapper.OaProcessAddSignTaskMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 加签任务持久化入口（#456，ADR 0086）：待处理分页/计数、批次状态迁移与销毁收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class OaProcessAddSignTaskRepository
        extends CrudRepository<OaProcessAddSignTaskMapper, ProcessAddSignTask> {

    /** 待处理第三源：该用户的未决加签任务，最新在前；原生 LIMIT/OFFSET。 */
    public List<ProcessAddSignTask> listPendingForUser(Long assigneeId, long offset, long limit) {
        return baseMapper.selectPendingForUser(assigneeId, offset, limit);
    }

    /** 待处理第三源计数：PENDING 加签任务数。 */
    public long countPendingForUser(Long assigneeId) {
        return baseMapper.countPendingForUser(assigneeId);
    }

    /** 挂起/批次判定：这些引擎任务上的未决加签任务。 */
    public List<ProcessAddSignTask> listPendingByEngineTaskIds(List<String> engineTaskIds) {
        return baseMapper.selectPendingByEngineTaskIds(engineTaskIds);
    }

    /** 某审批上指定状态的加签任务（原始事实快照）。 */
    public List<ProcessAddSignTask> listByProcessAndStatus(Long processId, String status) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessAddSignTask>()
                .eq(ProcessAddSignTask::getProcessId, processId)
                .eq(ProcessAddSignTask::getStatus, status));
    }

    /**
     * 多个审批的指定状态加签任务（评审 5107757262）：按 PageWindow.MAX_LIMIT 分片批量回读，
     * 供异常清单一次取回范围内审批的未决加签任务再分组装配。
     */
    public List<ProcessAddSignTask> listByProcessIdsAndStatus(Collection<Long> processIds, String status) {
        if (processIds == null || processIds.isEmpty()) {
            return List.of();
        }
        List<Long> distinct = processIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        List<ProcessAddSignTask> rows = new ArrayList<>();
        int batchSize = (int) PageWindow.MAX_LIMIT;
        for (int start = 0; start < distinct.size(); start += batchSize) {
            int end = Math.min(distinct.size(), start + batchSize);
            rows.addAll(baseMapper.selectList(new LambdaQueryWrapper<ProcessAddSignTask>()
                    .in(ProcessAddSignTask::getProcessId, distinct.subList(start, end))
                    .eq(ProcessAddSignTask::getStatus, status)));
        }
        return rows;
    }

    /** 条件状态迁移：只有当前仍为 expectedStatus 才更新，返回影响行数。 */
    public int transitionPendingStatus(Long id, String expectedStatus, String nextStatus) {
        return baseMapper.update(null, new LambdaUpdateWrapper<ProcessAddSignTask>()
                .eq(ProcessAddSignTask::getId, id)
                .eq(ProcessAddSignTask::getStatus, expectedStatus)
                .set(ProcessAddSignTask::getStatus, nextStatus));
    }

    /** 批次收口判定：该引擎任务本批次仍为 pendingStatus 的行，锁定读（FOR UPDATE）。 */
    public List<ProcessAddSignTask> listPendingBatchForUpdate(
            String engineTaskId, Integer batchNo, String pendingStatus) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessAddSignTask>()
                .eq(ProcessAddSignTask::getEngineTaskId, engineTaskId)
                .eq(ProcessAddSignTask::getBatchNo, batchNo)
                .eq(ProcessAddSignTask::getStatus, pendingStatus)
                .last("FOR UPDATE"));
    }

    /** 审批终态时销毁该审批未决加签任务并记录取消原因，返回影响行数。 */
    public int destroyPendingByProcessId(
            Long processId, String pendingStatus, String destroyedStatus, String cancelReason) {
        return baseMapper.update(null, new LambdaUpdateWrapper<ProcessAddSignTask>()
                .eq(ProcessAddSignTask::getProcessId, processId)
                .eq(ProcessAddSignTask::getStatus, pendingStatus)
                .set(ProcessAddSignTask::getStatus, destroyedStatus)
                .set(ProcessAddSignTask::getCancelReason, cancelReason));
    }

    /** 同一引擎任务历史批次号投影（只取 batch_no 列）。 */
    public List<ProcessAddSignTask> listBatchNosByEngineTaskId(String engineTaskId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessAddSignTask>()
                .eq(ProcessAddSignTask::getEngineTaskId, engineTaskId)
                .select(ProcessAddSignTask::getBatchNo));
    }
}
