package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 发布检查普通统计（#582，ADR 0095）：审批节点总数、最长审批路径步数与分支数量。
 */
@Data
@Schema(description = "发布检查统计")
public class PublishCheckStatsVo {

    @Schema(description = "审批节点总数")
    private int nodeCount;

    @Schema(description = "最长审批路径（审批节点数）")
    private int longestPath;

    @Schema(description = "条件分支数量（不含默认分支）")
    private int branchCount;
}
