package com.lautung.lingshu.oa.vo.schedule;

import com.fasterxml.jackson.annotation.JsonIgnore;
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

    @Schema(description = "所属会议室 id（时间轴按室分组用）")
    private Long roomId;

    /**
     * 关联日程的可见性（0 私有 / 1 仅参与者 / 2 全员公开），非关联日程为 {@code null}。
     * 这三个字段只为服务层脱敏判定服务，不下发到前端（#509，中 52）。
     */
    @JsonIgnore
    @Schema(hidden = true)
    private Integer eventVisibility;

    @JsonIgnore
    @Schema(hidden = true)
    private Long eventOrganizerUserId;

    /** 当前查看者是否为关联日程的「已接受」受邀人（1 是 / 0 否）。 */
    @JsonIgnore
    @Schema(hidden = true)
    private Integer eventAccepted;
}
