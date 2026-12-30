package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AddSignVo {

    public static final int MAX_ASSIGNEES = 50;

    @NotBlank(message = "待办任务标识不能为空")
    @Schema(description = "待办任务标识（#597）：按任务 ID 定位并校验归属、当前状态与处理权限")
    private String taskId;

    @NotNull(message = "加签类型不能为空")
    @Schema(description = "加签类型（1：前加签 2：后加签）")
    private Integer signType;

    @NotEmpty(message = "加签人不能为空")
    @Size(max = MAX_ASSIGNEES, message = "单次加签人数不能超过50人")
    @Schema(description = "加签人用户id清单（1..N 人，会签口径全部通过；不能含本人或申请人）")
    private List<Long> assigneeIds;
}
