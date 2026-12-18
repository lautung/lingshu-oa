package com.lautung.lingshu.oa.process.service;

/**
 * 审批账本服务：办事写动作与详情读。列表读走 {@link com.lautung.lingshu.oa.process.read.ApprovalListReader}（#181）。
 */
public interface OaProcessService extends Approval {

    /** 仍在审批中的审批数（切库再部署前的进行中检查）。 */
    long countInProgress();
}
