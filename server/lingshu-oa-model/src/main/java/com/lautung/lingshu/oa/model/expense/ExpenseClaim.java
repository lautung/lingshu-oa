package com.lautung.lingshu.oa.model.expense;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 报销单头（#383，ADR 0072）：申请人、提交时部门快照、事由、明细合计与审批/付款状态。
 *
 * <p>{@code totalAmount} 由服务端按明细重算（不信任客户端）；{@code deptId} 是数据范围
 * 「部门」列，每次提交/重提按当前部门重新快照。付款状态独立于审批状态机：只有审批通过
 * 的单据可登记付款，付款不改变审批状态。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "报销单")
@TableName("expense_claim")
public class ExpenseClaim extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "申请人（sys_user.id）")
    @TableField("applicant_id")
    private Long applicantId;

    @Schema(description = "提交时部门快照（sys_dept.id）")
    @TableField("dept_id")
    private Long deptId;

    @Schema(description = "事由（提交时必填）")
    @TableField("reason")
    private String reason;

    @Schema(description = "明细合计，服务端重算")
    @TableField("total_amount")
    private BigDecimal totalAmount;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    @TableField("status")
    private Integer status;

    @Schema(description = "最近一次提交时间")
    @TableField("submit_time")
    private Date submitTime;

    @Schema(description = "最近一次终态时间（通过/拒绝/撤回）")
    @TableField("finish_time")
    private Date finishTime;

    @Schema(description = "付款状态（0 未付 / 1 已付）")
    @TableField("pay_status")
    private Integer payStatus;

    @Schema(description = "付款时间")
    @TableField("paid_time")
    private Date paidTime;

    @Schema(description = "付款人（sys_user.id）")
    @TableField("paid_by")
    private Long paidBy;
}
