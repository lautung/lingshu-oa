package com.lautung.lingshu.oa.schedule.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingResubmitRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingDayTimelineVo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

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

    // ------------------------------------------------------------------
    // 日程联动（#390，ADR 0080 §5）
    // ------------------------------------------------------------------

    /**
     * 在当前事务里锁定启用中的会议室行（{@code SELECT ... FOR UPDATE}）。
     * 调用方需在事务首条 DB 查询前先调用本方法，避免先做普通 SELECT 再锁行触发 InnoDB 快照读陷阱。
     */
    MeetingRoom lockRoom(Long roomId);

    /**
     * 只锁会议室行、暂不校验启用态（#398）：日程改期需要行锁才能安全释放/重占，但只改标题或
     * 受邀人时不该因为原会议室已停用就报「会议室已停用」。真正要预约时由调用方再调
     * {@link #requireRoomBookable}。
     *
     * <p>与 {@link #lockRoom} 一样，必须是调用方事务内的首条 DB 语句。
     */
    MeetingRoom lockRoomRow(Long roomId);

    /** 启用态校验（#398）：停用会议室禁止新预约与重提；与 {@link #lockRoomRow} 配对使用。 */
    void requireRoomBookable(MeetingRoom room);

    /**
     * 按（申请人, 提交标识）找已创建预约（#510 同键重放）；不存在返回 {@link Optional#empty()}。
     * 调用方需区分「不存在」与「存在但未关联日程（{@code eventId == null}）」（#505 跨路径同键）。
     */
    Optional<MeetingRoomBooking> findReplayBooking(Long applicantUserId, String idempotencyKey);

    /**
     * 在调用方事务里为日程建预约（日程 + 预约同事务创建）：与 {@link #create} 共用锁会议室、
     * 时段校验与半开区间判重，但<em>不</em>另起 {@code REQUIRES_NEW} 事务——日程回滚时预约一起回滚。
     */
    MeetingBookingVo createForEvent(Long applicantUserId, Long eventId, Long roomId, String subject,
                                    LocalDateTime startTime, LocalDateTime endTime,
                                    String idempotencyKey);

    /**
     * 释放日程名下的占用预约（日程改期/换室/取消时用）：审批中 201 拒绝（单据不反写审批）；
     * 未开始的已生效置 {@code -3 已取消}；已开始的一律 201；终态行不动。
     */
    void releaseForEvent(Long eventId, Long operatorUserId, String reason);

    /** 日程名下的预约（含终态；详情用来提示「会议室未通过/已释放」）。 */
    List<MeetingBookingVo> listByEvent(Long eventId);
}
