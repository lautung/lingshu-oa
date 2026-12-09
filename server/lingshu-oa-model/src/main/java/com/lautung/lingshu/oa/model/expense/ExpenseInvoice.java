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
 * 报销发票元数据（#383，ADR 0072）：一行一张票，归属单头。
 *
 * <p>发票号/代码/金额/开票日期全部可空，另有备注与排序；发票号**不唯一、不去重**。
 * 一张发票可被多条明细引用；票面文件走 {@code oa_attachment(business_type='expense.invoice',
 * business_id=本行 id)}，发票行至少要有文件或发票号之一，避免空行。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "报销发票")
@TableName("expense_invoice")
public class ExpenseInvoice extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "所属报销单 id")
    @TableField("claim_id")
    private Long claimId;

    @Schema(description = "发票号（不唯一、不去重）")
    @TableField("invoice_no")
    private String invoiceNo;

    @Schema(description = "发票代码")
    @TableField("invoice_code")
    private String invoiceCode;

    @Schema(description = "票面金额（可空）")
    @TableField("amount")
    private BigDecimal amount;

    @Schema(description = "开票日期（可空）")
    @TableField("invoice_date")
    private LocalDate invoiceDate;

    @Schema(description = "备注（可空）")
    @TableField("remark")
    private String remark;

    @Schema(description = "排序")
    @TableField("sort_no")
    private Integer sortNo;
}
