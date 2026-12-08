package com.lautung.lingshu.oa.model.expense;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 报销费用明细（#383，ADR 0072）：一条费用，台账与统计的最小金额单位。
 *
 * <p>{@code invoiceId} 可空，指向同一张报销单的发票；一条明细最多一张票，
 * 一张发票可被多条明细引用。金额 {@code DECIMAL(14,2)} 元由服务端校验为正数，
 * 明细金额之和是台账与统计的唯一金额真相。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "报销费用明细")
@TableName("expense_claim_item")
public class ExpenseClaimItem extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "所属报销单 id")
    @TableField("claim_id")
    private Long claimId;

    @Schema(description = "发生日期（不晚于今天）")
    @TableField("expense_date")
    private LocalDate expenseDate;

    @Schema(description = "费用类型（字典 expense_type 的启用值）")
    @TableField("expense_type")
    private String expenseType;

    @Schema(description = "金额（元，> 0）")
    @TableField("amount")
    private BigDecimal amount;

    @Schema(description = "说明（可空，≤255）")
    @TableField("description")
    private String description;

    @Schema(description = "关联发票 id（可空，必须同单）")
    @TableField("invoice_id")
    private Long invoiceId;

    @Schema(description = "排序")
    @TableField("sort_no")
    private Integer sortNo;
}
