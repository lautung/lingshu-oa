package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 流程包中的一个审批节点（userTask）及其审批人配置（#610）。 */
@Data
@Schema(description = "流程包审批节点与审批人配置")
public class PackageApprovalNodeVo {

    @Schema(description = "BPMN 节点 id")
    private String nodeId;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "BPMN 节点类型（userTask）")
    private String nodeType;

    @Schema(description = "BPMN 写死的 assignee（如有）")
    private String bpmnAssignee;

    @Schema(description = "BPMN 候选用户（如有）")
    private List<String> bpmnCandidateUsers = new ArrayList<>();

    @Schema(description = "BPMN 候选组（如有）")
    private List<String> bpmnCandidateGroups = new ArrayList<>();

    @Schema(description = "已保存的审批人规则（如有）")
    private PackageApproverRuleVo approverRule;

    @Schema(description = "审批人配置来源：RULE / BPMN_ASSIGNEE / BPMN_CANDIDATE / MISSING")
    private String approverSource;

    @Schema(description = "可视化设计器是否支持该节点类型")
    private boolean designerSupported = true;

    @Schema(description = "设计器表达说明（如多实例、候选配置等限制）")
    private String designerNote;
}
