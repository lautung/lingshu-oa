package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 离职单查询条件（#379，ADR 0071 §离职单）：单据状态。
 *
 * <p>员工维度由路径 {@code /by-employee/{employeeId}} 表达，查询串不重复一份（同一条件两个
 * 入口会让「按哪个过滤」变成隐式约定）。
 */
@Data
@Schema(description = "离职单查询条件")
public class HrResignQueryVo {

    @Schema(description = "单据状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    private Integer status;
}
