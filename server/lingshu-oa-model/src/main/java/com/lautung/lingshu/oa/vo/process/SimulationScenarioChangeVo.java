package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 模拟路径单处变化（#605）：节点新增/移除、条件分支、审批人、审批方式、备用审批人、
 * 并行路径归属、节点错误、路径顺序或整体结果变化。
 */
@Data
@Schema(description = "模拟路径变化条目")
public class SimulationScenarioChangeVo {

    @Schema(description = "变化类型：ADDED_NODE / REMOVED_NODE / BRANCH_CHANGED / APPROVER_CHANGED "
            + "/ APPROVAL_MODE_CHANGED / BACKUP_CHANGED / PARALLEL_PATH_CHANGED / NODE_ERROR "
            + "/ ORDER_CHANGED / RESULT_CHANGED")
    private String type;

    @Schema(description = "相关节点 id（如有）")
    private String nodeId;

    @Schema(description = "相关节点名称（如有）")
    private String nodeName;

    @Schema(description = "变化前取值（可读文本）")
    private String before;

    @Schema(description = "变化后取值（可读文本）")
    private String after;

    @Schema(description = "可读变化说明")
    private String message;
}
