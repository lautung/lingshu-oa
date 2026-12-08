package com.lautung.lingshu.oa.vo.schedule;

import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会议室预约视图（#389，ADR 0080）：预约行 + 会议室名 + 预约人姓名 + 审批摘要。
 *
 * <p>{@code finished} 是读侧派生：{@code status = 2 && end_time <= now}，不落库、不跑定时任务。
 * {@code displaySubject} 是脱敏后的主题：办事时间轴对外只给「已占用 + 预约人 + 起止 + 状态」，
 * 只有本人是关联日程参与者或关联日程全员公开时才给真实主题（ADR 0080 §6）。
 */
@Data
@Schema(description = "会议室预约")
public class MeetingBookingVo {

    @Schema(description = "预约 id")
    private Long id;

    @Schema(description = "会议室 id")
    private Long roomId;

    @Schema(description = "会议室名称")
    private String roomName;

    @Schema(description = "关联日程 id")
    private Long eventId;

    @Schema(description = "预约人 id")
    private Long applicantUserId;

    @Schema(description = "预约人姓名")
    private String applicantName;

    @Schema(description = "提交时部门 id")
    private Long deptId;

    @Schema(description = "部门名称")
    private String deptName;

    @Schema(description = "主题（当事人视角）")
    private String subject;

    @Schema(description = "脱敏后的展示主题（他人时间轴可能为占位文案）")
    private String displaySubject;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Schema(description = "状态（1 审批中 / 2 已生效 / -1 已拒绝 / -2 已撤回 / -3 已取消）")
    private Integer status;

    @Schema(description = "是否已结束（派生：已生效且结束时间已过）")
    private Boolean finished;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "取消原因")
    private String cancelReason;

    @Schema(description = "取消人 id")
    private Long canceledBy;

    @Schema(description = "提交时间")
    private LocalDateTime submitTime;

    @Schema(description = "终态时间")
    private LocalDateTime finishTime;

    @Schema(description = "最近一条审批摘要")
    private BusinessApprovalSummary latestApproval;
}
