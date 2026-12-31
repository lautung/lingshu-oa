package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 组织缺员启用备用审批人的账本留痕（#601）：仅在实际启用备用人时写一条系统动作记录，
 * 文案包含定位节点与启用原因（主审批人无法解析的具体原因），目标列记录备用审批人姓名。
 * 未启用备用人（常规解析成功或仅自审排除后失败）不写任何记录。
 */
@Component
public class ApproverBackupRecorder {

    private static final int DESCRIPTION_LIMIT = 255;
    private static final int TARGET_NAME_LIMIT = 200;

    private final OaProcessRecordService processRecordService;
    private final ProcessOrgReadRepository orgReadRepository;

    public ApproverBackupRecorder(
            OaProcessRecordService processRecordService,
            ProcessOrgReadRepository orgReadRepository) {
        this.processRecordService = processRecordService;
        this.orgReadRepository = orgReadRepository;
    }

    /** 解析结果启用备用人时写入审批流转记录；其余情况 no-op。 */
    public void recordIfUsed(Long processId, ApproverSidecar.SidecarRule rule,
                             ApproverResolver.ResolvedApprovers resolved) {
        if (processId == null || rule == null || resolved == null || !resolved.backupUsed()) {
            return;
        }
        String nodeLabel = nodeLabel(rule);
        String reason = StringUtils.hasText(resolved.backupReason())
                ? resolved.backupReason() : "主审批人无法解析";
        String description = truncate(
                "组织缺员，启用备用审批人（" + nodeLabel + "）：" + reason, DESCRIPTION_LIMIT);
        String targetNames = truncate(approverNames(resolved.usernames()), TARGET_NAME_LIMIT);
        processRecordService.recordSystem(processId,
                ProcessApprovalSupport.ApprovalAction.approverFallback(description, targetNames));
    }

    private static String nodeLabel(ApproverSidecar.SidecarRule rule) {
        if (StringUtils.hasText(rule.nodeName())) {
            return "节点[" + rule.nodeName() + "]";
        }
        return rule.order() >= 1
                ? "第 " + rule.order() + " 步"
                : "节点[" + rule.taskDefinitionKey() + "]";
    }

    private String approverNames(List<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return "";
        }
        Map<String, String> names = new HashMap<>();
        for (SysUser user : orgReadRepository.listUsersByUsernames(usernames)) {
            if (user != null && StringUtils.hasText(user.getUsername())) {
                names.put(user.getUsername(), StringUtils.hasText(user.getName())
                        ? user.getName() : user.getUsername());
            }
        }
        return usernames.stream()
                .map(username -> names.getOrDefault(username, username))
                .collect(Collectors.joining("、"));
    }

    private static String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }
}
