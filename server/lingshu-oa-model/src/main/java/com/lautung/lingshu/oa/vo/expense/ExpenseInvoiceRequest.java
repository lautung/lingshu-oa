package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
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

    @Schema(description = "发票号（不唯一、不去重）")
    private String invoiceNo;

    @Schema(description = "发票代码")
    private String invoiceCode;

    @Schema(description = "票面金额")
    private BigDecimal amount;

    @Schema(description = "开票日期")
    private LocalDate invoiceDate;

    @Schema(description = "备注")
    private String remark;
}
