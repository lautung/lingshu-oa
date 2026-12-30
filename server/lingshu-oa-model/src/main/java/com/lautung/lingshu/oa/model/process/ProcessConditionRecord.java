package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 审批条件判断记录（#580，ADR 0094）：真实 Flowable 分流经过条件节点时追加的一条不可变记录。
 * 保存当时适用的模板版本快照、条件节点、参与判断的字段及值、判断结果、命中分支与判断时间；
 * 只追加，模板修订或发布新版本不改写历史行。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批条件判断记录")
@TableName("oa_process_condition_record")
public class ProcessConditionRecord extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "审批 id（oa_process.id）")
    @TableField("process_id")
    private Long processId;

    @Schema(description = "适用模板版本 id（oa_process_template.id，发起时冻结）")
    @TableField("template_version_id")
    private Long templateVersionId;

    @Schema(description = "所属模板层 id（oa_process_template_def.id）")
    @TableField("template_definition_id")
    private Long templateDefinitionId;

    @Schema(description = "适用版本号快照")
    @TableField("template_version_no")
    private Integer templateVersionNo;

    @Schema(description = "适用模板名称快照")
    @TableField("template_name")
    private String templateName;

    @Schema(description = "条件节点 id")
    @TableField("condition_node_id")
    private String conditionNodeId;

    @Schema(description = "条件节点名称快照")
    @TableField("condition_node_name")
    private String conditionNodeName;

    @Schema(description = "参与判断的字段及值 JSON 数组")
    @TableField("field_values")
    private String fieldValues;

    @Schema(description = "命中分支 id（默认分支为默认分支 id）")
    @TableField("selected_branch_id")
    private String selectedBranchId;

    @Schema(description = "命中分支名称快照")
    @TableField("selected_branch_name")
    private String selectedBranchName;

    @Schema(description = "是否命中默认分支：1 是 / 0 否")
    @TableField("default_branch")
    private Integer defaultBranch;

    @Schema(description = "逐分支求值结果 JSON 数组")
    @TableField("evaluations")
    private String evaluations;

    @Schema(description = "判断时间")
    @TableField("decided_at")
    private Date decidedAt;
}
