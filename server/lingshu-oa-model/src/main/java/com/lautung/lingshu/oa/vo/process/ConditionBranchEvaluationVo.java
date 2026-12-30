package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 条件节点按优先级实际求值过的分支结果（#580，ADR 0094）：命中即停止，后续分支不再判断。
 */
@Data
@Schema(description = "条件分支求值结果")
public class ConditionBranchEvaluationVo {

    @Schema(description = "分支 id")
    private String branchId;

    @Schema(description = "分支名称（判断时的快照名称）")
    private String branchName;

    @Schema(description = "本次判断该分支是否满足条件")
    private Boolean matched;
}
