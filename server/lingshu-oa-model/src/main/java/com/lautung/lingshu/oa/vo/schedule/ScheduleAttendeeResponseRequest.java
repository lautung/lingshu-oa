package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 受邀人响应（#390，ADR 0080 §2）：三态 0 待确认 / 1 已接受 / 2 已拒绝，写 {@code responded_at}。
 * 只有该日程的受邀人能响应，组织者不在受邀表里。
 */
@Data
@Schema(description = "受邀人响应")
public class ScheduleAttendeeResponseRequest {

    @NotNull(message = "响应状态不能为空")
    @Min(value = 0, message = "响应状态不合法")
    @Max(value = 2, message = "响应状态不合法")
    @Schema(description = "响应态（0 待确认 / 1 已接受 / 2 已拒绝）")
    private Integer responseStatus;
}
