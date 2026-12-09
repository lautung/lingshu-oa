package com.lautung.lingshu.oa.model.kb;

/**
 * 知识库树节点类型（#393，ADR 0081）：FOLDER 仅作目录容器，DOC 为叶子文档。
 */
public enum KbNodeType {
    FOLDER,
    DOC;

    public static KbNodeType fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (KbNodeType value : values()) {
            if (value.name().equals(code)) {
                return value;
            }
        }
        return null;
    }
}
