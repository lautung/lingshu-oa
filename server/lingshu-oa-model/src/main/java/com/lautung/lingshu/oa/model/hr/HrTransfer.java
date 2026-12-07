package com.lautung.lingshu.oa.model.hr;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 调岗单（#376，ADR 0071）：记载员工要去的部门、岗位与生效日期。
 *
 * <p>生命周期同 ADR 0067：草稿 → 提交即发起 → 通过/拒绝/撤回；通过后同事务更新档案
 * 部门/岗位（组织归属由档案写回）并写一条调岗异动。不是异动记录本身。
 * {@code deptId} 是提交时员工部门快照，数据范围「部门」列按它判定。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "调岗单")
@TableName("hr_transfer")
public class HrTransfer extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "员工档案 id")
    @TableField("employee_id")
    private Long employeeId;

    @Schema(description = "员工关联账号快照（sys_user.id）")
    @TableField("user_id")
    private Long userId;

    @Schema(description = "提交时员工部门快照")
    @TableField("dept_id")
    private Long deptId;

    @Schema(description = "新部门 id")
    @TableField("new_dept_id")
    private Long newDeptId;

    @Schema(description = "新岗位 id（单值）")
    @TableField("new_post_id")
    private Long newPostId;

    @Schema(description = "生效日期")
    @TableField("effective_date")
    private LocalDate effectiveDate;

    @Schema(description = "原因")
    @TableField("reason")
    private String reason;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    @TableField("status")
    private Integer status;
}
