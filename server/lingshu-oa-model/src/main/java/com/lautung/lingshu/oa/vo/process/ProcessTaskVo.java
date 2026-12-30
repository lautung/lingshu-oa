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

    public static ProcessTaskVo of(String taskId, String taskName, String actionKind, boolean suspended) {
        ProcessTaskVo task = new ProcessTaskVo();
        task.setTaskId(taskId);
        task.setTaskName(taskName);
        task.setActionKind(actionKind);
        task.setSuspended(suspended);
        return task;
    }
}
