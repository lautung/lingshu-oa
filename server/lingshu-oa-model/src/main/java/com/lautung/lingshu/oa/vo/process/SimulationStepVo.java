package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 模拟路径上的一个节点（#581）：审批节点给出预计审批人/或签候选/连续同人/无人异常；
 * 条件节点给出命中分支与各分支判断结果；并行节点（#600）标记同时启动的多条路径，
 * 路径内节点带并行节点/路径归属与同人多职责提示。
 */
@Data
@Schema(description = "模拟节点结果")
public class SimulationStepVo {

    @Schema(description = "节点 id")
    private String nodeId;

    @Schema(description = "节点类型：APPROVAL / CONDITION / PARALLEL")
    private String nodeType;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "审批人来源（审批节点）")
    private String approverSourceType;

    @Schema(description = "节点审批方式：OR 或签 / COUNTERSIGN 会签（审批节点）")
    private String approvalMode;

    @Schema(description = "节点办理时限（自然小时，#603）；空表示不限时（审批节点）")
    private Integer timeLimitHours;

    @Schema(description = "是否多人候选或签（审批节点；会签恒为 false）")
    private Boolean candidate;

    @Schema(description = "是否因组织缺员启用了备用审批人（审批节点）")
    private Boolean backupApproverUsed;

    @Schema(description = "启用备用审批人的原因（主审批人组织缺员原因）")
    private String backupReason;

    @Schema(description = "预计审批人（审批节点）")
    private List<SimulationApproverVo> approvers;

    @Schema(description = "是否与上一审批节点预计为同一人连续处理")
    private Boolean consecutiveSameApprover;

    @Schema(description = "上一审批节点 id（连续同人时）")
    private String consecutiveWithNodeId;

    @Schema(description = "上一审批节点名称（连续同人时）")
    private String consecutiveWithNodeName;

    @Schema(description = "所属并行节点 id（节点位于并行路径内时）")
    private String parallelNodeId;

    @Schema(description = "所属并行节点名称")
    private String parallelNodeName;

    @Schema(description = "所属并行路径 id")
    private String parallelPathId;

    @Schema(description = "所属并行路径名称")
    private String parallelPathName;

    @Schema(description = "是否与另一并行路径的节点预计由同一人承担不同职责")
    private Boolean sameApproverAcrossPaths;

    @Schema(description = "另一并行路径上的同人节点 id")
    private String parallelWithNodeId;

    @Schema(description = "另一并行路径上的同人节点名称")
    private String parallelWithNodeName;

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
