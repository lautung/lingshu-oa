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

    /** 字段级限制可用比较方式（如明细任一费用类型只开放「包含任一」）：目录与发布校验都以此为准。 */
    public static ConditionFieldDefinition of(
            String field, String label, ConditionFieldType type,
            List<ConditionOperator> operators, List<Option> options) {
        return new ConditionFieldDefinition(field, label, type, operators, options);
    }

    public String displayName() {
        return label == null || label.isBlank() ? field : label;
    }

    /** 比较方式是否同时受字段类型与字段目录声明支持（发布/模拟/可达性/保存同口径唯一判定）。 */
    public boolean supportsOperator(ConditionOperator operator) {
        return type != null && type.supports(operator) && operators.contains(operator);
    }

    /** 解析原始比较方式名称并校验；无效返回 null。 */
    public ConditionOperator parseOperator(String raw) {
        ConditionOperator operator = ConditionOperator.of(raw);
        return supportsOperator(operator) ? operator : null;
    }
}
