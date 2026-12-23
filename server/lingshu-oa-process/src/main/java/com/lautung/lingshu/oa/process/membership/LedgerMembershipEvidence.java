package com.lautung.lingshu.oa.process.membership;

import com.lautung.lingshu.oa.process.ProcessApprovalSupport.ApprovalActionType;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * {@link MembershipLedgerEvidence} 的账本实现：动作记录查 oa_process_record，动作类型
 * 白名单在此收口。加签任务事实（未决批次、加签人）由待处理 module 的
 * {@code PendingSignTaskEvidence} 供给，本类不再读 oa_process_add_sign_task。
 */
@Service
public class LedgerMembershipEvidence implements MembershipLedgerEvidence {

    private final OaProcessRecordRepository processRecordRepository;

    public LedgerMembershipEvidence(OaProcessRecordRepository processRecordRepository) {
        this.processRecordRepository = processRecordRepository;
    }

    @Override
    public boolean hasDecisionBy(Long processId, Long userId) {
        if (processId == null || userId == null) {
            return false;
        }
        return processRecordRepository.countByProcessAndOperatorAndActions(
                processId, userId,
                List.of(ApprovalActionType.APPROVE.name(), ApprovalActionType.REJECT.name())) > 0;
    }

    @Override
    public boolean hasTransferBy(Long processId, Long userId) {
        if (processId == null || userId == null) {
            return false;
        }
        return processRecordRepository.countByProcessAndOperatorAndActions(
                processId, userId, List.of(ApprovalActionType.TRANSFER.name())) > 0;
    }

    @Override
    public boolean hasAddSignBy(Long processId, Long userId) {
        if (processId == null || userId == null) {
            return false;
        }
        return processRecordRepository.countByProcessAndOperatorAndActions(
                processId, userId, List.of(ApprovalActionType.ADD_SIGN.name())) > 0;
    }
}
