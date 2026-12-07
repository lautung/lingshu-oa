package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 调岗单查询条件（#379，ADR 0071 §调岗单）：单据状态过滤。
 *
 * <p>生命周期 {@code 0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回}；未知值由生命周期
 * 按命名 201「单据状态不合法」拒绝，不放开成全表。
 */
@Data
@Schema(description = "调岗单查询条件")
public class HrTransferQueryVo {

    @Schema(description = "单据状态（0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回）")
    private Integer status;

    @Schema(description = "员工档案 id（单据挂在员工详情，按员工读）")
    private Long employeeId;
}
