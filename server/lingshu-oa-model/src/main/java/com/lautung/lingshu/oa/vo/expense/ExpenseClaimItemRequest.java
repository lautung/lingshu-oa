package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 报销费用明细（#384，ADR 0072）：保存请求里的一条明细。
 *
 * <p>{@code invoiceRef} 用「本次请求内发票的临时下标」表达同单归属：客户端先提交
 * {@code invoices} 列表（按数组顺序得到下标），明细用 {@code invoiceRef} 指向其中一条；
 * 服务端据此校验同单并把真实发票 id 写进明细，避免客户端伪造他单发票 id。
 */
@Data
@Schema(description = "报销费用明细")
public class ExpenseClaimItemRequest {

    @Schema(description = "明细 id（编辑已有明细时带上，新增留空）")
    private Long id;

    @NotNull(message = "费用发生日期不能为空")
    @Schema(description = "发生日期（不晚于今天）")
    private LocalDate expenseDate;

    @Schema(description = "费用类型（字典 expense_type 的启用值）")
    private String expenseType;

    @NotNull(message = "费用金额必须大于 0")
    @DecimalMin(value = "0", inclusive = false, message = "费用金额必须大于 0")
    @DecimalMax(value = "999999999999.99", message = "费用金额超出上限")
    // 整数位放宽到 19，让超上限只报「超出上限」；小数位 > 2 才报「最多两位小数」。
    @Digits(integer = 19, fraction = 2, message = "费用金额最多两位小数")
    @Schema(description = "金额（元，> 0，最多两位小数）")
    private BigDecimal amount;

    @Size(max = 255, message = "费用说明不能超过 255 个字符")
    @Schema(description = "说明（可空，≤255）")
    private String description;

    @Min(value = 0, message = "费用明细引用的发票不合法")
    @Schema(description = "关联发票在本请求 invoices 数组中的下标（可空）")
    private Integer invoiceRef;
}
