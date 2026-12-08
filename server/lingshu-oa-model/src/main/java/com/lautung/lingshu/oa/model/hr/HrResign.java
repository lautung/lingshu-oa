package com.lautung.lingshu.oa.model.hr;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 离职单（#376，ADR 0071）：记载离职日期、原因与交接说明。
 *
 * <p>生命周期同 ADR 0067；通过后同事务把档案置离职、写离职异动并停用关联账号
 * （{@code status=0} + 推进 {@code token_version}）。不是「停用」动作本身——
 * 审批中不停用。{@code reasonCode} 取字典 {@code hr_resign_reason}。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "离职单")
@TableName("hr_resign")
public class HrResign extends BaseEntity {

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

    @Schema(description = "离职日期")
    @TableField("leave_date")
    private LocalDate leaveDate;

    @Schema(description = "离职原因（字典 hr_resign_reason）")
    @TableField("reason_code")
    private String reasonCode;

    @Schema(description = "交接说明（自由文本）")
    @TableField("handover_note")
    private String handoverNote;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    @TableField("status")
    private Integer status;
}
