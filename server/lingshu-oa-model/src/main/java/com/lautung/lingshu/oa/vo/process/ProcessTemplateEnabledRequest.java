package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 模板启停切换请求（#568，ADR 0093）：true 启用（须核验发布证据与发起资格），false 停用。
 */
@Data
@Schema(description = "审批模板启停切换")
public class ProcessTemplateEnabledRequest {

    @NotNull(message = "启用状态不能为空")
    @Schema(description = "是否启用：true 启用 / false 停用")
    private Boolean enabled;
}
