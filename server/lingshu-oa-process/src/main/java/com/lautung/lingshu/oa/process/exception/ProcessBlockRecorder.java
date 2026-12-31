package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.approval.ApproverResolutionException;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 无人可审阻断的留痕与恢复（#602，P4b）：审批人解析失败时记录阻塞的审批/节点/原因
 * （独立事务落库，不随引擎回滚消失）；发起成功或处理成功推进后把对应阻断置为已恢复。
 */
@Component
public class ProcessBlockRecorder {

    private static final Logger log = LoggerFactory.getLogger(ProcessBlockRecorder.class);

    public static final String PHASE_START = "START";
    public static final String PHASE_MIDWAY = "MIDWAY";
    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_RESOLVED = "RESOLVED";

    private static final int REASON_LIMIT = 500;

    private final OaProcessRepository processRepository;
    private final OaProcessExceptionRepository exceptionRepository;
    private final ProcessBlockStore blockStore;

    public ProcessBlockRecorder(OaProcessRepository processRepository,
                                OaProcessExceptionRepository exceptionRepository,
                                ProcessBlockStore blockStore) {
        this.processRepository = processRepository;
        this.exceptionRepository = exceptionRepository;
        this.blockStore = blockStore;
    }

    /**
     * 记录一次审批人解析阻断。当前事务可见 oa_process 行（发起时尚未提交也能读取），
     * 写入走独立事务持久化。
     */
    public void recordBlocked(Long processId, ApproverSidecar.SidecarRule rule, BusinessException failure) {
        if (processId == null || rule == null || failure == null) {
            return;
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            return;
        }
        boolean midway = StringUtils.hasText(process.getProcessInstanceId());
        ProcessException row = new ProcessException();
        row.setProcessId(midway ? processId : null);
        row.setProcessTemplateId(process.getProcessTemplateId());
        row.setApplicantId(process.getUserId());
        row.setPhase(midway ? PHASE_MIDWAY : PHASE_START);
        row.setNodeId(rule.taskDefinitionKey());
        row.setNodeName(nodeLabel(rule));
        row.setReason(reason(failure));
        row.setStatus(STATUS_OPEN);
        try {
            blockStore.saveOrUpdateOpen(row);
        } catch (RuntimeException storeFailure) {
            // 评审 OCR2 S6（ADR 0100）：阻断留痕失败不得覆盖原始 201 业务失败与回滚语义，只记告警。
            log.warn("Unable to persist approval block record processId={} nodeId={}",
                    processId, rule.taskDefinitionKey(), storeFailure);
        }
    }

    /** 发起成功后清除该申请人+模板版本的发起阻断记录。 */
    public void resolveStartBlocked(Long applicantId, Long processTemplateId) {
        for (ProcessException row
                : exceptionRepository.listOpenStartByApplicantAndTemplate(applicantId, processTemplateId)) {
            resolve(row);
        }
    }

    /** 审批终结（通过/拒绝/撤回）后清除该审批的全部中途阻断记录。 */
    public void resolveForProcess(Long processId) {
        for (ProcessException row : exceptionRepository.listOpenByProcessId(processId)) {
            resolve(row);
        }
    }

    /**
     * 非终态推进只解除本次实际越过/新到达节点的阻断（评审 5107757249）：并行路径 A 仍卡在
     * 阻断节点时，路径 B 的通过不得把它一并清成已恢复。
     */
    public void resolveForProcessNodes(Long processId, java.util.Collection<String> nodeIds) {
        if (processId == null || nodeIds == null || nodeIds.isEmpty()) {
            return;
        }
        java.util.Set<String> targets = nodeIds.stream()
                .filter(StringUtils::hasText)
                .collect(java.util.stream.Collectors.toSet());
        if (targets.isEmpty()) {
            return;
        }
        for (ProcessException row : exceptionRepository.listOpenByProcessId(processId)) {
            if (targets.contains(row.getNodeId())) {
                resolve(row);
            }
        }
    }

    private void resolve(ProcessException row) {
        row.setStatus(STATUS_RESOLVED);
        exceptionRepository.updateById(row);
    }

    static String nodeLabel(ApproverSidecar.SidecarRule rule) {
        if (StringUtils.hasText(rule.nodeName())) {
            return rule.nodeName();
        }
        if (rule.order() >= 1) {
            return "第 " + rule.order() + " 步";
        }
        return rule.taskDefinitionKey();
    }

    static String reason(BusinessException failure) {
        String message = StringUtils.hasText(failure.getMessage()) ? failure.getMessage() : failure.getMsg();
        if (message == null) {
            message = "";
        }
        if (failure instanceof ApproverResolutionException resolution
                && StringUtils.hasText(resolution.reason())) {
            message = message + "：" + resolution.reason();
        }
        return truncate(message, REASON_LIMIT);
    }

    private static String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }
}
