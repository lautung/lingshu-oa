package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 日程受邀人与响应态（#390，ADR 0080 §2）：一人一日程一行，响应三态 0/1/2。
 */
@Data
@Schema(description = "日程受邀人")
public class ScheduleAttendeeVo {

    @Schema(description = "受邀用户 id")
    private Long userId;

    @Schema(description = "展示名（姓名，缺失回退用户名）")
    private String displayName;

    @Schema(description = "响应态（0 待确认 / 1 已接受 / 2 已拒绝）")
    private Integer responseStatus;

    @Schema(description = "响应时间")
    private LocalDateTime respondedAt;
}
