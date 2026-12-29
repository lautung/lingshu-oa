package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.flowable.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 受控的服务端条件判断组件（#576，ADR 0092/0094）：生成的 BPMN 排他网关只通过本组件
 * 比较分支选择，不接受客户端指定的路径/结果，也不把管理员输入的字段或阈值拼进引擎表达式。
 *
 * <p>判断只读两项服务端冻结输入：发起时冻结的条件字段快照（引擎变量
 * {@code __conditionSnapshot}）与发布时冻结在 {@code oa-conditions.json} sidecar 里的规则。
 * 异常（字段缺失、金额格式异常等）抛 {@link BusinessException}(201) 让引擎事务回滚并阻断流转，
 * 绝不落入默认分支。
 */
@Component("conditionRoute")
public class ConditionRouteBean {

    private final ConditionSidecarReader sidecarReader;

    public ConditionRouteBean(ConditionSidecarReader sidecarReader) {
        this.sidecarReader = sidecarReader;
    }

    /** BPMN 排他网关条件表达式唯一调用点：当前节点是否选中指定条件分支。 */
    public boolean isSelected(DelegateExecution execution, String conditionNodeId, String branchId) {
        String selected = selectedBranch(execution, conditionNodeId);
        return selected != null && selected.equals(branchId);
    }

    String selectedBranch(DelegateExecution execution, String conditionNodeId) {
        if (execution == null || !StringUtils.hasText(conditionNodeId)) {
            throw new BusinessException(201, "条件判断缺少执行上下文");
        }
        ConditionNodeRules rules = sidecarReader
                .frozenRule(execution.getProcessDefinitionId(), conditionNodeId)
                .orElseThrow(() -> new BusinessException(201, "条件分支规则缺失"));
        Object rawSnapshot = execution.getVariable(ConditionSnapshot.ENGINE_VARIABLE);
        if (!(rawSnapshot instanceof String snapshotJson) || !StringUtils.hasText(snapshotJson)) {
            throw new BusinessException(201, "条件字段快照缺失");
        }
        ConditionSnapshot snapshot;
        try {
            snapshot = ConditionSnapshot.parse(snapshotJson);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(201, "条件字段快照无法读取");
        }
        return ConditionDecisionEngine.decide(rules, snapshot);
    }
}
