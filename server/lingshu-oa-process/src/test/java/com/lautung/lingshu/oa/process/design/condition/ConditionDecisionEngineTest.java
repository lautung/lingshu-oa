package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 受控条件判断（#576，ADR 0092/0094）：精确十进制、优先级、首条命中、默认分支与异常。 */
class ConditionDecisionEngineTest {

    private static ConditionNodeRules rules(List<ConditionNodeRules.ConditionBranch> branches) {
        return new ConditionNodeRules("cond_1", "金额分流", branches, "cond_1_default");
    }

    private static ConditionNodeRules.ConditionBranch branch(String id, ConditionNodeRules.ConditionRule... rules) {
        return new ConditionNodeRules.ConditionBranch(
                id, id, List.of(new ConditionNodeRules.ConditionGroup(List.of(rules))));
    }

    private static ConditionNodeRules.ConditionRule rule(String field, String operator, String value, String valueTo) {
        return new ConditionNodeRules.ConditionRule(field, operator, value, valueTo);
    }

    private static ConditionSnapshot snapshot(String amount) {
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        fields.put("amount", new ConditionSnapshot.Field("amount", "报销金额", ConditionFieldType.AMOUNT, amount));
        fields.put("dept", new ConditionSnapshot.Field("dept", "部门", ConditionFieldType.TEXT, "801"));
        return new ConditionSnapshot(fields);
    }

