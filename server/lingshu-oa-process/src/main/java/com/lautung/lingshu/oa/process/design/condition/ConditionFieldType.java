package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;

/**
 * 条件字段类型（ADR 0092/0094）：金额与数字按精确十进制比较；单选/多选/布尔/日期/文本
 * 与部门/人员各自约束可用比较方式（#578 扩展九类字段）。
 */
public enum ConditionFieldType {

    AMOUNT("金额", true),
    NUMBER("数字", true),
    USER("人员", false),
    DEPT("部门", false),
    TEXT("文本", false),
    BOOLEAN("布尔", false),
    DATE("日期", false),
    OPTION("单选", false),
    MULTI_OPTION("多选", false);

    private static final List<ConditionOperator> NUMERIC_OPERATORS = List.of(
            ConditionOperator.GT,
            ConditionOperator.GTE,
            ConditionOperator.EQ,
            ConditionOperator.NE,
            ConditionOperator.LT,
            ConditionOperator.LTE,
            ConditionOperator.BETWEEN);

    private static final List<ConditionOperator> MEMBERSHIP_OPERATORS = List.of(
            ConditionOperator.IN,
            ConditionOperator.NOT_IN);

    private static final List<ConditionOperator> OPTION_OPERATORS = List.of(
            ConditionOperator.EQ,
            ConditionOperator.NE,
            ConditionOperator.ONE_OF);

    private static final List<ConditionOperator> MULTI_OPTION_OPERATORS = List.of(
            ConditionOperator.CONTAINS_ANY,
            ConditionOperator.CONTAINS_ALL);

    private static final List<ConditionOperator> BOOLEAN_OPERATORS = List.of(
            ConditionOperator.IS_TRUE,
            ConditionOperator.IS_FALSE);

    private static final List<ConditionOperator> DATE_OPERATORS = List.of(
            ConditionOperator.BEFORE,
            ConditionOperator.AFTER,
            ConditionOperator.BETWEEN);

    private static final List<ConditionOperator> TEXT_OPERATORS = List.of(
            ConditionOperator.EQ,
            ConditionOperator.CONTAINS,
            ConditionOperator.IS_EMPTY);

    private final String label;
    private final boolean numeric;

    ConditionFieldType(String label, boolean numeric) {
        this.label = label;
        this.numeric = numeric;
    }

    public String label() {
        return label;
    }

    public boolean numeric() {
        return numeric;
    }

    /** 本类型支持的比较方式（ADR 0092 条件字段表格）。 */
    public List<ConditionOperator> supportedOperators() {
        if (numeric) {
            return NUMERIC_OPERATORS;
        }
        return switch (this) {
            case USER, DEPT -> MEMBERSHIP_OPERATORS;
            case OPTION -> OPTION_OPERATORS;
            case MULTI_OPTION -> MULTI_OPTION_OPERATORS;
            case BOOLEAN -> BOOLEAN_OPERATORS;
            case DATE -> DATE_OPERATORS;
            case TEXT -> TEXT_OPERATORS;
            default -> List.of();
        };
    }

    public boolean supports(ConditionOperator operator) {
        return operator != null && supportedOperators().contains(operator);
    }

    public static ConditionFieldType of(String value) {
        if (value == null) {
            return null;
        }
        for (ConditionFieldType type : values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        return null;
    }
}
