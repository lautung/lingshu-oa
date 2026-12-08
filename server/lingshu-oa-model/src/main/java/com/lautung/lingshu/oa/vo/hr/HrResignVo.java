package com.lautung.lingshu.oa.vo.hr;

import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 离职单行/详情（#379，ADR 0071 §离职单）：离职日期、原因（字典 {@code hr_resign_reason}）
 * 与交接说明，并带审批摘要与派生的可编辑/可提交标记。
 *
 * <p>{@code deptId} 是提交时员工部门快照（数据范围「部门」列）。
 */
@Data
@Schema(description = "离职单")
public class HrResignVo {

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

    @Schema(description = "离职日期")
    private LocalDate leaveDate;

    @Schema(description = "离职原因（字典 hr_resign_reason 的值）")
    private String reasonCode;

    @Schema(description = "离职原因标签（字典 hr_resign_reason 的标签）")
    private String reasonLabel;

    @Schema(description = "交接说明")
    private String handoverNote;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    private Integer status;

    @Schema(description = "最近一条审批摘要（草稿无审批时为 null）")
    private BusinessApprovalSummary approval;

    // 可编辑/可提交由客户端按 status 派生（client-modules 的 config/hr 是唯一 owner），
    // 服务端不再重复一份状态档判定（ADR 0075「状态判定一处拥有」）。
}
