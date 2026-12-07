package com.lautung.lingshu.oa.vo.hr;

import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 调岗单行/详情（#379，ADR 0071 §调岗单）：员工、新部门/新岗位、生效日期与原因，
 * 并带审批摘要（最近一条）与派生的可编辑/可提交标记。
 *
 * <p>{@code deptId} 是提交时员工部门快照（数据范围「部门」列），
 * {@code deptName} 是快照部门名（可读展示），{@code postName} 是员工提交时岗位名。
 */
@Data
@Schema(description = "调岗单")
public class HrTransferVo {

    @Schema(description = "单据 id（单号即单据 id）")
    private Long id;

    @Schema(description = "员工档案 id")
    private Long employeeId;

    @Schema(description = "员工工号")
    private String employeeNo;

    @Schema(description = "员工姓名")
    private String employeeName;

    @Schema(description = "员工关联账号快照（sys_user.id）")
    private Long userId;

    @Schema(description = "提交时员工部门快照 id（数据范围「部门」列）")
    private Long deptId;

    @Schema(description = "提交时员工部门名")
    private String deptName;

    @Schema(description = "提交时员工岗位名")
    private String postName;

    @Schema(description = "新部门 id")
    private Long newDeptId;

    @Schema(description = "新部门名")
    private String newDeptName;

    @Schema(description = "新岗位 id（单值）")
    private Long newPostId;

    @Schema(description = "新岗位名")
    private String newPostName;

    @Schema(description = "生效日期")
    private LocalDate effectiveDate;

    @Schema(description = "原因")
    private String reason;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    private Integer status;

    @Schema(description = "最近一条审批摘要（草稿无审批时为 null）")
    private BusinessApprovalSummary approval;

    /** 派生的可编辑（草稿/拒绝/撤回）。 */
    public Boolean getEditable() {
        return status != null && (status == 0 || status == -1 || status == -2);
    }

    /** 派生的可提交（与可编辑同档）。 */
    public Boolean getSubmittable() {
        return getEditable();
    }
}
