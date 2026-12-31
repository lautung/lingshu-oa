package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 查看者在一条审批上的待处理任务（#597）：同人承担多项职责时，客户端据此列出可选项，
 * 并以 {@code taskId} 调用通过/拒绝/转办/加签，不默认取第一项。
 */
@Data
@Schema(description = "查看者在审批上的待处理任务")
public class ProcessTaskVo {

    @Schema(description = "任务标识：引擎任务 id 或加签任务 id")
    private String taskId;

    @Schema(description = "任务名称（引擎 userTask name；加签任务为空）")
    private String taskName;

    @Schema(description = "动作面：APPROVE 通过/拒绝、CANDIDATE 候选人之一处理即认领、ADD_SIGN 加签处理")
    private String actionKind;

    @Schema(description = "前加签挂起标记：true 表示该任务等待加签人处理、暂不可动作")
    private Boolean suspended;

    @Schema(description = "超时标记（#603）：该任务所属节点已超过办理时限且任务仍未完成")
    private Boolean overdue;

    @Schema(description = "自动催办标记（#603）：该超时任务最近 24 小时内已被自动催办")
    private Boolean autoUrged;

    public static ProcessTaskVo of(String taskId, String taskName, String actionKind, boolean suspended) {
        return of(taskId, taskName, actionKind, suspended, null, null);
    }

    public static ProcessTaskVo of(String taskId, String taskName, String actionKind, boolean suspended,
                                   Boolean overdue, Boolean autoUrged) {
        ProcessTaskVo task = new ProcessTaskVo();
        task.setTaskId(taskId);
        task.setTaskName(taskName);
        task.setActionKind(actionKind);
        task.setSuspended(suspended);
        task.setOverdue(overdue);
        task.setAutoUrged(autoUrged);
        return task;
    }
}
