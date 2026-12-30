package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 上传流程包结构分析报告（#610，P8b）：列出审批节点、审批人配置、条件分支、并行结构、
 * 可视化设计器无法直接表达的节点及原因。本报告只做结构分析，不模拟上传包业务路径，
 * 也不改变实际可执行性——原有上传、审批人检查、发布校验与执行入口保持不变。
 */
@Data
@Schema(description = "流程包结构分析报告")
public class ProcessPackageReportVo {

    @Schema(description = "分析范围：STRUCTURAL（仅结构分析）")
    private String analysisScope = "STRUCTURAL";

    @Schema(description = "结构分析与实际可执行性的边界说明")
    private PackageExecutionBoundaryVo execution = new PackageExecutionBoundaryVo();

    @Schema(description = "匹配到的流程定义 key")
    private String processDefinitionKey;

    @Schema(description = "流程名称")
    private String processName;

    @Schema(description = "流程 zip 无法解析 BPMN 时的说明")
    private String parseError;

    @Schema(description = "审批节点（userTask）及其审批人配置")
    private List<PackageApprovalNodeVo> approvalNodes = new ArrayList<>();

    @Schema(description = "条件分支（排他网关）")
    private List<PackageConditionBranchVo> conditionBranches = new ArrayList<>();

    @Schema(description = "并行结构（并行网关 / 多实例）")
    private List<PackageParallelStructureVo> parallelStructures = new ArrayList<>();

    @Schema(description = "可视化设计器无法直接表达的节点及原因")
    private List<PackageUnsupportedNodeVo> unsupportedNodes = new ArrayList<>();

    @Schema(description = "可视化设计器表达限制")
    private List<PackageLimitationVo> limitations = new ArrayList<>();

    @Schema(description = "统计摘要")
    private PackageReportSummaryVo summary = new PackageReportSummaryVo();
}
