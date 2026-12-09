package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 报销台账行（#386，ADR 0072）：已提交单据的财务视图（不含明细与发票，点详情再取）。
 */
@Data
@Schema(description = "报销台账行")
public class ExpenseLedgerVo {

    @Schema(description = "报销单 id")
    private Long id;

    @Schema(description = "申请人 id")
    private Long applicantId;

    @Schema(description = "申请人姓名")
    private String applicantName;

    @Schema(description = "部门 id（提交时快照）")
    private Long deptId;

    @Schema(description = "部门名称")
    private String deptName;

    @Schema(description = "事由")
    private String reason;

    @Schema(description = "明细合计")
    private BigDecimal totalAmount;

    @Schema(description = "状态")
    private Integer status;

    @Schema(description = "提交时间")
    private Date submitTime;

    @Schema(description = "终态时间")
    private Date finishTime;

    @Schema(description = "付款状态（0 未付 / 1 已付）")
    private Integer payStatus;

    @Schema(description = "付款时间")
    private Date paidTime;

    @Schema(description = "付款人 id")
    private Long paidBy;

    @Schema(description = "创建时间")
    private Date createTime;
}
