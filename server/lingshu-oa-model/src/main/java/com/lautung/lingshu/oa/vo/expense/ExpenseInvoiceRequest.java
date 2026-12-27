package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 报销发票（#384，ADR 0072）：保存请求里的一条发票元数据。
 *
 * <p>{@code id} 用于「编辑既有发票」；新增留空。发票行至少要有文件或发票号之一，
 * 该规则在提交时校验（草稿阶段允许先建行再传文件）。
 */
@Data
@Schema(description = "报销发票")
public class ExpenseInvoiceRequest {

    @Schema(description = "发票 id（编辑已有发票时带上，新增留空）")
    private Long id;

    @Size(max = 64, message = "发票号不能超过 64 个字符")
    @Schema(description = "发票号（不唯一、不去重）")
    private String invoiceNo;

    @Size(max = 64, message = "发票代码不能超过 64 个字符")
    @Schema(description = "发票代码")
    private String invoiceCode;

    @DecimalMin(value = "0.00", message = "发票金额不能为负数")
    @DecimalMax(value = "999999999999.99", message = "发票金额超出上限")
    // 整数位放宽到 19，让超上限只报「超出上限」；小数位 > 2 才报「最多两位小数」。
    @Digits(integer = 19, fraction = 2, message = "发票金额最多两位小数")
    @Schema(description = "票面金额")
    private BigDecimal amount;

    @Schema(description = "开票日期")
    private LocalDate invoiceDate;

    @Size(max = 255, message = "发票备注不能超过 255 个字符")
    @Schema(description = "备注")
    private String remark;
}
