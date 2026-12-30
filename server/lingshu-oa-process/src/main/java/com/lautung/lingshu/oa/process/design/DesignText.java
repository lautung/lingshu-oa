package com.lautung.lingshu.oa.process.design;

import org.springframework.util.StringUtils;

/** 设计节点/分支展示文案工具（review #587）：名称优先，缺失回退标识。 */
public final class DesignText {

    private DesignText() {
    }

    public static String label(String name, String id) {
        return StringUtils.hasText(name) ? name : (id == null ? "" : id);
    }
}
