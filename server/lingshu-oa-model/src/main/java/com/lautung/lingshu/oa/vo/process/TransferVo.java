package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TransferVo {

    @NotBlank(message = "待办任务标识不能为空")
    @Schema(description = "待办任务标识（#597）：按任务 ID 定位并校验归属、当前状态与处理权限")
    private String taskId;

    @NotNull(message = "转办目标不能为空")
    @Schema(description = "转办目标用户id（不能是本人或申请人）")
    private Long targetUserId;
}
