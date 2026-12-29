package com.lautung.lingshu.oa.schedule.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.schedule.MeetingBookingStatus;
import com.lautung.lingshu.oa.model.schedule.MeetingRoomBooking;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.schedule.mapper.MeetingBookingMapper;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSlotVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 会议室预约持久化入口（#453，ADR 0086）：忙闲判重、时间轴、台账分页/详情、跨表部门名读
 * 与三处 CAS 写收在这里，service 不再构造 Wrapper。
 */
@Repository
public class MeetingBookingRepository extends CrudRepository<MeetingBookingMapper, MeetingRoomBooking> {

    /** 半开区间判重：同室、占用态、与给定区间相交的行数；重提排除自身。 */
    public long countOverlapping(Long roomId, LocalDateTime startTime, LocalDateTime endTime,
                                 Long excludeId) {
        return baseMapper.countOverlapping(roomId, startTime, endTime, excludeId);
    }

    /** 全部会议室某日（半开区间）的占用段，随行带出脱敏判定字段。 */
    public List<MeetingBookingSlotVo> listSlotsForDay(Long viewerUserId, LocalDateTime dayStart,
                                                      LocalDateTime dayEnd) {
        return baseMapper.selectSlotsForDay(viewerUserId, dayStart, dayEnd);
    }

    /** 后台台账分页：五档数据范围落 dept_id 与 applicant_user_id。 */
    public IPage<MeetingBookingVo> pageLedger(Page<MeetingBookingVo> page,
                                              MeetingBookingQueryVo query, DataScope scope) {
        return baseMapper.selectLedgerPage(page, query, scope);
    }

    /** 台账详情：同一范围门；不可见或不存在返回 {@code null}。 */
    public MeetingBookingVo findLedgerDetail(Long id, DataScope scope) {
        return baseMapper.selectLedgerDetail(id, scope);
    }

    /** 部门名批量读（只读存活行）：id → name。 */
    public Map<Long, String> findDeptNames(Collection<Long> deptIds) {
        Map<Long, String> names = new HashMap<>();
        for (Map<String, Object> row : baseMapper.selectDeptNames(deptIds)) {
            names.put(((Number) row.get("id")).longValue(), (String) row.get("name"));
        }
        return names;
    }

    /** 按申请人 + 创建提交标识查已落库预约（同键重放依据；唯一索引保证至多一条）。 */
    public Optional<MeetingRoomBooking> findByApplicantAndIdempotencyKey(
            Long applicantUserId, String idempotencyKey) {
        return Optional.ofNullable(baseMapper.selectOne(
                new LambdaQueryWrapper<MeetingRoomBooking>()
                        .eq(MeetingRoomBooking::getApplicantUserId, applicantUserId)
                        .eq(MeetingRoomBooking::getIdempotencyKey, idempotencyKey)));
    }

    /** 本人预约（全部状态），按开始时间/id 倒序。 */
    public List<MeetingRoomBooking> listByApplicant(Long applicantUserId) {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getApplicantUserId, applicantUserId)
                .orderByDesc(MeetingRoomBooking::getStartTime)
                .orderByDesc(MeetingRoomBooking::getId));
    }

    /** 某日程的全部预约（含终态），按 id 倒序。 */
    public List<MeetingRoomBooking> listByEvent(Long eventId) {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getEventId, eventId)
                .orderByDesc(MeetingRoomBooking::getId));
    }

    /** 某日程名下仍占用的预约行（审批中/已生效），按 id 升序。 */
    public List<MeetingRoomBooking> listOccupyingByEvent(Long eventId) {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getEventId, eventId)
                .in(MeetingRoomBooking::getStatus, MeetingBookingStatus.occupyingCodes())
                .orderByAsc(MeetingRoomBooking::getId));
    }

    /** 一批日程的预约（含终态），按 id 倒序，装配时取每个日程的第一条。 */
    public List<MeetingRoomBooking> listByEventIds(Collection<Long> eventIds) {
        return baseMapper.selectList(new LambdaQueryWrapper<MeetingRoomBooking>()
                .in(MeetingRoomBooking::getEventId, eventIds)
                .orderByDesc(MeetingRoomBooking::getId));
    }

    /**
     * 重提 CAS：仅当行仍属本人且状态为拒绝/撤回时，显式更新全部可改字段（含可空字段）。
     *
     * @param booking 携带 id、applicantUserId 与新字段值
     * @return 是否命中并更新了行
     */
    public boolean updateForResubmit(MeetingRoomBooking booking) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getId, booking.getId())
                .eq(MeetingRoomBooking::getApplicantUserId, booking.getApplicantUserId())
                .in(MeetingRoomBooking::getStatus, MeetingBookingStatus.REJECTED.code(),
                        MeetingBookingStatus.WITHDRAWN.code())
                .set(MeetingRoomBooking::getRoomId, booking.getRoomId())
                .set(MeetingRoomBooking::getEventId, booking.getEventId())
                .set(MeetingRoomBooking::getDeptId, booking.getDeptId())
                .set(MeetingRoomBooking::getSubject, booking.getSubject())
                .set(MeetingRoomBooking::getStartTime, booking.getStartTime())
                .set(MeetingRoomBooking::getEndTime, booking.getEndTime())
                .set(MeetingRoomBooking::getRemark, booking.getRemark())
                .set(MeetingRoomBooking::getStatus, booking.getStatus())
                .set(MeetingRoomBooking::getSubmitTime, booking.getSubmitTime())
                .set(MeetingRoomBooking::getFinishTime, booking.getFinishTime()));
        return updated > 0;
    }

    /** 取消 CAS：仅当行仍为已生效时置已取消并写取消信息；返回是否命中行。 */
    public boolean cancelActive(Long bookingId, Long operatorUserId, String reason,
                                LocalDateTime finishTime) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getId, bookingId)
                .eq(MeetingRoomBooking::getStatus, MeetingBookingStatus.ACTIVE.code())
                .set(MeetingRoomBooking::getStatus, MeetingBookingStatus.CANCELED.code())
                .set(MeetingRoomBooking::getCancelReason, reason)
                .set(MeetingRoomBooking::getCanceledBy, operatorUserId)
                .set(MeetingRoomBooking::getFinishTime, finishTime));
        return updated > 0;
    }

    /** 审批终态回写 CAS：仅审批中行可写目标状态并记 finishTime；返回是否命中行。 */
    public boolean resolveSubmitted(Long bookingId, int targetStatus, LocalDateTime finishTime) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<MeetingRoomBooking>()
                .eq(MeetingRoomBooking::getId, bookingId)
                .eq(MeetingRoomBooking::getStatus, MeetingBookingStatus.SUBMITTED.code())
                .set(MeetingRoomBooking::getStatus, targetStatus)
                .set(MeetingRoomBooking::getFinishTime, finishTime));
        return updated > 0;
    }
}
