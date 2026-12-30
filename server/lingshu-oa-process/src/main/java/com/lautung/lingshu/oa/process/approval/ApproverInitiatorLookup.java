package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 审批发起人回读（ADR 0069）：businessKey=oa_process.id → user_id → username。
 * TASK_CREATED 动态解析与会签名单解析共用同一口径（#599）。
 */
@Component
public class ApproverInitiatorLookup {

    private final ProcessOrgReadRepository orgReadRepository;

    public ApproverInitiatorLookup(ProcessOrgReadRepository orgReadRepository) {
        this.orgReadRepository = orgReadRepository;
    }

    /** 解析发起人用户名；缺失审批行或发起人时显式 201 失败。 */
    public String requireUsername(String businessKey) {
        if (!StringUtils.hasText(businessKey)) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        long processId;
        try {
            processId = Long.parseLong(businessKey.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        // ADR 0050：手写 SQL 不吃 @TableLogic，oa_process/sys_user 直读的存活过滤显式写进 XML。
        Long userId = orgReadRepository.findProcessApplicantId(processId).orElse(null);
        if (userId == null) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        String username = orgReadRepository.findAliveUsernameById(userId).orElse(null);
        if (username == null) {
            throw new BusinessException(201, "审批人无法解析：发起人不存在");
        }
        return username;
    }
}
