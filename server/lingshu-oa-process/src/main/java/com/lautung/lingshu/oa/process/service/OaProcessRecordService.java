package com.lautung.lingshu.oa.process.service;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport.ApprovalAction;

/**
 * <p>
 * 审批记录 服务类
 * </p>
 *
 * @since 2023-02-15
 */
public interface OaProcessRecordService {

    /** 唯一账本写入口：动作类型与文案由 {@link ApprovalAction} 一处拥有（ADR 0068）。 */
    void record(Long processId, ApprovalAction action, SysUser operator);
}
