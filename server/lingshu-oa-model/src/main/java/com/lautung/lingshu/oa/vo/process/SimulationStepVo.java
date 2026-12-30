package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 模拟路径上的一个节点（#581）：审批节点给出预计审批人/或签候选/连续同人/无人异常；
 * 条件节点给出命中分支与各分支判断结果。
 */
@Data
@Schema(description = "模拟节点结果")
public class SimulationStepVo {

    @Schema(description = "节点 id")
    private String nodeId;

    @Schema(description = "节点类型：APPROVAL / CONDITION")
    private String nodeType;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "审批人来源（审批节点）")
    private String approverSourceType;

    @Schema(description = "节点审批方式：OR 或签 / COUNTERSIGN 会签（审批节点）")
    private String approvalMode;

    @Schema(description = "是否多人候选或签（审批节点；会签恒为 false）")
    private Boolean candidate;

    @Schema(description = "预计审批人（审批节点）")
    private List<SimulationApproverVo> approvers;

    @Schema(description = "是否与上一审批节点预计为同一人连续处理")
    private Boolean consecutiveSameApprover;

    @Schema(description = "上一审批节点 id（连续同人时）")
    private String consecutiveWithNodeId;

    @Schema(description = "上一审批节点名称（连续同人时）")
    private String consecutiveWithNodeName;

    @Schema(description = "命中的分支 id（条件节点）")
    private String selectedBranchId;

    @Schema(description = "命中的分支名称（条件节点）")
    private String selectedBranchName;

    @Schema(description = "是否走默认分支（条件节点）")
    private Boolean defaultBranchSelected;

    @Schema(description = "各分支判断结果（条件节点）")
    private List<SimulationBranchVo> branches;

    @Schema(description = "该节点失败原因（条件取值异常/审批人无法解析）")
    private String error;
}
