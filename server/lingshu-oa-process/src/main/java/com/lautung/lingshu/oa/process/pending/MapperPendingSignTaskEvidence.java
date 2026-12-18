package com.lautung.lingshu.oa.process.pending;

import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport.AddSignStatus;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * {@link PendingSignTaskEvidence} 的加签任务表实现（#297，ADR 0076）：Repository 只出现在本
 * adapter 内，{@link PendingWorklist} 不依赖加签任务持久化（#456，ADR 0086）。
 */
@Service
public class MapperPendingSignTaskEvidence implements PendingSignTaskEvidence {

    private final OaProcessAddSignTaskRepository addSignTaskRepository;

    public MapperPendingSignTaskEvidence(OaProcessAddSignTaskRepository addSignTaskRepository) {
        this.addSignTaskRepository = addSignTaskRepository;
    }

    @Override
    public List<SignTaskSnapshot> pendingForUser(Long assigneeId, long offset, long limit) {
        if (assigneeId == null || limit <= 0) {
            return List.of();
        }
        return addSignTaskRepository.listPendingForUser(assigneeId, offset, limit).stream()
                .map(MapperPendingSignTaskEvidence::snapshot)
                .toList();
    }

    @Override
    public long countPendingForUser(Long assigneeId) {
        if (assigneeId == null) {
            return 0;
        }
        return addSignTaskRepository.countPendingForUser(assigneeId);
    }

    @Override
    public List<SignTaskSnapshot> pendingForProcess(Long processId) {
        if (processId == null) {
            return List.of();
        }
        return addSignTaskRepository.listByProcessAndStatus(processId, AddSignStatus.PENDING.name())
                .stream()
                .map(MapperPendingSignTaskEvidence::snapshot)
                .toList();
    }

    @Override
    public List<SignTaskSnapshot> pendingByEngineTaskIds(List<String> engineTaskIds) {
        if (engineTaskIds == null || engineTaskIds.isEmpty()) {
            return List.of();
        }
        return addSignTaskRepository.listPendingByEngineTaskIds(engineTaskIds).stream()
                .map(MapperPendingSignTaskEvidence::snapshot)
                .toList();
    }

    private static SignTaskSnapshot snapshot(ProcessAddSignTask task) {
        return new SignTaskSnapshot(
                task.getId(),
                task.getProcessId(),
                task.getEngineTaskId(),
                task.getSignType(),
                task.getAssigneeId(),
                task.getCreateTime());
    }
}
