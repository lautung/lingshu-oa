package com.lautung.lingshu.oa.model.schedule;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lautung.lingshu.oa.model.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 会议室预约（#388，ADR 0080）：无草稿态，提交即占坑。
 *
 * <p>占用集合是 {@code status in (1, 2)}：审批中（{@code need_approval = 1} 才进入）与已生效
 * 都算占用，拒绝/撤回/取消释放时段。并发防重在创建与重提时对会议室行
 * {@code SELECT ... FOR UPDATE} 串行化后再按半开区间判重。
 *
 * <p>「已结束」不落库也不跑定时任务，由读侧按 {@code status = 2 AND end_time <= now} 派生。
 * {@code dept_id} 是提交时部门快照，与 {@code applicant_user_id} 一起构成预约台账的
 * DataScope 两列；{@code event_id} 可空关联日程（联动语义见 ADR 0080 §5）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "会议室预约")
@TableName("meeting_room_booking")
public class MeetingRoomBooking extends BaseEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "会议室 id")
    @TableField("room_id")
    private Long roomId;

    @Schema(description = "关联日程 id（可空）")
    @TableField("event_id")
    private Long eventId;

    @Schema(description = "预约人用户 id（DataScope 本人列）")
    @TableField("applicant_user_id")
    private Long applicantUserId;

    @Schema(description = "提交时部门快照（DataScope 部门列）")
    @TableField("dept_id")
    private Long deptId;

    @Schema(description = "预约主题")
    @TableField("subject")
    private String subject;

    @Schema(description = "开始时间（半开区间起点，同一自然日内）")
    @TableField("start_time")
    private LocalDateTime startTime;

    @Schema(description = "结束时间（半开区间终点）")
    @TableField("end_time")
    private LocalDateTime endTime;

    @Schema(description = "状态（1 审批中 / 2 已生效 / -1 已拒绝 / -2 已撤回 / -3 已取消）")
    @TableField("status")
    private Integer status;

    @Schema(description = "备注")
    @TableField("remark")
    private String remark;

    @Schema(description = "取消原因")
    @TableField("cancel_reason")
    private String cancelReason;

    @Schema(description = "取消人用户 id")
    @TableField("canceled_by")
    private Long canceledBy;

    @Schema(description = "提交时间")
    @TableField("submit_time")
    private LocalDateTime submitTime;

    @Schema(description = "终态时间")
    @TableField("finish_time")
    private LocalDateTime finishTime;

    @Schema(description = "创建提交标识（同申请人同键重放；可空）")
    @TableField("idempotency_key")
    private String idempotencyKey;
}
