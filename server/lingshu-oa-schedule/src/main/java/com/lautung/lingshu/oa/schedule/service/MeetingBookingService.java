package com.lautung.lingshu.oa.schedule.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingResubmitRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingDayTimelineVo;

import java.time.LocalDate;
import java.util.List;

/**
 * 会议室预约（#389，ADR 0080 §4/§5/§6）：提交即占坑、并发半开区间防重、可选审批三态回调、
 * 拒绝/撤回后同单重提、主动与强制取消。
 */
public interface MeetingBookingService {

    /** 办事：某日占用时间轴（只读登录即可，含脱敏）。 */
    MeetingDayTimelineVo timeline(Long viewerUserId, LocalDate date);

    /** 办事：我的预约（只读本人，全部状态）。 */
    List<MeetingBookingVo> myBookings(Long applicantUserId);

    /** 办事：创建预约（免审直入已生效；需审入审批中并立即占坑）。 */
    MeetingBookingVo create(Long applicantUserId, MeetingBookingSaveRequest request);

    /** 办事：拒绝/撤回后改时段同单重提。 */
    MeetingBookingVo resubmit(Long applicantUserId, MeetingBookingResubmitRequest request);

    /** 办事：本人主动取消未开始的已生效预约。 */
    MeetingBookingVo cancelByApplicant(Long applicantUserId, Long id);

    /** 后台台账分页（五档 DataScope）。 */
    IPage<MeetingBookingVo> ledger(Page<MeetingBookingVo> page, MeetingBookingQueryVo query,
                                   DataScope scope);

    /** 后台台账详情（同范围门）。 */
    MeetingBookingVo ledgerDetail(Long id, DataScope scope);

    /** 后台强制取消（仅未开始的已生效；审批中一律拒绝）。 */
    MeetingBookingVo forceCancel(Long id, Long operatorUserId, DataScope scope, String reason);
}
