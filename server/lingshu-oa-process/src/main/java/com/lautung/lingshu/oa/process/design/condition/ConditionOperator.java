package com.lautung.lingshu.oa.process.design.condition;

/**
 * 条件字段可用的比较方式（ADR 0092）。首版本票实现金额/数字的七种比较；
 * 后续 #578 在同一枚举上扩展其余字段类型，语义由 {@link ConditionFieldType} 约束。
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
    NOT_IN("不属于");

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
