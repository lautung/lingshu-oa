package com.lautung.lingshu.oa.model.schedule;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Date;

/**
 * 日程受邀关系与响应态（#388，ADR 0080）：纯关系表，硬删。
 *
 * <p>邀请与响应是同一行的两种状态：{@code response_status} 0 待确认 / 1 已接受 / 2 已拒绝。
 * 组织者改起止时间时本表整批重置为 0（受邀人需要重新确认）。一人一日程只有一行，由唯一索引
 * {@code uk_schedule_attendee_event_user} 兜底；不带 {@code is_deleted}。
 */
@Data
@Schema(description = "日程受邀关系")
@TableName("schedule_event_attendee")
public class ScheduleEventAttendee implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "日程 id")
    @TableField("event_id")
    private Long eventId;

    @Schema(description = "受邀用户 id")
    @TableField("user_id")
    private Long userId;

    @Schema(description = "响应态（0 待确认 / 1 已接受 / 2 已拒绝）")
    @TableField("response_status")
    private Integer responseStatus;

    @Schema(description = "响应时间")
    @TableField("responded_at")
    private LocalDateTime respondedAt;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
