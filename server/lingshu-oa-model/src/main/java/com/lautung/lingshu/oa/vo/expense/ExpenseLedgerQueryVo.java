package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 报销台账筛选（#386，ADR 0072）：状态（1/2/-1/-2，缺省全部）、费用类型、明细日期区间、
 * 申请人、部门、付款状态。永远不出现草稿。
 *
 * <p>{@code status} 不给默认值：字段初始化写死 2 会让「全部」筛不出东西——前端清空状态后
 * 省略该参数，服务端仍按 2 过滤。缺省语义由前端首屏显式发 2 表达。
 */
@Data
@Schema(description = "报销台账查询")
public class ExpenseLedgerQueryVo {

    @Schema(description = "状态（1 审批中 / 2 通过 / -1 拒绝 / -2 撤回；不传为全部）")
    private Integer status;

    @Schema(description = "费用类型（字典 expense_type 值）")
    private String expenseType;

    @Schema(description = "明细发生日期起")
    private LocalDate beginDate;

    @Schema(description = "明细发生日期止")
    private LocalDate endDate;

    @Schema(description = "申请人 id")
    private Long applicantId;

    @Schema(description = "部门 id")
    private Long deptId;

    @Schema(description = "付款状态（0 未付 / 1 已付）")
    private Integer payStatus;
}
