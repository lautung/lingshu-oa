package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 可视化设计器无法直接表达的节点及原因（#610）。 */
@Data
@Schema(description = "不支持的流程包节点")
public class PackageUnsupportedNodeVo {

    @Schema(description = "BPMN 节点 id")
    private String nodeId;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "BPMN 节点类型")
    private String nodeType;

    @Schema(description = "分类：PARALLEL / TIMER / EVENT / BOUNDARY_EVENT / SUBPROCESS / "
            + "CALL_ACTIVITY / AUTOMATIC_TASK / GATEWAY / MULTI_INSTANCE / OTHER")
    private String category;

    @Schema(description = "不支持原因（面向维护者）")
    private String reason;

    @Schema(description = "补充细节（如定时器表达式、事件定义）")
    private String detail;
}
