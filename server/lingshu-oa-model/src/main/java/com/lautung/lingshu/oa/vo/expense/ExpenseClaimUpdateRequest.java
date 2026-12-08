package com.lautung.lingshu.oa.vo.expense;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 报销单修改请求（#384，ADR 0034）：在新建形状上补主键，只用于 update。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "修改报销单")
public class ExpenseClaimUpdateRequest extends ExpenseClaimSaveRequest {

    @NotNull(message = "报销单 id 不能为空")
    @Schema(description = "报销单 id")
    private Long id;
}
