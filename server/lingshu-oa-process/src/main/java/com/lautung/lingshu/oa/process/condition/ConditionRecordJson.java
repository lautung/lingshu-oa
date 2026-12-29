package com.lautung.lingshu.oa.process.condition;

import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 条件判断记录里字段值与求值结果的 JSON 读写（#580，ADR 0094）。
 * 只记录实际参与判断的字段：按本次判断实际求值过的分支（命中即停）收集规则引用的字段，
 * 从发起时冻结的条件快照取值，不读取当前模板或业务数据。
 */
public final class ConditionRecordJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<FieldValue>> FIELD_LIST = new TypeReference<>() {};
    private static final TypeReference<List<BranchResult>> BRANCH_LIST = new TypeReference<>() {};

    private ConditionRecordJson() {
    }

    /** 持久化的参与判断字段条目：稳定标识、快照标题、类型与规范化取值。 */
    public record FieldValue(String field, String label, String type, Object value) {
    }

    /** 持久化的逐分支求值结果：分支 id、快照名称与是否命中。 */
    public record BranchResult(String branchId, String branchName, boolean matched) {
    }

    /** 从冻结规则与快照里收集本次判断实际参与判断的字段（按首次出现顺序去重）。 */
    public static List<FieldValue> involvedFields(
            ConditionNodeRules rules, ConditionSnapshot snapshot, ConditionDecisionEngine.Decision decision) {
        Set<String> evaluatedBranchIds = new LinkedHashSet<>();
        if (decision != null) {
            for (ConditionDecisionEngine.BranchEvaluation evaluation : decision.evaluatedBranches()) {
                evaluatedBranchIds.add(evaluation.branchId());
            }
        }
        Map<String, FieldValue> fields = new LinkedHashMap<>();
        for (ConditionNodeRules.ConditionBranch branch : rules.branches()) {
            if (!evaluatedBranchIds.contains(branch.id())) {
                continue;
            }
            for (ConditionNodeRules.ConditionGroup group : branch.groups()) {
                for (ConditionNodeRules.ConditionRule rule : group.conditions()) {
                    if (!StringUtils.hasText(rule.field()) || fields.containsKey(rule.field())) {
                        continue;
                    }
                    snapshot.field(rule.field()).ifPresent(field -> fields.put(field.field(),
                            new FieldValue(field.field(), field.displayName(),
                                    field.type() == null ? null : field.type().name(), field.value())));
                }
            }
        }
        return List.copyOf(fields.values());
    }

    /** 逐分支求值结果（只含实际判断过的分支，命中即停）。 */
    public static List<BranchResult> evaluations(ConditionDecisionEngine.Decision decision) {
        List<BranchResult> results = new ArrayList<>();
        if (decision == null) {
            return results;
        }
        for (ConditionDecisionEngine.BranchEvaluation evaluation : decision.evaluatedBranches()) {
            results.add(new BranchResult(
                    evaluation.branchId(), evaluation.branchName(), evaluation.matched()));
        }
        return List.copyOf(results);
    }

    /** 解析规则里命中分支的名称；默认分支使用固定展示名。 */
    public static String branchName(ConditionNodeRules rules, String branchId, boolean defaultBranch) {
        if (defaultBranch) {
            return "默认分支";
        }
        if (rules == null || branchId == null) {
            return branchId;
        }
        for (ConditionNodeRules.ConditionBranch branch : rules.branches()) {
            if (branchId.equals(branch.id())) {
                return StringUtils.hasText(branch.name()) ? branch.name() : branchId;
            }
        }
        return branchId;
    }

    public static String writeFields(List<FieldValue> fields) {
        try {
            return MAPPER.writeValueAsString(fields == null ? List.of() : fields);
        } catch (Exception e) {
            throw new IllegalStateException("条件判断字段值序列化失败", e);
        }
    }

    public static String writeEvaluations(List<BranchResult> evaluations) {
        try {
            return MAPPER.writeValueAsString(evaluations == null ? List.of() : evaluations);
        } catch (Exception e) {
            throw new IllegalStateException("条件判断结果序列化失败", e);
        }
    }

    public static List<FieldValue> readFields(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<FieldValue> parsed = MAPPER.readValue(json, FIELD_LIST);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public static List<BranchResult> readEvaluations(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<BranchResult> parsed = MAPPER.readValue(json, BRANCH_LIST);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (Exception ignored) {
            return List.of();
        }
    }
}
