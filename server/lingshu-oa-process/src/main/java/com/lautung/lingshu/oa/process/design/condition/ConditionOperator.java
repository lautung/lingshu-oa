package com.lautung.lingshu.oa.process.design.condition;

/**
 * 条件字段可用的比较方式（ADR 0092）。首版 #576 实现金额/数字的七种比较与部门/人员的
 * 属于/不属于；#578 在同一枚举上扩展单选、多选、布尔、日期与文本，语义由
 * {@link ConditionFieldType#supportedOperators()} 约束。
 */
public enum ConditionOperator {

    GT("大于"),
    GTE("大于等于"),
    EQ("等于"),
    NE("不等于"),
    LT("小于"),
    LTE("小于等于"),
    BETWEEN("区间"),
    IN("属于"),
    NOT_IN("不属于"),
    ONE_OF("属于其中之一"),
    CONTAINS_ANY("包含任一"),
    CONTAINS_ALL("包含全部"),
    IS_TRUE("是"),
    IS_FALSE("否"),
    BEFORE("早于"),
    AFTER("晚于"),
    CONTAINS("包含"),
    IS_EMPTY("为空");

    private final String label;

    ConditionOperator(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static ConditionOperator of(String value) {
        if (value == null) {
            return null;
        }
        for (ConditionOperator operator : values()) {
            if (operator.name().equals(value)) {
                return operator;
            }
        }
        return null;
    }
}
