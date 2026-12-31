package com.lautung.lingshu.oa.model.process;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 审批任务超时计时（#603，审批二期 P5a）：节点办理时限编译成的逐任务计时行。
 *
 * <p>任务在 TASK_CREATED 时按收到时间（Flowable 任务创建时刻）加自然小时数算出
 * {@code dueAt}；并行路径与会签节点的每个任务各自一行。{@code lastAutoUrgeAt} 是
 * 自动催办 24 小时频控与多实例抢占的唯一持久标记，{@code closedAt} 表示任务已完成或
 * 审批已终态，扫描侧不再重复处理。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "审批任务超时计时")
@TableName("oa_process_task_timeout")
public class ProcessTaskTimeout extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "审批主键")
    @TableField("process_id")
    private Long processId;

    @Schema(description = "引擎任务 id（Flowable task id）")
    @TableField("task_id")
    private String taskId;

    @Schema(description = "节点标识（Flowable taskDefinitionKey，对应 sidecar 节点 id）")
    @TableField("node_key")
    private String nodeKey;

    @Schema(description = "节点办理时限（自然小时）")
    @TableField("time_limit_hours")
    private Integer timeLimitHours;

    @Schema(description = "到期时刻（任务收到时间 + 办理时限自然小时）")
    @TableField("due_at")
    private Date dueAt;

    @Schema(description = "最近一次自动催办时刻（24 小时频控与多实例抢占标记）")
    @TableField("last_auto_urge_at")
    private Date lastAutoUrgeAt;

    @Schema(description = "计时关闭时刻（任务完成或审批终态后）")
    @TableField("closed_at")
    private Date closedAt;
}
