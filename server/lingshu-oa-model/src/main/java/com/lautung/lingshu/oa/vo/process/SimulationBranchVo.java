package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 条件分支的模拟判定结果（#581）：只记录实际被判断过的分支（命中后不再判断后续分支）。
 */
@Data
@Schema(description = "模拟条件分支结果")
public class SimulationBranchVo {

    @Schema(description = "分支 id")
    private String branchId;

    @Schema(description = "分支名称")
    private String branchName;

    @Schema(description = "是否命中")
    private boolean matched;

    @Schema(description = "是否默认分支")
    private boolean defaultBranch;

    @Schema(description = "是否实际参与判断（命中后的后续分支不再判断）")
    private boolean evaluated;
}
