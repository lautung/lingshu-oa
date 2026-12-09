package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 月度 × 费用类型统计行（#386，ADR 0072）：金额与笔数，按明细 expense_date 归月。
 */
@Data
@Schema(description = "报销统计行")
public class ExpenseStatRowVo {

    @Schema(description = "月份（yyyy-MM）")
    private String expenseMonth;

    @Schema(description = "费用类型（字典值）")
    private String expenseType;

    @Schema(description = "费用类型标签")
    private String expenseTypeLabel;

    @Schema(description = "金额合计")
    private BigDecimal amount;

    @Schema(description = "笔数（聚合到的费用明细行数）")
    private Long itemCount;
}
