package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 人事异动台账行（#379，ADR 0071 §异动）：员工、类型、变更前后部门与岗位、生效日期、
 * 来源单据、操作人与原因。
 *
 * <p>异动行只追加不更新不删除；{@code deptId} 是生效后的部门快照（数据范围「部门」列），
 * {@code userId} 是员工账号快照（数据范围「本人」列）。
 */
@Data
@Schema(description = "人事异动台账行")
public class HrChangeVo {

    @Schema(description = "异动 id")
    private Long id;

    @Schema(description = "员工档案 id")
    private Long employeeId;

    @Schema(description = "员工工号")
    private String employeeNo;

    @Schema(description = "员工姓名")
    private String employeeName;

    @Schema(description = "员工关联账号快照（sys_user.id，数据范围「本人」列）")
    private Long userId;

    @Schema(description = "异动类型（1 入职 / 2 调岗 / 3 离职 / 9 其他）")
    private Integer changeType;

    @Schema(description = "变更前部门 id")
    private Long oldDeptId;

    @Schema(description = "变更前部门名")
    private String oldDeptName;

    @Schema(description = "变更后部门 id（生效后快照，数据范围「部门」列）")
    private Long deptId;

    @Schema(description = "变更后部门名")
    private String deptName;

    @Schema(description = "变更前岗位 id")
    private Long oldPostId;

    @Schema(description = "变更前岗位名")
    private String oldPostName;

    @Schema(description = "变更后岗位 id")
    private Long postId;

    @Schema(description = "变更后岗位名")
    private String postName;

    @Schema(description = "生效日期")
    private LocalDate effectiveDate;

    @Schema(description = "来源单据类型（hr.transfer / hr.resign；入职为空）")
    private String businessType;

    @Schema(description = "来源单据 id")
    private Long businessId;

    @Schema(description = "操作人 id")
    private Long operatorUserId;

    @Schema(description = "操作人姓名")
    private String operatorName;

    @Schema(description = "原因")
    private String reason;
}
