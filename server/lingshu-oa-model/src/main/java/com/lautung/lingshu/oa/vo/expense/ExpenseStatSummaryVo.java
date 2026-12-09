package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 报销统计汇总卡（#386，ADR 0072）：本月已通过、本年已通过、已通过待付款。
 */
@Data
@Schema(description = "报销统计汇总")
public class ExpenseStatSummaryVo {

    @Schema(description = "本月已通过金额")
    private BigDecimal monthApprovedAmount = BigDecimal.ZERO;

    @Schema(description = "本年已通过金额")
    private BigDecimal yearApprovedAmount = BigDecimal.ZERO;

    @Schema(description = "已通过待付款金额")
    private BigDecimal unpaidApprovedAmount = BigDecimal.ZERO;
}
