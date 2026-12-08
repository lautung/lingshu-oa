package com.lautung.lingshu.oa.model.kb;

/**
 * 协作者授予目标类型（#393，ADR 0081）。
 */
public enum KbTargetType {
    USER,
    DEPT;

    public static KbTargetType fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (KbTargetType value : values()) {
            if (value.name().equals(code)) {
                return value;
            }
        }
        return null;
    }
}
