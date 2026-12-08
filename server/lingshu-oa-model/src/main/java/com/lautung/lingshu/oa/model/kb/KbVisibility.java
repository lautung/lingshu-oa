package com.lautung.lingshu.oa.model.kb;

/**
 * 知识空间可见范围（#393，ADR 0081）。
 */
public enum KbVisibility {
    ALL_READ,
    ALL_EDIT,
    RESTRICTED,
    PRIVATE;

    public static KbVisibility fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (KbVisibility value : values()) {
            if (value.name().equals(code)) {
                return value;
            }
        }
        return null;
    }
}
