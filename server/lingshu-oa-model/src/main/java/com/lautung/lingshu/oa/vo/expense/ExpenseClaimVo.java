package com.lautung.lingshu.oa.vo.expense;

import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 报销单详情视图（#384，ADR 0072）：单头 + 明细 + 发票 + 金额差额提示 + 审批摘要与历史。
 *
 * <p>{@code invoiceTotal} 是发票票面金额之和，{@code totalAmount} 是明细金额之和（服务端
 * 重算的真相）；两者差额只做页面提示，不阻断提交（ADR 0072 明确不做硬校验）。
 */
@Data
@Schema(description = "报销单详情")
public class ExpenseClaimVo {

    @Schema(description = "报销单 id（单号）")
    private Long id;

    @Schema(description = "申请人 id")
    private Long applicantId;

    @Schema(description = "提交时部门快照")
    private Long deptId;

    @Schema(description = "事由")
    private String reason;

    @Schema(description = "明细合计（服务端重算）")
    private BigDecimal totalAmount;

    @Schema(description = "发票票面金额合计")
    private BigDecimal invoiceTotal;

    @Schema(description = "状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    private Integer status;

    @Schema(description = "最近一次提交时间")
    private Date submitTime;

    @Schema(description = "最近一次终态时间")
    private Date finishTime;

    @Schema(description = "付款状态（0 未付 / 1 已付）")
    private Integer payStatus;

    @Schema(description = "付款时间")
    private Date paidTime;

    @Schema(description = "付款人 id")
    private Long paidBy;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;

    @Schema(description = "费用明细")
    private List<ExpenseClaimItemVo> items = new ArrayList<>();

    @Schema(description = "发票")
    private List<ExpenseInvoiceVo> invoices = new ArrayList<>();

    @Schema(description = "最近一条审批摘要（没有审批时为 null）")
    private BusinessApprovalSummary latestApproval;

    @Schema(description = "同一业务键的历史审批摘要（只读链接）")
    private List<BusinessApprovalSummary> approvalHistory = new ArrayList<>();

    /** 明细条数（审批摘要与列表角标复用）。 */
    public int itemCount() {
        return items == null ? 0 : items.size();
    }
}
