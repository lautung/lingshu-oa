package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 审批只读模拟运行记录（#581，ADR 0095）：关联已保存的模板版本、内容指纹与本次输入/输出。
 * 成功与失败运行都保留；#582 依据内容指纹判定「至少一次有效成功模拟」及变更后失效。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批模板模拟运行记录")
@TableName("oa_process_template_simulation")
public class ProcessTemplateSimulation extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "被模拟的模板版本 id（oa_process_template.id）")
    @TableField("process_template_id")
    private Long processTemplateId;

    @Schema(description = "所属模板层 id（oa_process_template_def.id）")
    @TableField("template_id")
    private Long templateId;

    @Schema(description = "模拟内容指纹（SHA-256，随流程/条件/审批人/相关字段变化）")
    @TableField("content_fingerprint")
    private String contentFingerprint;

    @Schema(description = "模拟申请人用户 id")
    @TableField("applicant_id")
    private Long applicantId;

    @Schema(description = "执行模拟的操作人用户 id")
    @TableField("operator_id")
    private Long operatorId;

    @Schema(description = "手填测试数据 JSON")
    @TableField("test_data")
    private String testData;

    @Schema(description = "模拟输出 JSON")
    @TableField("result")
    private String result;

    @Schema(description = "是否成功：1 成功 / 0 失败")
    @TableField("success")
    private Integer success;

    @Schema(description = "失败原因")
    @TableField("error_message")
    private String errorMessage;
}