    @Test
    void exactDecimalBoundaryAndFirstMatchByPriority() {
        ConditionNodeRules rules = rules(List.of(
                branch("over_5000", rule("amount", "GT", "5000", "")),
                branch("over_10000", rule("amount", "GT", "10000", ""))));

        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("4999.99")));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("5000.00")));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("5000")));
        assertEquals("over_5000", ConditionDecisionEngine.decide(rules, snapshot("5000.01")));
        // 顺序即优先级：10000.01 先命中超过 5000 的分支，在后面的超过 10000 永远不会被选中。
        assertEquals("over_5000", ConditionDecisionEngine.decide(rules, snapshot("10000.01")));
        // 精确十进制：double 会舍入成 5000.0 的极小数仍能判出大于。
        assertEquals("over_5000", ConditionDecisionEngine.decide(rules, snapshot("5000.000000000000000000000001")));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("4999.999999999999999999999999")));
    }

    @Test
    void reorderingBranchesChangesPriorityForOverlappingThresholds() {
        ConditionNodeRules rules = rules(List.of(
                branch("over_10000", rule("amount", "GT", "10000", "")),
                branch("over_5000", rule("amount", "GT", "5000", ""))));

        assertEquals("over_5000", ConditionDecisionEngine.decide(rules, snapshot("10000")));
        assertEquals("over_10000", ConditionDecisionEngine.decide(rules, snapshot("10000.01")));
        assertEquals("over_5000", ConditionDecisionEngine.decide(rules, snapshot("5000.01")));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("5000.00")));
    }

    @Test
    void supportsAllNumericOperatorsAndGroupsAndOr() {
        ConditionNodeRules rules = new ConditionNodeRules("cond_1", "组合", List.of(
                new ConditionNodeRules.ConditionBranch("b1", "区间组合", List.of(
                        new ConditionNodeRules.ConditionGroup(List.of(
                                rule("amount", "BETWEEN", "100", "200"),
                                rule("amount", "GT", "120", ""))),
                        new ConditionNodeRules.ConditionGroup(List.of(
                                rule("amount", "LTE", "50", ""))))),
                branch("b2", rule("amount", "EQ", "250", ""))),
                "default");

        assertEquals("b1", ConditionDecisionEngine.decide(rules, snapshot("150")));
        assertEquals("b1", ConditionDecisionEngine.decide(rules, snapshot("50")));
        assertEquals("b2", ConditionDecisionEngine.decide(rules, snapshot("250")));
        assertEquals("default", ConditionDecisionEngine.decide(rules, snapshot("110")));
        assertEquals("default", ConditionDecisionEngine.decide(rules, snapshot("300")));
        assertEquals("default", ConditionDecisionEngine.decide(rules, snapshot("600")));
        // 区间内但不同时满足组内第二条（>120）时不命中第一条分支，也不命中 EQ 250。
        assertEquals("default", ConditionDecisionEngine.decide(rules, snapshot("115")));
    }

    @Test
    void optionalEmptyComparisonsDoNotMatchAndFallToDefault() {
        ConditionNodeRules rules = rules(List.of(
                branch("over", rule("amount", "GT", "0", "")),
                branch("not_zero", rule("amount", "NE", "0", ""))));

        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot(null)));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("")));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules, snapshot("   ")));
    }

    @Test
    void malformedAmountOrMissingFieldStopsFlowInsteadOfDefaultBranch() {
        ConditionNodeRules rules = rules(List.of(
                branch("over", rule("amount", "GT", "5000", ""))));

        for (String malformed : List.of("abc", "NaN", "Infinity", "5000元", "1,000")) {
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> ConditionDecisionEngine.decide(rules, snapshot(malformed)), malformed);
            assertEquals(201, failure.getCode());
            assertEquals("金额格式异常：字段[报销金额]", failure.getMsg());
        }

        Map<String, ConditionSnapshot.Field> missing = new LinkedHashMap<>();
        missing.put("other", new ConditionSnapshot.Field("other", "其他", ConditionFieldType.NUMBER, "1"));
        BusinessException failure = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(rules, new ConditionSnapshot(missing)));
        assertEquals("条件字段[amount]缺少本次审批快照值", failure.getMsg());

        BusinessException invalidThreshold = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("amount", "GT", "abc", "")))),
                        snapshot("5000.01")));
        assertEquals("条件字段[报销金额]判断阈值无效", invalidThreshold.getMsg());
    }
    @Test
    void deptAndUserMembershipSupportInAndNotInWithMultipleIds() {
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        fields.put("applicantDeptId", new ConditionSnapshot.Field(
                "applicantDeptId", "申请部门", ConditionFieldType.DEPT, "801"));
        fields.put("applicantId", new ConditionSnapshot.Field(
                "applicantId", "申请人", ConditionFieldType.USER, "4"));
        ConditionSnapshot snapshot = new ConditionSnapshot(fields);
        ConditionNodeRules rules = new ConditionNodeRules("cond_1", "组织分流", List.of(
                branch("rd", rule("applicantDeptId", "IN", "801,802", "")),
                branch("not_finance_applicant", rule("applicantId", "NOT_IN", "5,6", "")),
                branch("other", rule("applicantDeptId", "NOT_IN", "801", ""))),
                "cond_1_default");

        assertEquals("rd", ConditionDecisionEngine.decide(rules, snapshot));
        // 第一条已命中，按优先级不再看后面的；去掉部门分支后看人员条件。
        ConditionNodeRules userOnly = new ConditionNodeRules("cond_1", "人员分流", List.of(
                branch("not_finance_applicant", rule("applicantId", "NOT_IN", "5,6", "")),
                branch("finance", rule("applicantId", "IN", "5,6", ""))),
                "cond_1_default");
        assertEquals("not_finance_applicant", ConditionDecisionEngine.decide(userOnly, snapshot));

        ConditionNodeRules deptOnly = new ConditionNodeRules("cond_1", "部门分流", List.of(
                branch("other", rule("applicantDeptId", "NOT_IN", "801", ""))),
                "cond_1_default");
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(deptOnly, snapshot));

        BusinessException badActual = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(deptOnly, new ConditionSnapshot(Map.of(
                        "applicantDeptId", new ConditionSnapshot.Field(
                                "applicantDeptId", "申请部门", ConditionFieldType.DEPT, "dept-x")))));
        assertEquals(201, badActual.getCode());
        assertEquals("条件字段[申请部门]取值异常", badActual.getMessage());
    }
}
