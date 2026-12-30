package com.lautung.lingshu.oa.process.approval;

/**
 * 审批人规则的来源类型（ADR 0069）：每节点单选一种。BPMN 写死用户名不是规则类型——
 * 没有规则行的节点沿用 BPMN assignee。
 *
 * <p>#595 为人事调岗新增两种按单据员工组织解析的负责人来源（ADR 0094）：部门标识来自发起时
 * 冻结的条件字段快照，负责人在任务创建时按当前组织解析。
 */
public enum ApproverSourceType {

    /** 指定人员（#575）：按稳定用户 id 解析，只认启用未删；自审按节点策略处理。 */
    USER("指定人员", null),

    /** 发起人所在部门的直接负责人（sys_dept.leader_user_id，只认启用；不逐级向上；旧模板自审保留）。 */
    DEPT_LEADER("部门负责人", null),

    /** 员工原部门（调岗单提交时的员工部门快照）的直接负责人（#595）：按任务创建时组织解析。 */
    OLD_DEPT_LEADER("原部门负责人", "employeeDeptId"),

    /** 目标部门（调岗单的新部门）的直接负责人（#595）：按任务创建时组织解析。 */
    NEW_DEPT_LEADER("目标部门负责人", "newDeptId"),

    /** 指定角色的启用成员集合，剔除申请人。 */
    ROLE("角色", null),

    /** 指定岗位的启用成员集合，剔除申请人。 */
    POST("岗位", null);

    private final String label;

    /** 负责人来源对应的条件字段快照字段标识；非部门负责人来源为 null。 */
    private final String deptField;

    ApproverSourceType(String label, String deptField) {
        this.label = label;
        this.deptField = deptField;
    }

    /** 对外文案里的来源名（「第 N 步审批人无法解析（部门负责人）」）。 */
    public String label() {
        return label;
    }

    /** 从条件字段快照取部门标识的字段；仅原部门/目标部门负责人来源非空。 */
    public String deptField() {
        return deptField;
    }

    /** 是否按部门负责人语义解析（旧模板自审保留申请人；不指定目标）。 */
    public boolean isDeptLeaderSource() {
        return this == DEPT_LEADER || this == OLD_DEPT_LEADER || this == NEW_DEPT_LEADER;
    }

    /** 规则是否必须指定 targetId（人员/角色/岗位）。 */
    public boolean requiresTarget() {
        return this == USER || this == ROLE || this == POST;
    }

    /** 数据库里的 source_type 字符串转枚举；未知值返回 null（调用方拒绝）。 */
    public static ApproverSourceType of(String sourceType) {
        if (sourceType == null) {
            return null;
        }
        for (ApproverSourceType type : values()) {
            if (type.name().equals(sourceType)) {
                return type;
            }
        }
        return null;
    }
}
