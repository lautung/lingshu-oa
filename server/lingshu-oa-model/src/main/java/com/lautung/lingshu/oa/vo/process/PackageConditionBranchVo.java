package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 流程包中的一条条件分支（#610）：排他网关的出向连线、条件表达式与默认分支。 */
@Data
@Schema(description = "流程包条件分支")
public class PackageConditionBranchVo {

    @Schema(description = "条件网关 id")
    private String gatewayId;

    @Schema(description = "条件网关名称")
    private String gatewayName;

    @Schema(description = "条件网关类型（exclusiveGateway）")
    private String gatewayType;

    @Schema(description = "出向连线 id")
    private String flowId;

    @Schema(description = "出向连线名称")
    private String flowName;

    @Schema(description = "BPMN 条件表达式（默认分支或无表达式时为空）")
    private String conditionExpression;

    @Schema(description = "是否为网关默认分支")
    private boolean defaultBranch;

    @Schema(description = "目标节点 id")
    private String targetId;

    @Schema(description = "目标节点名称")
    private String targetName;

    @Schema(description = "目标节点类型")
    private String targetType;

    @Schema(description = "可视化设计器是否可直接表达该分支")
    private boolean designerExpressible;

    @Schema(description = "不可直接表达时的原因")
    private String reason;
}
