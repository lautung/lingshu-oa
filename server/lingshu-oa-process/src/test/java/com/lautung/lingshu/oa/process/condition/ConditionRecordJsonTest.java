package com.lautung.lingshu.oa.process.condition;

import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 条件判断记录只收集实际求值过的字段（review #587）：组内/分支短路后的字段不进入记录。 */
class ConditionRecordJsonTest {

    private static ConditionNodeRules rules() {
        return new ConditionNodeRules("cond_1", "短路分流", List.of(
                new ConditionNodeRules.ConditionBranch("b1", "大额且加急", List.of(
                        new ConditionNodeRules.ConditionGroup(List.of(
                                new ConditionNodeRules.ConditionRule("amount", "GT", "5000", ""),
                                new ConditionNodeRules.ConditionRule("remark", "EQ", "urgent", ""))))),
                new ConditionNodeRules.ConditionBranch("b2", "VIP", List.of(
                        new ConditionNodeRules.ConditionGroup(List.of(
                                new ConditionNodeRules.ConditionRule("level", "EQ", "vip", "")))))),
                "cond_1_default");
    }

    private static ConditionSnapshot snapshot(String amount, String remark, String level) {
        Map<String, ConditionSnapshot.Field> fields = new LinkedHashMap<>();
        fields.put("amount", new ConditionSnapshot.Field(
                "amount", "报销金额", ConditionFieldType.AMOUNT, amount));
        fields.put("remark", new ConditionSnapshot.Field(
                "remark", "备注", ConditionFieldType.TEXT, remark));
        fields.put("level", new ConditionSnapshot.Field(
                "level", "级别", ConditionFieldType.TEXT, level));
        return new ConditionSnapshot(fields);
    }

    private static List<String> fieldNames(ConditionDecisionEngine.Decision decision) {
        return ConditionRecordJson.involvedFields(rules(), snapshot("100", "urgent", "vip"), decision)
                .stream().map(ConditionRecordJson.FieldValue::field).toList();
    }

    @Test
    void groupShortCircuitSkipsLaterConditionsButKeepsEvaluatedFields() {
        ConditionDecisionEngine.Decision decision = ConditionDecisionEngine.decideDetailed(
                rules(), snapshot("100", "urgent", "vip"));

        assertEquals(List.of("amount", "level"), fieldNames(decision));
        List<ConditionRecordJson.FieldValue> fields = ConditionRecordJson.involvedFields(
                rules(), snapshot("100", "urgent", "vip"), decision);
        assertEquals("100", fields.get(0).value());
        assertEquals("vip", fields.get(1).value());
    }

    @Test
    void matchedBranchShortCircuitSkipsLaterBranches() {
        ConditionDecisionEngine.Decision decision = ConditionDecisionEngine.decideDetailed(
                rules(), snapshot("6000", "urgent", "vip"));

        assertEquals(List.of("amount", "remark"), fieldNames(decision));
        assertEquals(1, ConditionRecordJson.evaluations(decision).size(),
                "命中分支后后续分支不进入分支求值结果");
    }
}
