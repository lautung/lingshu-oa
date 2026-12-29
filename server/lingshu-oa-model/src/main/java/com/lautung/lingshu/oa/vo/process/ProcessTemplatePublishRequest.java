package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 发布审批模板的请求体（#574，ADR 0095）：发布必须核对发布人确认时读取的修订，
 * 过期修订被拒绝且不切换版本。
 */
@Data
@Schema(description = "发布审批模板")
public class ProcessTemplatePublishRequest {

    @NotNull(message = "审批模板修订不能为空")
    @Min(value = 0, message = "审批模板修订无效")
    @Schema(description = "编辑/确认时读取的修订")
    private Integer revision;
}
