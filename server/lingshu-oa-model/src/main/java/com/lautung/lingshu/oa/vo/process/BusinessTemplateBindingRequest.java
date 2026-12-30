package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 业务类型绑定/换绑模板请求（#567，ADR 0093）：绑定对象是模板层 id，发起时取该模板当前生效版本。
 */
@Data
@Schema(description = "业务审批模板绑定")
public class BusinessTemplateBindingRequest {

    @NotNull(message = "审批模板标识不能为空")
    @Schema(description = "审批模板（模板层）id")
    private Long templateId;
}
