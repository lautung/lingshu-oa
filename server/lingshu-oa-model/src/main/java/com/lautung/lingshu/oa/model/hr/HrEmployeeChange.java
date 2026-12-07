package com.lautung.lingshu.oa.model.hr;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 异动记录（#376，ADR 0071）：员工档案的一次已生效变动（入职/调岗/离职/其他）。
 *
 * <p>档案主表只存当前值，历史由异动行承载；记录本身不更新、不删除。{@code deptId}
 * 是生效后的部门快照，异动页的数据范围按它与 {@code userId} 快照列判定。
 * 不是审批记录——审批流转真相在 process，这里只记来源单据。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "人事异动记录")
@TableName("hr_employee_change")
public class HrEmployeeChange extends BaseEntity {

    /** 入职（建档与再入职写入；也是「录入错误删除」唯一允许存在的异动类型）。 */
    public static final int TYPE_ENTRY = 1;

    /** 调岗（调岗单通过时写入）。 */
    public static final int TYPE_TRANSFER = 2;

    /** 离职（离职单通过时写入）。 */
    public static final int TYPE_RESIGN = 3;

    /** 其他。 */
    public static final int TYPE_OTHER = 9;

    private static final long serialVersionUID = 1L;

    @Schema(description = "员工档案 id")
    @TableField("employee_id")
    private Long employeeId;

    @Schema(description = "员工关联账号快照（sys_user.id）")
    @TableField("user_id")
    private Long userId;

    @Schema(description = "异动类型（1 入职 / 2 调岗 / 3 离职 / 9 其他）")
    @TableField("change_type")
    private Integer changeType;

    @Schema(description = "变更前部门 id")
    @TableField("old_dept_id")
    private Long oldDeptId;

    @Schema(description = "生效后的部门快照")
    @TableField("dept_id")
    private Long deptId;

    @Schema(description = "变更前岗位 id")
    @TableField("old_post_id")
    private Long oldPostId;

    @Schema(description = "生效后的岗位 id")
    @TableField("post_id")
    private Long postId;

    @Schema(description = "生效日期")
    @TableField("effective_date")
    private LocalDate effectiveDate;

    @Schema(description = "来源单据类型（hr.transfer / hr.resign；入职为空）")
    @TableField("business_type")
    private String businessType;

    @Schema(description = "来源单据 id")
    @TableField("business_id")
    private Long businessId;

    @Schema(description = "操作人 id（sys_user.id）")
    @TableField("operator_user_id")
    private Long operatorUserId;

    @Schema(description = "原因")
    @TableField("reason")
    private String reason;
}
