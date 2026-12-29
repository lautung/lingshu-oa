package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;

/**
 * 条件字段目录中的一项（ADR 0092/0094）：稳定字段标识只用于绑定，业务名称只用于展示。
 */
public record ConditionFieldDefinition(
        String field,
        String label,
        ConditionFieldType type,
        List<ConditionOperator> operators) {

    public ConditionFieldDefinition {
        operators = operators == null ? List.of() : List.copyOf(operators);
    }

    public static ConditionFieldDefinition of(String field, String label, ConditionFieldType type) {
        return new ConditionFieldDefinition(field, label, type, type.supportedOperators());
    }

    public String displayName() {
        return label == null || label.isBlank() ? field : label;
    }
}
