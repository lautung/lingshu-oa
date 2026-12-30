package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 节点引用（id/名称/类型），用于并行分支目标等结构清单（#610）。 */
@Data
@Schema(description = "流程节点引用")
public class PackageNodeRefVo {

    @Schema(description = "节点 id")
    private String nodeId;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "节点类型")
    private String nodeType;
}
