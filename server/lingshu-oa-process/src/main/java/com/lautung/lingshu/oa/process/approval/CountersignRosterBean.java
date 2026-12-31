package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.exception.ProcessBlockRecorder;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import org.flowable.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 会签节点名单解析组件（#599）：生成的 BPMN 并行多实例以
 * {@code ${countersignRoster.resolve(execution, 'nodeId')}} 作为集合表达式。
 *
 * <p>进入节点时按冻结 sidecar 规则与当时组织解析名单（复用 {@link ApproverResolver}），
 * 并把名单冻结进流程变量：同一节点后续重算不再变化，后续入职/调岗不自动增减会签人。
 * 解析为空/失败抛 {@link BusinessException}(201)，由引擎事务回滚阻断发起或本次处理，
 * 绝不静默跳过节点（ADR 0069）。
 */
@Component("countersignRoster")
public class CountersignRosterBean {

    /** 会签名单流程变量前缀：节点进入时冻结，供转办同节点限制与重复解析复用。 */
    static final String ROSTER_VARIABLE_PREFIX = "__countersignRoster__";

    private final ApproverSidecarReader sidecarReader;
    private final ApproverResolver approverResolver;
    private final ApproverInitiatorLookup initiatorLookup;
    private final ApproverBackupRecorder backupRecorder;
    private final ProcessBlockRecorder blockRecorder;

    public CountersignRosterBean(
            ApproverSidecarReader sidecarReader,
            ApproverResolver approverResolver,
            ApproverInitiatorLookup initiatorLookup,
            ApproverBackupRecorder backupRecorder,
            ProcessBlockRecorder blockRecorder) {
        this.sidecarReader = sidecarReader;
        this.approverResolver = approverResolver;
        this.initiatorLookup = initiatorLookup;
        this.backupRecorder = backupRecorder;
        this.blockRecorder = blockRecorder;
    }

    /** 会签名单在流程变量里的名称（按节点 id 唯一）。 */
    public static String rosterVariable(String nodeId) {
        return ROSTER_VARIABLE_PREFIX + nodeId;
    }

    /**
     * BPMN 多实例集合表达式唯一调用点：返回冻结的会签人用户名列表。
     * 首次进入节点时解析并写入流程变量，后续同一节点的多实例求值直接复用。
     */
    public List<String> resolve(DelegateExecution execution, String nodeId) {
        if (execution == null || !StringUtils.hasText(nodeId)) {
            throw new BusinessException(201, "会签节点缺少执行上下文");
        }
        String variable = rosterVariable(nodeId);
        List<String> frozen = readRoster(execution.getVariable(variable));
        if (!frozen.isEmpty()) {
            return frozen;
        }
        ApproverSidecar.SidecarRule rule = sidecarReader
                .frozenRules(execution.getProcessDefinitionId()).stream()
                .filter(candidate -> nodeId.equals(candidate.taskDefinitionKey()))
                .findFirst()
                .orElse(null);
        if (rule == null) {
            throw new BusinessException(201, "审批节点[" + nodeId + "]审批人无法解析（规则缺失）");
        }
        if (!rule.countersign()) {
            throw new BusinessException(201, "审批节点[" + nodeId + "]不是会签节点");
        }
        Long processId = initiatorLookup.parseProcessId(execution.getProcessInstanceBusinessKey());
        ApproverResolver.ResolvedApprovers resolved;
        try {
            String initiatorUsername = initiatorLookup.requireUsername(processId);
            ConditionSnapshot snapshot = ApproverInitiatorLookup.requiresSnapshot(rule)
                    ? initiatorLookup.conditionSnapshot(processId) : null;
            resolved = approverResolver.resolve(rule, initiatorUsername, snapshot);
        } catch (BusinessException failure) {
            blockRecorder.recordBlocked(processId, rule, failure);
            throw failure;
        }
        backupRecorder.recordIfUsed(processId, rule, resolved);
        List<String> usernames = resolved.usernames();
        if (usernames.isEmpty()) {
            String label = StringUtils.hasText(rule.nodeName()) ? rule.nodeName() : nodeId;
            BusinessException failure = new BusinessException(201, "审批节点[" + label + "]无人可审");
            blockRecorder.recordBlocked(processId, rule, failure);
            throw failure;
        }
        List<String> roster = new ArrayList<>(usernames);
        execution.setVariable(variable, roster);
        return new ArrayList<>(roster);
    }

    /** 读取流程变量里的名单；不存在/非集合按空名单处理（重新解析）。 */
    public static List<String> readRoster(Object raw) {
        if (!(raw instanceof Collection<?> collection)) {
            return List.of();
        }
        List<String> roster = new ArrayList<>(collection.size());
        for (Object item : collection) {
            if (item instanceof String username && StringUtils.hasText(username)) {
                roster.add(username);
            }
        }
        return roster;
    }
}
