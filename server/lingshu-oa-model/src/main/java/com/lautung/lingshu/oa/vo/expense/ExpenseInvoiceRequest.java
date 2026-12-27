package com.lautung.lingshu.oa.vo.expense;

import com.lautung.lingshu.oa.vo.validation.BoundedAmount;
import io.swagger.v3.oas.annotations.media.Schema;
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

    @BoundedAmount(max = "999999999999.99",
            minMessage = "发票金额不能为负数",
            maxMessage = "发票金额超出上限",
            scaleMessage = "发票金额最多两位小数")
    @Schema(description = "票面金额")
    private BigDecimal amount;

    @Schema(description = "开票日期")
    private LocalDate invoiceDate;

    @Size(max = 255, message = "发票备注不能超过 255 个字符")
    @Schema(description = "备注")
    private String remark;
}
