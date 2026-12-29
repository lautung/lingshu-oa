package com.lautung.lingshu.oa.process;

/**
 * 审批模板未发布 / 已发布与模板用途/流程来源：能力判断与口径常量只在这里认状态数字。
 */
public final class ApprovalTemplateSupport {

    public static final int 未发布 = 0;
    public static final int 已发布 = 1;

    /** 模板用途：通用审批（审批中心发起）。 */
    public static final String 用途_通用 = "GENERAL";
    /** 模板用途：指定业务单据审批。 */
    public static final String 用途_业务 = "BUSINESS";
    /** 模板用途：历史数据或关系无法确认，需核实，禁止默认开放通用发起。 */
    public static final String 用途_待核实 = "UNKNOWN";

    /** 流程来源：上传流程 zip（历史模板均为此来源）。 */
    public static final String 来源_上传 = "UPLOAD";
    /** 流程来源：可视化设计。 */
    public static final String 来源_可视化 = "VISUAL";

    private ApprovalTemplateSupport() {
    }

    public static boolean canInitiate(Integer status) {
        return status != null && status == 已发布;
    }

    public static boolean canWrite(Integer status) {
        return !canInitiate(status);
    }

    public static boolean isKnownProcessSource(String source) {
        return 来源_上传.equals(source) || 来源_可视化.equals(source);
    }

    public static boolean isGenericPurpose(String purpose) {
        return 用途_通用.equals(purpose);
    }

    public static boolean isBusinessPurpose(String purpose) {
        return 用途_业务.equals(purpose);
    }

    public static boolean isUnknownPurpose(String purpose) {
        return purpose == null || 用途_待核实.equals(purpose);
    }

    /** 模板是否启用（缺省视为启用，兼容旧行）。 */
    public static boolean isEnabled(Integer enabled) {
        return enabled == null || enabled != 0;
    }
}
