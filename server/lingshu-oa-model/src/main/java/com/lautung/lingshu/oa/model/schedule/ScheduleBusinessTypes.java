package com.lautung.lingshu.oa.model.schedule;

/**
 * 日程/会议域的业务审批键（#388，ADR 0080 §4）：只有会议室预约会走审批，
 * 日程本身不走审批（取消/改期由组织者直接操作）。
 */
public final class ScheduleBusinessTypes {

    /** 会议室预约（{@code meeting_room_booking.id}）：需审批的预约走 BusinessApprovalStarter。 */
    public static final String ROOM_BOOKING = "schedule.room_booking";

    private ScheduleBusinessTypes() {
    }
}
