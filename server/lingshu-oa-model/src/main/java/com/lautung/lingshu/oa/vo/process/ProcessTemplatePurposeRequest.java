package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 模板用途确认/修改请求（#567，ADR 0093）：首次发布后固定，仅待核实模板或未发布模板可改。
 */
@Data
@Schema(description = "审批模板用途设置")
public class ProcessTemplatePurposeRequest {

    @NotBlank(message = "模板用途不能为空")
    @Size(max = 20, message = "模板用途过长")
    @Schema(description = "模板用途：GENERAL / BUSINESS")
    private String purpose;

    @Size(max = 64, message = "业务类型过长")
    @Schema(description = "业务类型（用途为 BUSINESS 时必填）")
    private String businessType;
}
