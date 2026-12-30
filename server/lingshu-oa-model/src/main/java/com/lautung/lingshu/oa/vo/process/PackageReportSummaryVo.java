package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 流程包结构分析统计摘要（#610）。 */
@Data
@Schema(description = "流程包结构分析摘要")
public class PackageReportSummaryVo {

    @Schema(description = "审批节点数量")
    private int approvalNodeCount;

    @Schema(description = "条件分支数量")
    private int conditionBranchCount;

    @Schema(description = "并行结构数量")
    private int parallelStructureCount;

    @Schema(description = "可视化设计器无法直接表达的节点数量")
    private int unsupportedNodeCount;

    @Schema(description = "可视化设计器是否可直接表达整个流程包（仅结构判断，不代表实际可执行性）")
    private boolean designerExpressible;
}
