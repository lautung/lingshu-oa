package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 审批模板预约发布（#604，审批二期 P5b）：发布人按 UTC+8 预约一个未发布版本的发布，
 * 预约期间锁定该版本；到期由 Spring 调度复验通过才切换当前生效版本，失败记录原因并后台提醒。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批模板预约发布")
@TableName("oa_process_template_publish_schedule")
public class ProcessTemplatePublishSchedule extends BaseEntity {

    private static final long serialVersionUID = 1L;

    /** 待执行（锁定唯一未发布版本）。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 已按预约复验通过并切换当前生效版本。 */
    public static final String STATUS_EXECUTED = "EXECUTED";
    /** 到期复验或切换失败，保留原生效版本并记录原因。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 发布人取消预约，解除版本锁定。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    @Schema(description = "所属模板层 id（oa_process_template_def.id）")
    @TableField("template_id")
    private Long templateId;

    @Schema(description = "被预约的模板版本 id（oa_process_template.id）")
    @TableField("process_template_id")
    private Long processTemplateId;

    @Schema(description = "预约发布时间（UTC+8 业务时间）")
    @TableField("scheduled_at")
    private LocalDateTime scheduledAt;

    @Schema(description = "状态：PENDING / EXECUTED / FAILED / CANCELLED")
    @TableField("status")
    private String status;

    @Schema(description = "预约人用户 id")
    @TableField("operator_id")
    private Long operatorId;

    @Schema(description = "预约时确认的版本修订")
    @TableField("revision")
    private Integer revision;

    @Schema(description = "预约时确认的风险警告 code 列表 JSON")
    @TableField("confirmed_warnings")
    private String confirmedWarnings;

    @Schema(description = "预约时填写的发布说明")
    @TableField("release_note")
    private String releaseNote;

    @Schema(description = "到期执行时间（成功或失败）")
    @TableField("executed_at")
    private LocalDateTime executedAt;

    @Schema(description = "到期复验/切换失败原因")
    @TableField("failure_reason")
    private String failureReason;
}
