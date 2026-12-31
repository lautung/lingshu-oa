package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 审批模拟场景（#605，审批二期 P6a）：保存手填测试输入与模拟申请人，并保留最近一次重跑结果
 * 作为路径差异比对基准。基准结果不替代同版发布检查（#582 只认当前指纹的成功模拟记录）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批模板模拟场景")
@TableName("oa_process_template_simulation_scenario")
public class ProcessTemplateSimulationScenario extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "所属模板层 id（oa_process_template_def.id）")
    @TableField("template_id")
    private Long templateId;

    @Schema(description = "保存时模板版本 id（oa_process_template.id）")
    @TableField("process_template_id")
    private Long processTemplateId;

    @Schema(description = "场景名称")
    @TableField("name")
    private String name;

    @Schema(description = "模拟申请人用户 id")
    @TableField("applicant_id")
    private Long applicantId;

    @Schema(description = "保存/最近操作人用户 id")
    @TableField("operator_id")
    private Long operatorId;

    @Schema(description = "手填测试数据 JSON")
    @TableField("test_data")
    private String testData;

    @Schema(description = "最近一次运行记录 id（oa_process_template_simulation.id）")
    @TableField("last_simulation_id")
    private Long lastSimulationId;

    @Schema(description = "最近一次运行针对的模板版本 id")
    @TableField("last_template_version_id")
    private Long lastTemplateVersionId;

    @Schema(description = "最近一次运行的内容指纹")
    @TableField("last_content_fingerprint")
    private String lastContentFingerprint;

    @Schema(description = "最近一次运行是否成功：1 成功 / 0 失败")
    @TableField("last_success")
    private Integer lastSuccess;

    @Schema(description = "最近一次运行结果 JSON（路径差异比对基准）")
    @TableField("last_result")
    private String lastResult;

    @Schema(description = "最近一次运行失败原因")
    @TableField("last_error_message")
    private String lastErrorMessage;

    @Schema(description = "最近一次运行时间")
    @TableField("last_run_time")
    private java.util.Date lastRunTime;
}
