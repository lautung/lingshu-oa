package com.lautung.lingshu.oa.model.schedule;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 日程事件（#388，ADR 0080）：个人/受邀/会议日程的单头。
 *
 * <p>时间按服务器本地时间存 {@code start_time}/{@code end_time}，语义是半开区间
 * {@code [start_time, end_time)}；全天或跨天全天由服务端规范成起日 {@code 00:00:00}
 * 至止日次日 {@code 00:00:00}，不额外冗余日期列。
 *
 * <p>{@code visibility} 三档（0 私有 / 1 仅参与者 / 2 全员公开）决定他人「同事忙闲」能看到什么；
 * 受邀关系与响应态在 {@link ScheduleEventAttendee}。会议室预约与日程是两套表
 * （{@link MeetingRoomBooking#getEventId()} 可空关联本表）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "日程事件")
@TableName("schedule_event")
public class ScheduleEvent extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "主题（≤100）")
    @TableField("title")
    private String title;

    @Schema(description = "组织者用户 id")
    @TableField("organizer_user_id")
    private Long organizerUserId;

    @Schema(description = "开始时间（半开区间起点）")
    @TableField("start_time")
    private LocalDateTime startTime;

    @Schema(description = "结束时间（半开区间终点，全天为止日次日 00:00）")
    @TableField("end_time")
    private LocalDateTime endTime;

    @Schema(description = "是否全天（0 否 / 1 是）")
    @TableField("all_day")
    private Integer allDay;

    @Schema(description = "可见性（0 私有 / 1 仅参与者 / 2 全员公开）")
    @TableField("visibility")
    private Integer visibility;

    @Schema(description = "地点（自由文本，可空）")
    @TableField("location")
    private String location;

    @Schema(description = "日程说明（≤1000）")
    @TableField("description")
    private String description;

    @Schema(description = "会议纪要摘要（≤2000）")
    @TableField("summary")
    private String summary;

    @Schema(description = "预留关联知识库文档 id（无外键）")
    @TableField("minutes_doc_id")
    private Long minutesDocId;

    @Schema(description = "状态（1 正常 / -3 已取消）")
    @TableField("status")
    private Integer status;
}
