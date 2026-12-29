package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 模拟分支覆盖统计（#582，ADR 0095）：已覆盖/未覆盖的分支与路径计数及逐分支明细。
 */
@Data
@Schema(description = "模拟分支覆盖情况")
public class PublishCheckCoverageVo {

    @Schema(description = "条件分支总数（含默认分支）")
    private int totalBranches;

    @Schema(description = "已覆盖分支数")
    private int coveredBranches;

    @Schema(description = "未覆盖分支数")
    private int uncoveredBranches;

    @Schema(description = "结构路径总数（可枚举时给出）")
    private Integer totalPaths;

    @Schema(description = "已覆盖路径数")
    private Integer coveredPaths;

    @Schema(description = "未覆盖路径数")
    private Integer uncoveredPaths;

    @Schema(description = "逐分支覆盖明细")
    private List<PublishCheckBranchVo> branches = new ArrayList<>();
}
