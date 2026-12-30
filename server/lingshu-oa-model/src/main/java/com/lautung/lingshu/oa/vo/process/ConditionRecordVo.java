package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 审批条件判断记录（#580，ADR 0094）：按当时版本解释审批为何进入某个分支。
 * 记录只追加，模板变更或发布新版本不改写；版本状态（当前生效/历史）按读取时的模板当前版本判定。
 */
@Data
@Schema(description = "审批条件判断记录")
public class ConditionRecordVo {

    @Schema(description = "记录 id")
    private Long id;

    @Schema(description = "审批 id")
    private Long processId;

    @Schema(description = "适用模板版本 id")
    private Long templateVersionId;

    @Schema(description = "所属模板层 id")
    private Long templateDefinitionId;

    @Schema(description = "适用版本号（判断时快照）")
    private Integer templateVersionNo;

    @Schema(description = "适用版本标签（如 V1）")
    private String versionLabel;

    @Schema(description = "适用模板名称（判断时快照）")
    private String templateName;

    @Schema(description = "版本状态：CURRENT 当前生效 / HISTORICAL 历史版本 / UNKNOWN 版本未知")
    private String versionState;

    @Schema(description = "版本状态文案：当前生效版本 / 历史版本 / 版本未知")
    private String versionStateLabel;

    @Schema(description = "条件节点 id")
    private String conditionNodeId;

    @Schema(description = "条件节点名称（判断时快照）")
    private String conditionNodeName;

    @Schema(description = "参与判断的字段与值（按字段可见范围过滤、敏感值脱敏）")
    private List<ConditionFieldValueVo> fields;

    @Schema(description = "命中分支 id")
    private String selectedBranchId;

    @Schema(description = "命中分支名称（判断时快照）")
    private String selectedBranchName;

    @Schema(description = "是否命中默认分支")
    private Boolean defaultBranch;

    @Schema(description = "命中分支展示文案（默认分支或分支名称）")
    private String hitBranchLabel;

    @Schema(description = "按优先级实际求值过的分支结果")
    private List<ConditionBranchEvaluationVo> evaluations;

    @Schema(description = "判断时间")
    private Date decidedAt;
}
