package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 把流程片段插入目标模板设计请求（#609）：传入目标模板当前设计定义、插入锚点节点
 * （为空时追加到顶层末尾）与目标版本 id（用于已发布/预约锁定等冻结校验，新模板可空）。
 */
@Data
@Schema(description = "审批流程片段插入请求")
public class ProcessFragmentInsertRequest {

    @NotBlank(message = "流程设计定义不能为空")
    @Schema(description = "目标模板当前设计定义 JSON")
    private String designDefinition;

    @Size(max = 64, message = "插入位置节点标识过长")
    @Schema(description = "插入位置锚点节点标识（插入到该节点之后，同层/同容器；空则追加到末尾）")
    private String afterNodeId;

    @Schema(description = "目标模板版本 id（可选；传入时校验版本未发布且未预约锁定）")
    private Long templateId;
}
