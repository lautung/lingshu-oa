package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 报销统计筛选（#386，ADR 0072）：按明细发生日期区间与部门过滤；只计已通过单据。
 */
@Data
@Schema(description = "报销统计查询")
public class ExpenseStatQueryVo {

    @Schema(description = "明细发生日期起")
    private LocalDate beginDate;

    @Schema(description = "明细发生日期止")
    private LocalDate endDate;

    @Schema(description = "部门 id")
    private Long deptId;
}
