package com.lautung.lingshu.oa.schedule.service;

import com.lautung.lingshu.oa.vo.schedule.ScheduleAttendeeResponseRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventQueryVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleFreeBusyVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleMinutesRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleTodayVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleUserRefVo;

import java.time.LocalDate;
import java.util.List;

/**
 * 个人/受邀日程（#390，ADR 0080 §2/§5/§6）：无草稿态、服务端规范化全天时段、
 * 三档可见性、受邀三态响应、仅组织者可改期/取消、组织者与已接受受邀人可补纪要，
 * 以及与会议室预约的同事务联动。
 */
public interface ScheduleEventService {

    /** 我的日程：本人组织或受邀、与查询区间相交的未取消日程。 */
    List<ScheduleEventVo> mine(Long userId, ScheduleEventQueryVo query);

    /** 日程详情：组织者、受邀人与全员公开日程可读。 */
    ScheduleEventVo detail(Long userId, Long id);

    /** 新建（带会议室时同事务建预约）。 */
    ScheduleEventVo create(Long userId, ScheduleEventSaveRequest request);

    /** 修改（仅组织者；改时间重置受邀态并释放旧占坑）。 */
    ScheduleEventVo update(Long userId, ScheduleEventUpdateRequest request);

    /** 取消（仅组织者；同事务释放未开始的已生效预约）。 */
    void cancel(Long userId, Long id);

    /** 受邀人响应三态。 */
    ScheduleEventVo respond(Long userId, Long id, ScheduleAttendeeResponseRequest request);

    /** 保存会议纪要（组织者或已接受受邀人）。 */
    ScheduleEventVo saveMinutes(Long userId, Long id, ScheduleMinutesRequest request);

    /** 同事忙闲：只返回忙碌时段，标题按可见性脱敏。 */
    ScheduleFreeBusyVo freeBusy(Long viewerUserId, Long userId, LocalDate date);

    /** 工作台今日日程：当日日程 + 待确认受邀。 */
    ScheduleTodayVo today(Long userId);

    /**
     * 同事下拉（登录即有）：启用账号的展示名。不能复用部门页的 {@code userOptions}——
     * 那个端点挂后台页面授予，办事用户没有菜单权限。
     */
    List<ScheduleUserRefVo> colleagueOptions();
}
