package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 抄送规则行（V3 迁移 {@code oa_process_cc_rule}，ADR 0086）：节点创建时按流程定义键 +
 * 任务定义键命中规则，把启用用户抄送给审批。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批抄送规则")
@TableName("oa_process_cc_rule")
public class ProcessCcRule extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "流程定义key")
    @TableField("process_definition_key")
    private String processDefinitionKey;

    @Schema(description = "任务定义key")
    @TableField("task_definition_key")
    private String taskDefinitionKey;

    @Schema(description = "被抄送用户id")
    @TableField("user_id")
    private Long userId;
}
