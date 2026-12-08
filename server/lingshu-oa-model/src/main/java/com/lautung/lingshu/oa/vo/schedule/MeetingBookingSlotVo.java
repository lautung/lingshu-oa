package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议室某日的占用段（#389，ADR 0080 §6）：办事时间轴的一行。
 *
 * <p>对外只展示「已占用 + 预约人姓名 + 起止时间 + 预约状态」；{@code subject} 在他人视角
 * 为占位文案，只有本人是关联日程参与者或关联日程全员公开时才给真实主题。
 */
@Data
@Schema(description = "会议室占用段")
public class MeetingBookingSlotVo {

    @Schema(description = "预约 id")
    private Long id;

    @Schema(description = "预约人 id")
    private Long applicantUserId;

    @Schema(description = "预约人姓名")
    private String applicantName;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Schema(description = "状态（1 审批中 / 2 已生效）")
    private Integer status;

    @Schema(description = "展示主题（可能脱敏）")
    private String subject;

    @Schema(description = "本人是否为该预约的创建人")
    private Boolean mine;
}
