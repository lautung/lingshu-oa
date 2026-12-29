package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;

/**
 * 条件字段类型（ADR 0092/0094）。#576 支持金额与数字（精确十进制）；#577 接入报销字段时
 * 补充部门与人员的属于/不属于判断；其余类型（单选、多选、布尔、日期、文本）在 #578 扩展。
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

    /** 本类型当前支持的比较方式；部门与人员支持属于/不属于，其余非数值类型 #578 扩展。 */
    public List<ConditionOperator> supportedOperators() {
        if (numeric) {
            return NUMERIC_OPERATORS;
        }
        if (this == USER || this == DEPT) {
            return MEMBERSHIP_OPERATORS;
        }
        return List.of();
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
