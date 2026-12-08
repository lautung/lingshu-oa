package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 修改调岗单（#379）：只允许草稿/拒绝/撤回；员工不随更新改动（换人请新建单据）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "修改调岗单")
public class HrTransferUpdateRequest extends HrTransferRequest {

    @NotNull(message = "单据不能为空")
    @Schema(description = "单据 id")
    private Long id;
}
