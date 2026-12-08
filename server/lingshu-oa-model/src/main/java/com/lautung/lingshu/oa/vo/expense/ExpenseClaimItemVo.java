package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 报销费用明细视图（#384，ADR 0072）。
 */
@Data
@Schema(description = "报销费用明细")
public class ExpenseClaimItemVo {

    @Schema(description = "明细 id")
    private Long id;

    @Schema(description = "发生日期")
    private LocalDate expenseDate;

    @Schema(description = "费用类型（字典值）")
    private String expenseType;

    @Schema(description = "费用类型标签（字典翻译）")
    private String expenseTypeLabel;

    @Schema(description = "金额（元）")
    private BigDecimal amount;

    @Schema(description = "说明")
    private String description;

    @Schema(description = "关联发票 id")
    private Long invoiceId;

    @Schema(description = "排序")
    private Integer sortNo;
}
