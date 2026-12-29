package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;

/**
 * 冻结在一处分流（条件节点）里的判断规则（ADR 0092）：分支按显示顺序排列，
 * 判断时只走第一条命中的分支；全部未命中才走默认分支。
 */
public record ConditionNodeRules(
        String nodeId,
        String nodeName,
        List<ConditionBranch> branches,
        String defaultBranchId) {

    public ConditionNodeRules {
        branches = branches == null ? List.of() : List.copyOf(branches);
    }

    public record ConditionBranch(String id, String name, List<ConditionGroup> groups) {
        public ConditionBranch {
            groups = groups == null ? List.of() : List.copyOf(groups);
        }
    }

    public record ConditionGroup(List<ConditionRule> conditions) {
        public ConditionGroup {
            conditions = conditions == null ? List.of() : List.copyOf(conditions);
        }
    }

    public record ConditionRule(String field, String operator, String value, String valueTo) {
    }
}
