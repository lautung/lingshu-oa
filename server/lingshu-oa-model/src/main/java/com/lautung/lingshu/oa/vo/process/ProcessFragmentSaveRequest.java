package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 保存/修改审批流程片段请求（#609）：片段名称与结构定义 JSON（与可视化设计定义同形，
 * 顶层 nodes 为连续审批节点或条件分支）。结构校验在 service 内完成。
 */
@Data
@Schema(description = "审批流程片段保存请求")
public class ProcessFragmentSaveRequest {

    @NotBlank(message = "流程片段名称不能为空")
    @Size(max = 100, message = "流程片段名称过长")
    @Schema(description = "片段名称")
    private String name;

    @NotBlank(message = "流程片段定义不能为空")
    @Schema(description = "片段结构定义（JSON）")
    private String definition;
}
