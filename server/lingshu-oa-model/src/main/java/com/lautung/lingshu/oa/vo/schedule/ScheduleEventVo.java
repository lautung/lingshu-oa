package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 日程视图（#390，ADR 0080 §2/§5）：单头 + 受邀人 + 关联预约摘要 + 当事人视角判定。
 *
 * <p>{@code myResponse} 只在本人是受邀人时有值（组织者恒为 null）；
 * {@code canEdit} 只对组织者为真——页面据此决定是否给编辑/取消入口；
 * {@code linkedBooking} 携带关联会议室预约的状态，被拒绝/撤回/取消时页面提示
 * 「会议室未通过/已释放」（日程本身保留，ADR 0080 §5）。
 */
@Data
@Schema(description = "日程")
public class ScheduleEventVo {

    @Schema(description = "日程 id")
    private Long id;

    @Schema(description = "主题")
    private String title;

    @Schema(description = "组织者用户 id")
    private Long organizerUserId;

    @Schema(description = "组织者展示名")
    private String organizerName;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Schema(description = "是否全天（0 否 / 1 是）")
    private Integer allDay;

    @Schema(description = "可见性（0 私有 / 1 仅参与者 / 2 全员公开）")
    private Integer visibility;

    @Schema(description = "地点")
    private String location;

    @Schema(description = "日程说明")
    private String description;

    @Schema(description = "会议纪要摘要")
    private String summary;

    @Schema(description = "预留关联知识库文档 id")
    private Long minutesDocId;

    @Schema(description = "状态（1 正常 / -3 已取消）")
    private Integer status;

    @Schema(description = "受邀人")
    private List<ScheduleAttendeeVo> attendees = new ArrayList<>();

    @Schema(description = "本人作为受邀人的响应态（组织者为 null）")
    private Integer myResponse;

    @Schema(description = "本人是否组织者（可编辑/取消）")
    private Boolean canEdit;

    @Schema(description = "本人是否可补纪要（组织者或已接受受邀人）")
    private Boolean canEditMinutes;

    @Schema(description = "关联的会议室预约（可空）")
    private LinkedBooking linkedBooking;

    /** 关联预约摘要：状态与会议室名；终态时页面据此提示未通过/已释放。 */
    @Data
    @Schema(description = "关联会议室预约")
    public static class LinkedBooking {

        @Schema(description = "预约 id")
        private Long id;

        @Schema(description = "会议室 id")
        private Long roomId;

        @Schema(description = "会议室名称")
        private String roomName;

        @Schema(description = "状态（1 审批中 / 2 已生效 / -1 已拒绝 / -2 已撤回 / -3 已取消）")
        private Integer status;
    }
}
