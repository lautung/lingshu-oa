package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport.ApprovalAction;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 审批记录 服务实现类
 * </p>
 *
 * @since 2023-02-15
 */
@Service
public class OaProcessRecordServiceImpl implements OaProcessRecordService {

    private final OaProcessRecordRepository processRecordRepository;

    public OaProcessRecordServiceImpl(OaProcessRecordRepository processRecordRepository) {
        this.processRecordRepository = processRecordRepository;
    }

    @Override
    public void record(Long processId, ApprovalAction action, SysUser operator) {
        save(processId, action, operator.getName(), operator.getId());
    }

    @Override
    public void recordSystem(Long processId, ApprovalAction action) {
        save(processId, action, "系统", null);
    }

    private void save(Long processId, ApprovalAction action, String operateUser, Long operateUserId) {
        ProcessRecord processRecord = new ProcessRecord();
        processRecord.setProcessId(processId);
        processRecord.setActionType(action.actionType().name());
        processRecord.setStatus(action.status());
        processRecord.setDescription(action.description());
        processRecord.setTargetUserId(action.targetUserId());
        processRecord.setTargetUserName(action.targetUserName());
        processRecord.setPreviousUserId(action.previousUserId());
        processRecord.setPreviousUserName(action.previousUserName());
        processRecord.setReason(action.reason());
        processRecord.setOperateUser(operateUser);
        processRecord.setOperateUserId(operateUserId);
        processRecordRepository.save(processRecord);
    }
}
