package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 办事「会议室预约」某日的占用时间轴（#389，ADR 0080 §6）。
 *
 * <p>会议室列表与占用段一起下发：时间轴要按会议室分行渲染，缺一侧就得多打一次请求。
 * 只含启用会议室与既有「审批中/已生效」预约（停用会议室的既有预约仍展示）。
 */
@Data
@Schema(description = "会议室占用时间轴")
public class MeetingDayTimelineVo {

    @Schema(description = "查询日期")
    private LocalDate date;

    @Schema(description = "会议室（按 sortOrder 升序）")
    private List<RoomLine> rooms = new ArrayList<>();

    /** 一行 = 一个会议室 + 当日占用段。 */
    @Data
    @Schema(description = "会议室占用行")
    public static class RoomLine {

        @Schema(description = "会议室 id")
        private Long roomId;

        @Schema(description = "会议室名称")
        private String roomName;

        @Schema(description = "状态（1 启用 / 0 停用）")
        private Integer status;

        @Schema(description = "容纳人数")
        private Integer capacity;

        @Schema(description = "开放开始时刻（null 全天）")
        private LocalTime openStart;

        @Schema(description = "开放结束时刻（null 全天）")
        private LocalTime openEnd;

        @Schema(description = "是否需要审批")
        private Integer needApproval;

        @Schema(description = "当日占用段（按开始时间升序）")
        private List<MeetingBookingSlotVo> slots = new ArrayList<>();
    }
}
