package com.lautung.lingshu.oa.model.kb;

/**
 * 知识库协作者角色（#393，ADR 0081）：按 ADMIN > EDIT > READ 排序，只扩权不收窄。
 */
public enum KbRole {
    READ(1),
    EDIT(2),
    ADMIN(3);

    private final int level;

    KbRole(int level) {
        this.level = level;
    }

    public int getLevel() {
        return level;
    }

    public boolean atLeast(KbRole required) {
        return required != null && this.level >= required.level;
    }

    public static KbRole max(KbRole a, KbRole b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.level >= b.level ? a : b;
    }

    public static KbRole fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (KbRole value : values()) {
            if (value.name().equals(code)) {
                return value;
            }
        }
        return null;
    }
}
