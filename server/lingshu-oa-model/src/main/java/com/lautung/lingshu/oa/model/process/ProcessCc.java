package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 抄送授权行（V3 迁移 {@code oa_process_cc}，ADR 0086）：抄送行只授予审批可见性，
 * 唯一键 {@code uk_oa_process_cc_source}/{@code uk_oa_process_cc_task} 让重复事件无害。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批抄送授权")
@TableName("oa_process_cc")
public class ProcessCc extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "审批流程id")
    @TableField("process_id")
    private Long processId;

    @Schema(description = "被抄送用户id")
    @TableField("user_id")
    private Long userId;

    @Schema(description = "来源类型（START 发起抄送 / TASK 节点规则抄送）")
    @TableField("source_type")
    private String sourceType;

    @Schema(description = "来源键（START 为审批 id，TASK 为 taskId）")
    @TableField("source_key")
    private String sourceKey;

    @Schema(description = "引擎任务id（发起抄送为空）")
    @TableField("task_id")
    private String taskId;
}
