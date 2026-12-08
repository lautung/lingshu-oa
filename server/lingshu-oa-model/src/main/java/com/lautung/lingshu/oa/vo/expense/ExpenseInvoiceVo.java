package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 报销发票视图（#384，ADR 0072）：发票元数据 + 其业务附件（{@code expense.invoice}）。
 */
@Data
@Schema(description = "报销发票")
public class ExpenseInvoiceVo {

    @Schema(description = "发票 id")
    private Long id;

    @Schema(description = "发票号")
    private String invoiceNo;

    @Schema(description = "发票代码")
    private String invoiceCode;

    @Schema(description = "票面金额")
    private BigDecimal amount;

    @Schema(description = "开票日期")
    private LocalDate invoiceDate;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "排序")
    private Integer sortNo;

    @Schema(description = "发票文件附件")
    private List<ExpenseAttachmentVo> attachments;
}
