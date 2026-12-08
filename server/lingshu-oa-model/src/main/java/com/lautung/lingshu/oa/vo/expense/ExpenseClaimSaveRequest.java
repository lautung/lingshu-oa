package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 报销单保存请求（#384，ADR 0072）：单头 + 明细 + 发票一次提交（全量替换语义）。
 *
 * <p>明细与发票都按「本次请求的全集」提交：服务端在同一事务里全量替换（旧行软删、新行插入）。
 * {@code totalAmount} 不接受客户端传值——服务端按明细求和重算。
 *
 * <p>本形状只用于新建（ADR 0034：save 不带主键）；修改用 inquiries 的
 * {@link ExpenseClaimUpdateRequest}。
 */
@Data
@Schema(description = "报销单保存请求")
public class ExpenseClaimSaveRequest {

    @Schema(description = "事由（≤255）")
    @Size(max = 255, message = "事由不能超过 255 个字符")
    private String reason;

    @NotEmpty(message = "至少需要一条费用明细")
    @Size(max = 50, message = "费用明细不能超过 50 条")
    @Valid
    @Schema(description = "费用明细")
    private List<ExpenseClaimItemRequest> items;

    @Valid
    @Size(max = 50, message = "发票不能超过 50 条")
    @Schema(description = "发票（可空，最多 50 条）")
    private List<ExpenseInvoiceRequest> invoices;
}
