package com.lautung.lingshu.oa.process.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessConditionRecord;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.repository.OaProcessConditionRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * 真实 Flowable 分流判断记录的唯一写入点（#580，ADR 0094）：只在真实路由经过条件节点时写入，
 * 按「审批 + 条件节点」幂等追加一条不可变记录；模拟与只读重放不经过本类。
 *
 * <p>版本信息取审批发起时绑定的模板版本行（{@code oa_process.process_template_id}）当前快照，
 * 条件节点/命中分支名称取发布时冻结在 sidecar 里的规则；后续模板修订、发布新版本不改历史行。
 */
@Component
public class ConditionRecordRecorder {

    /** 单条判断记录序列化字段（UTF-8 字节）上限：与快照容量同口径，超限在写入前明确 201 拒绝。 */
    public static final int MAX_SERIALIZED_BYTES = 1_048_576;

    private final OaProcessConditionRecordRepository recordRepository;
    private final OaProcessRepository processRepository;
    private final OaProcessTemplateRepository templateRepository;

    public ConditionRecordRecorder(
            OaProcessConditionRecordRepository recordRepository,
            OaProcessRepository processRepository,
            OaProcessTemplateRepository templateRepository) {
        this.recordRepository = recordRepository;
        this.processRepository = processRepository;
        this.templateRepository = templateRepository;
    }

    /**
     * 追加一条判断记录。同一审批同一条件节点已经存在记录时保持原记录不覆盖；缺少审批上下文
     * 或规则节点标识时显式 201 失败，不静默丢记录。
     */
    public void record(
            String businessKey,
            ConditionNodeRules rules,
            ConditionSnapshot snapshot,
            ConditionDecisionEngine.Decision decision) {
        if (!StringUtils.hasText(businessKey) || !StringUtils.hasText(rules.nodeId()) || decision == null) {
            throw new BusinessException(201, "条件判断记录缺少审批上下文");
        }
        long processId;
        try {
            processId = Long.parseLong(businessKey.trim());
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件判断记录缺少审批上下文");
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            throw new BusinessException(201, "条件判断记录缺少审批上下文");
        }
        if (recordRepository.existsByProcessIdAndConditionNodeId(processId, rules.nodeId())) {
            return;
        }
        ProcessTemplate version = process.getProcessTemplateId() == null
                ? null : templateRepository.getById(process.getProcessTemplateId());
        String fieldValues = ConditionRecordJson.writeFields(
                ConditionRecordJson.involvedFields(rules, snapshot, decision));
        String evaluations = ConditionRecordJson.writeEvaluations(
                ConditionRecordJson.evaluations(decision));
        requireWithinLimit(fieldValues, "字段值");
        requireWithinLimit(evaluations, "求值结果");
        ProcessConditionRecord record = new ProcessConditionRecord();
        record.setProcessId(processId);
        record.setTemplateVersionId(process.getProcessTemplateId());
        record.setTemplateDefinitionId(version == null ? null : version.getTemplateId());
        record.setTemplateVersionNo(version == null ? null : version.getVersionNo());
        record.setTemplateName(version == null ? null : version.getName());
        record.setConditionNodeId(rules.nodeId());
        record.setConditionNodeName(rules.nodeName());
        record.setFieldValues(fieldValues);
        record.setSelectedBranchId(decision.selectedBranchId());
        record.setSelectedBranchName(ConditionRecordJson.branchName(
                rules, decision.selectedBranchId(), decision.defaultBranch()));
        record.setDefaultBranch(decision.defaultBranch() ? 1 : 0);
        record.setEvaluations(evaluations);
        record.setDecidedAt(new Date());
        recordRepository.save(record);
    }

    private static void requireWithinLimit(String text, String part) {
        if (text != null && text.getBytes(StandardCharsets.UTF_8).length > MAX_SERIALIZED_BYTES) {
            throw new BusinessException(201, "条件判断记录" + part + "超过大小上限");
        }
    }
}
