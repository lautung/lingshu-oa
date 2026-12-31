package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 审批人解析的共用上下文（ADR 0069/#595/#599）：businessKey=oa_process.id → 发起人用户名与
 * 发起时冻结的条件字段快照。TASK_CREATED 动态解析与会签名单解析共用同一口径。
 */
@Component
public class ApproverInitiatorLookup {

    private static final Logger log = LoggerFactory.getLogger(ApproverInitiatorLookup.class);

    private final ProcessOrgReadRepository orgReadRepository;

    public ApproverInitiatorLookup(ProcessOrgReadRepository orgReadRepository) {
        this.orgReadRepository = orgReadRepository;
    }

    /** 解析 businessKey 里的审批主键；缺失或非数字显式 201 失败。 */
    public Long parseProcessId(String businessKey) {
        if (!StringUtils.hasText(businessKey)) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        try {
            return Long.parseLong(businessKey.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
    }

    /** 解析发起人用户名；缺失审批行或发起人时显式 201 失败。 */
    public String requireUsername(String businessKey) {
        return requireUsername(parseProcessId(businessKey));
    }

    /** 按审批主键解析发起人用户名（ADR 0050：直读 XML 显式存活过滤）。 */
    public String requireUsername(Long processId) {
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

    /** 原部门/目标部门负责人来源需要发起时冻结的条件字段快照取部门标识（#595）；备用审批人同样可能需要（#601）。 */
    public static boolean requiresSnapshot(ApproverSidecar.SidecarRule rule) {
        return requiresSnapshot(rule.sourceType()) || requiresSnapshot(rule.backupSourceType());
    }

    private static boolean requiresSnapshot(String sourceType) {
        ApproverSourceType parsed = ApproverSourceType.of(sourceType);
        return parsed != null && parsed.deptField() != null;
    }

    /** 读取审批发起时冻结的条件字段快照；缺失或无法解析返回 null（由解析器显式失败）。 */
    public ConditionSnapshot conditionSnapshot(Long processId) {
        String json = orgReadRepository.findConditionSnapshotByProcessId(processId).orElse(null);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return ConditionSnapshot.parse(json);
        } catch (IllegalArgumentException invalid) {
            log.warn("审批条件字段快照无法解析 processId={}", processId);
            return null;
        }
    }
}
