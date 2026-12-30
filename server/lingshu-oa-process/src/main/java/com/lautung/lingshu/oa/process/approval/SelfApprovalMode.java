package com.lautung.lingshu.oa.process.approval;

/**
 * 可视化设计节点的自审策略（#575，ADR 0092）：按节点配置，随审批人规则一起冻结进发布产物。
 * 默认 {@link #DENY}（排除申请人）；{@link #ALLOW} 显式允许；{@link #TRANSFER} 在自审冲突时
 * 改派到指定转交人。旧上传模板的 sidecar 没有该字段，沿用 ADR 0069 的既有语义。
 */
public enum SelfApprovalMode {

    /** 禁止自审：所有来源均排除申请人，排除后无人视为解析失败。 */
    DENY("禁止自审"),

    /** 允许自审：不排除申请人。 */
    ALLOW("允许自审"),

    /** 自审冲突时转交指定人员：排除申请人后无人时改派到转交人。 */
    TRANSFER("转交指定人员");

    private final String label;

    SelfApprovalMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 设计定义 / sidecar 里的模式字符串转枚举；未知值返回 null（调用方拒绝）。 */
    public static SelfApprovalMode of(String mode) {
        if (mode == null) {
            return null;
        }
        for (SelfApprovalMode item : values()) {
            if (item.name().equals(mode)) {
                return item;
            }
        }
        return null;
    }
}
