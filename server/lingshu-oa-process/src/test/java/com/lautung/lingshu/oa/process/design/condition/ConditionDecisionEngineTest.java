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

        BusinessException hugeSnapshot = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(rules, snapshot("1e100000")));
        assertEquals(201, hugeSnapshot.getCode());
        assertEquals("金额格式异常：字段[报销金额]", hugeSnapshot.getMsg());
        BusinessException hugeThreshold = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("amount", "GT", "1e100000", "")))),
                        snapshot("5000.01")));
        assertEquals(201, hugeThreshold.getCode());
        assertEquals("条件字段[报销金额]判断阈值无效", hugeThreshold.getMsg());
    }
    @Test
    void detailedDecisionRecordsOnlyActuallyEvaluatedRulesAcrossShortCircuits() {
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        fields.put("amount", new ConditionSnapshot.Field(
                "amount", "报销金额", ConditionFieldType.AMOUNT, "100"));
        fields.put("remark", new ConditionSnapshot.Field(
                "remark", "备注", ConditionFieldType.TEXT, "urgent"));
        fields.put("level", new ConditionSnapshot.Field(
                "level", "级别", ConditionFieldType.TEXT, "vip"));
        ConditionSnapshot snapshot = new ConditionSnapshot(fields);
        ConditionNodeRules rules = new ConditionNodeRules("cond_1", "短路分流", List.of(
                new ConditionNodeRules.ConditionBranch("b1", "大额且加急", List.of(
                        new ConditionNodeRules.ConditionGroup(List.of(
                                rule("amount", "GT", "5000", ""),
                                rule("remark", "EQ", "urgent", ""))))),
                branch("b2", rule("level", "EQ", "vip", ""))),
                "cond_1_default");

        ConditionDecisionEngine.Decision shortGroup = ConditionDecisionEngine.decideDetailed(rules, snapshot);
        assertEquals("b2", shortGroup.selectedBranchId());
        assertEquals(List.of("b1", "b2"),
                shortGroup.evaluatedBranches().stream()
                        .map(ConditionDecisionEngine.BranchEvaluation::branchId).toList());
        assertEquals(List.of("amount", "level"),
                shortGroup.evaluatedRules().stream()
                        .map(ConditionDecisionEngine.RuleEvaluation::field).toList());
        assertEquals(false, shortGroup.evaluatedRules().get(0).matched());
        assertEquals(true, shortGroup.evaluatedRules().get(1).matched());

        Map<String, ConditionSnapshot.Field> large = new LinkedHashMap<>(fields);
        large.put("amount", new ConditionSnapshot.Field(
                "amount", "报销金额", ConditionFieldType.AMOUNT, "6000"));
        ConditionDecisionEngine.Decision firstHit = ConditionDecisionEngine.decideDetailed(
                rules, new ConditionSnapshot(large));
        assertEquals("b1", firstHit.selectedBranchId());
        assertEquals(List.of("b1"),
                firstHit.evaluatedBranches().stream()
                        .map(ConditionDecisionEngine.BranchEvaluation::branchId).toList());
        assertEquals(List.of("amount", "remark"),
                firstHit.evaluatedRules().stream()
                        .map(ConditionDecisionEngine.RuleEvaluation::field).toList());
        assertEquals(true, firstHit.evaluatedRules().stream().allMatch(
                ConditionDecisionEngine.RuleEvaluation::matched));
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

    private static ConditionSnapshot fields(ConditionSnapshot.Field... fields) {
        Map<String, ConditionSnapshot.Field> map = new LinkedHashMap<>();
        for (ConditionSnapshot.Field field : fields) {
            map.put(field.field(), field);
        }
        return new ConditionSnapshot(map);
    }

    private static ConditionSnapshot.Field field(String field, ConditionFieldType type, Object value) {
        return new ConditionSnapshot.Field(field, field, type, value);
    }

    @Test
    void optionOperatorsSupportEqualNotEqualAndOneOf() {
        ConditionSnapshot snapshot = fields(
                field("level", ConditionFieldType.OPTION, "vip"),
                field("normal", ConditionFieldType.OPTION, "normal"));

        assertEquals("eq", ConditionDecisionEngine.decide(
                rules(List.of(branch("eq", rule("level", "EQ", "vip", "")))), snapshot));
        assertEquals("ne", ConditionDecisionEngine.decide(
                rules(List.of(branch("ne", rule("level", "NE", "normal", "")))), snapshot));
        assertEquals("one_of", ConditionDecisionEngine.decide(
                rules(List.of(branch("one_of", rule("level", "ONE_OF", "normal,vip", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("ne", rule("level", "NE", "vip", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("one_of", rule("level", "ONE_OF", "gold,normal", "")))), snapshot));
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("level", "GT", "a", "")))), snapshot));
        assertEquals("条件字段[level]的比较方式无效", invalid.getMessage());
        BusinessException missing = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("level", "ONE_OF", "", "")))), snapshot));
        assertEquals("条件字段[level]缺少判断阈值", missing.getMessage());
    }

    @Test
    void multiOptionSupportsContainsAnyAndContainsAll() {
        ConditionSnapshot snapshot = fields(
                field("tags", ConditionFieldType.MULTI_OPTION, List.of("ot", "trip")));

        assertEquals("any", ConditionDecisionEngine.decide(
                rules(List.of(branch("any", rule("tags", "CONTAINS_ANY", "x,ot", "")))), snapshot));
        assertEquals("all", ConditionDecisionEngine.decide(
                rules(List.of(branch("all", rule("tags", "CONTAINS_ALL", "ot,trip", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("any", rule("tags", "CONTAINS_ANY", "x,y", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("all", rule("tags", "CONTAINS_ALL", "ot,travel", "")))), snapshot));
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("tags", "EQ", "ot", "")))), snapshot));
        assertEquals("条件字段[tags]的比较方式无效", invalid.getMessage());
        BusinessException malformed = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("any", rule("tags", "CONTAINS_ANY", "ot", "")))),
                        fields(field("tags", ConditionFieldType.MULTI_OPTION, "ot,trip"))));
        assertEquals("多选格式异常：字段[tags]", malformed.getMessage());
    }

    @Test
    void optionJsonArrayThresholdsPreserveSpacesCommasSemicolonsAndQuotes() {
        ConditionSnapshot snapshot = fields(
                field("level", ConditionFieldType.OPTION, "New York"),
                field("tags", ConditionFieldType.MULTI_OPTION,
                        List.of("A,B", "C;D", "say \"hi\"")));

        assertEquals("one_of", ConditionDecisionEngine.decide(rules(List.of(
                branch("one_of", rule("level", "ONE_OF", "[\"New York\",\"A,B\"]", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules(List.of(
                branch("one_of", rule("level", "ONE_OF", "[\"New,York\"]", "")))), snapshot));
        assertEquals("any", ConditionDecisionEngine.decide(rules(List.of(
                branch("any", rule("tags", "CONTAINS_ANY", "[\"A,B\",\"missing\"]", "")))), snapshot));
        assertEquals("all", ConditionDecisionEngine.decide(rules(List.of(
                branch("all", rule("tags", "CONTAINS_ALL",
                        "[\"A,B\",\"C;D\",\"say \\\"hi\\\"\"]", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(rules(List.of(
                branch("all", rule("tags", "CONTAINS_ALL", "[\"A,B\",\"missing\"]", "")))), snapshot));
        // 旧逗号分隔阈值继续兼容。
        assertEquals("legacy", ConditionDecisionEngine.decide(rules(List.of(
                branch("legacy", rule("tags", "CONTAINS_ALL", "A,B", "")))),
                fields(field("tags", ConditionFieldType.MULTI_OPTION, List.of("A", "B")))));

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(rules(List.of(
                        branch("bad", rule("level", "ONE_OF", "[\"\",\"x\"]", "")))), snapshot));
        assertEquals(201, invalid.getCode());
        assertEquals("条件字段[level]判断阈值无效", invalid.getMessage());
        BusinessException malformedJson = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(rules(List.of(
                        branch("bad", rule("level", "ONE_OF", "[broken", "")))), snapshot));
        assertEquals(201, malformedJson.getCode());
        assertEquals("条件字段[level]判断阈值无效", malformedJson.getMessage());
        BusinessException emptyArray = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(rules(List.of(
                        branch("bad", rule("level", "ONE_OF", "[]", "")))), snapshot));
        assertEquals("条件字段[level]缺少判断阈值", emptyArray.getMessage());
    }

    @Test
    void booleanUsesIsTrueAndIsFalseAndRejectsMalformedValues() {
        ConditionSnapshot truthy = fields(field("urgent", ConditionFieldType.BOOLEAN, true));
        ConditionSnapshot falsy = fields(field("urgent", ConditionFieldType.BOOLEAN, false));

        assertEquals("yes", ConditionDecisionEngine.decide(
                rules(List.of(branch("yes", rule("urgent", "IS_TRUE", "", "")))), truthy));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("yes", rule("urgent", "IS_TRUE", "", "")))), falsy));
        assertEquals("no", ConditionDecisionEngine.decide(
                rules(List.of(branch("no", rule("urgent", "IS_FALSE", "", "")))), falsy));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("no", rule("urgent", "IS_FALSE", "", "")))),
                fields(field("urgent", ConditionFieldType.BOOLEAN, null))));
        BusinessException malformed = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("yes", rule("urgent", "IS_TRUE", "", "")))),
                        fields(field("urgent", ConditionFieldType.BOOLEAN, "也许"))));
        assertEquals(201, malformed.getCode());
        assertEquals("布尔格式异常：字段[urgent]", malformed.getMessage());
    }

    @Test
    void dateComparesIsoDatesWithBeforeAfterAndBetween() {
        ConditionSnapshot snapshot = fields(
                field("needDate", ConditionFieldType.DATE, "2026-03-15"));

        assertEquals("before", ConditionDecisionEngine.decide(
                rules(List.of(branch("before", rule("needDate", "BEFORE", "2026-03-16", "")))),
                snapshot));
        assertEquals("after", ConditionDecisionEngine.decide(
                rules(List.of(branch("after", rule("needDate", "AFTER", "2026-03-14", "")))),
                snapshot));
        assertEquals("between", ConditionDecisionEngine.decide(
                rules(List.of(branch("between",
                        rule("needDate", "BETWEEN", "2026-03-15", "2026-03-31")))),
                snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("before", rule("needDate", "BEFORE", "2026-03-15", "")))),
                snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("after", rule("needDate", "AFTER", "2026-01-01", "")))),
                fields(field("needDate", ConditionFieldType.DATE, null))));
        BusinessException malformed = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("after", rule("needDate", "AFTER", "2026-01-01", "")))),
                        fields(field("needDate", ConditionFieldType.DATE, "2026-02-30"))));
        assertEquals("日期格式异常：字段[needDate]", malformed.getMessage());
        BusinessException invalidThreshold = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("after", rule("needDate", "AFTER", "not-a-date", "")))),
                        snapshot));
        assertEquals("条件字段[needDate]判断阈值无效", invalidThreshold.getMessage());
    }

    @Test
    void textEqualThenContainsReachesSecondBranchForLongerValue() {
        ConditionNodeRules rules = rules(List.of(
                branch("exact", rule("reason", "EQ", "foo", "")),
                branch("contains", rule("reason", "CONTAINS", "foo", ""))));

        assertEquals("exact", ConditionDecisionEngine.decide(
                rules, fields(field("reason", ConditionFieldType.TEXT, "foo"))));
        assertEquals("contains", ConditionDecisionEngine.decide(
                rules, fields(field("reason", ConditionFieldType.TEXT, "foobar"))));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules, fields(field("reason", ConditionFieldType.TEXT, "bar"))));
    }

    @Test
    void textSupportsEqualContainsAndIsEmpty() {
        ConditionSnapshot snapshot = fields(field("reason", ConditionFieldType.TEXT, "出差拜访客户"));
        ConditionSnapshot blank = fields(field("reason", ConditionFieldType.TEXT, "  "));

        assertEquals("eq", ConditionDecisionEngine.decide(
                rules(List.of(branch("eq", rule("reason", "EQ", "出差拜访客户", "")))), snapshot));
        assertEquals("contains", ConditionDecisionEngine.decide(
                rules(List.of(branch("contains", rule("reason", "CONTAINS", "拜访", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("eq", rule("reason", "EQ", "其他", "")))), snapshot));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("empty", rule("reason", "IS_EMPTY", "", "")))), snapshot));
        assertEquals("empty", ConditionDecisionEngine.decide(
                rules(List.of(branch("empty", rule("reason", "IS_EMPTY", "", "")))), blank));
        assertEquals("empty", ConditionDecisionEngine.decide(
                rules(List.of(branch("empty", rule("reason", "IS_EMPTY", "", "")))),
                fields(field("reason", ConditionFieldType.TEXT, null))));
        assertEquals("cond_1_default", ConditionDecisionEngine.decide(
                rules(List.of(branch("contains", rule("reason", "CONTAINS", "出差", "")))), blank));
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> ConditionDecisionEngine.decide(
                        rules(List.of(branch("bad", rule("reason", "GT", "a", "")))), snapshot));
        assertEquals("条件字段[reason]的比较方式无效", invalid.getMessage());
    }
}
