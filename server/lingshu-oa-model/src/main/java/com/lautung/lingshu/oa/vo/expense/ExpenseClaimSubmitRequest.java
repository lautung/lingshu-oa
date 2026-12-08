package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 报销单提交（#385，ADR 0067）：客户端生成的提交标识必填（业务单据的重放代价大于通用审批，
 * 不提供「缺省不去重」档）。同单据同键重放返回原审批。
 */
@Data
@Schema(description = "报销单提交")
public class ExpenseClaimSubmitRequest {

    @NotBlank(message = "提交标识不能为空")
    @Size(max = 64, message = "提交标识过长")
    @Schema(description = "客户端生成的提交标识（同单据同键重放返回原审批）")
    private String idempotencyKey;
}
