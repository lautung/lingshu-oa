package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 单个条件分支的模拟覆盖情况（#582，ADR 0095）：成功模拟选中过即为已覆盖。
 */
@Data
@Schema(description = "条件分支覆盖")
public class PublishCheckBranchVo {

    @Schema(description = "所属条件节点 id")
    private String nodeId;

    @Schema(description = "所属条件节点名称")
    private String nodeName;

    @Schema(description = "分支 id（默认分支也为独立一项）")
    private String branchId;

    @Schema(description = "分支名称")
    private String branchName;

    @Schema(description = "是否默认分支")
    private boolean defaultBranch;

    @Schema(description = "是否已被当前内容的成功模拟覆盖")
    private boolean covered;
}
