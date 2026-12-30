package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;

/**
 * 条件字段目录中的一项（ADR 0092/0094）：稳定字段标识只用于绑定，业务名称只用于展示；
 * 单选/多选控件可附带选项列表供前端编辑条件阈值。
 */
public record ConditionFieldDefinition(
        String field,
        String label,
        ConditionFieldType type,
        List<ConditionOperator> operators,
        List<Option> options) {

    public ConditionFieldDefinition {
        operators = operators == null ? List.of() : List.copyOf(operators);
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** 单选/多选控件的候选项：显示标签 + 稳定取值。 */
    public record Option(String label, String value) {
    }

    public static ConditionFieldDefinition of(String field, String label, ConditionFieldType type) {
        return new ConditionFieldDefinition(field, label, type, type.supportedOperators(), List.of());
    }

    public static ConditionFieldDefinition of(
            String field, String label, ConditionFieldType type, List<Option> options) {
        return new ConditionFieldDefinition(field, label, type, type.supportedOperators(), options);
    }

    public String displayName() {
        return label == null || label.isBlank() ? field : label;
    }
}
