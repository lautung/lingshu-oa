package com.lautung.lingshu.oa.process.approval;

/**
 * 节点审批方式（#599）：{@link #OR} 或签沿用既有语义（多人候选任意一人处理即完成节点）；
 * {@link #COUNTERSIGN} 会签进入节点时按冻结规则与当时组织确定名单，全员分别表态、全部同意
 * 才继续，任一拒绝即终结整条审批。默认（缺省/旧产物）为或签。
 */
public enum ApprovalMode {

    /** 或签：多人时一人处理即完成该节点。 */
    OR("或签"),

    /** 会签：全员分别表态，全部同意才继续，任一拒绝即终结整条审批。 */
    COUNTERSIGN("会签");

    private final String label;

    ApprovalMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 设计定义 / sidecar 里的方式字符串转枚举；未知值返回 null（调用方拒绝）。 */
    public static ApprovalMode of(String mode) {
        if (mode == null) {
            return null;
        }
        for (ApprovalMode item : values()) {
            if (item.name().equals(mode)) {
                return item;
            }
        }
        return null;
    }
}
