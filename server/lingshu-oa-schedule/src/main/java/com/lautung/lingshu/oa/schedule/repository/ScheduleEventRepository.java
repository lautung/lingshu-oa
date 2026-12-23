package com.lautung.lingshu.oa.schedule.repository;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.schedule.ScheduleEvent;
import com.lautung.lingshu.oa.model.schedule.ScheduleVisibility;
import com.lautung.lingshu.oa.schedule.mapper.ScheduleEventMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 日程持久化入口（#453，ADR 0086）：行锁、我的日程/待确认受邀/忙闲读与三处显式 CAS 更新
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class ScheduleEventRepository extends CrudRepository<ScheduleEventMapper, ScheduleEvent> {

    /**
     * 锁住日程行（{@code SELECT ... FOR UPDATE}）；不存在或已删返回空。
     * 调用方保证它是事务内首条 DB 查询（改期/取消/补纪要）。
     */
    public Optional<ScheduleEvent> findForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 我的日程：本人组织或受邀、与区间相交的未取消日程，按开始时间/id 升序。 */
    public List<ScheduleEvent> listMine(Long userId, LocalDateTime begin, LocalDateTime end) {
        return baseMapper.selectMine(userId, begin, end);
    }

    /** 待确认受邀：本人受邀、响应态 0、未取消且尚未结束的日程。 */
    public List<ScheduleEvent> listPendingInvites(Long userId, LocalDateTime now) {
        return baseMapper.selectPendingInvites(userId, now);
    }

    /** 同事忙闲：本人组织或已接受、可见性非私有、未取消且与区间相交的日程。 */
    public List<ScheduleEvent> listBusy(Long userId, LocalDateTime begin, LocalDateTime end) {
        return baseMapper.selectBusy(userId, begin, end);
    }

    /**
     * 改期 CAS：仅组织者且未取消时，显式覆盖主题/起止/全天/可见性/地点/说明
     * （支持把可空字段清空）；返回是否命中行。
     *
     * @param eventId        目标日程 id
     * @param organizerUserId 组织者 id（CAS 条件）
     * @param fields         待写入的 7 个可改字段
     */
    public boolean updateForReschedule(Long eventId, Long organizerUserId, ScheduleEvent fields) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<ScheduleEvent>()
                .eq(ScheduleEvent::getId, eventId)
                .eq(ScheduleEvent::getOrganizerUserId, organizerUserId)
                .eq(ScheduleEvent::getStatus, ScheduleVisibility.EVENT_ACTIVE)
                .set(ScheduleEvent::getTitle, fields.getTitle())
                .set(ScheduleEvent::getStartTime, fields.getStartTime())
                .set(ScheduleEvent::getEndTime, fields.getEndTime())
                .set(ScheduleEvent::getAllDay, fields.getAllDay())
                .set(ScheduleEvent::getVisibility, fields.getVisibility())
                .set(ScheduleEvent::getLocation, fields.getLocation())
                .set(ScheduleEvent::getDescription, fields.getDescription()));
        return updated > 0;
    }

    /** 取消 CAS：仅组织者且未取消时置已取消；返回是否命中行。 */
    public boolean cancelIfActive(Long eventId, Long organizerUserId) {
        int updated = baseMapper.update(null, new LambdaUpdateWrapper<ScheduleEvent>()
                .eq(ScheduleEvent::getId, eventId)
                .eq(ScheduleEvent::getOrganizerUserId, organizerUserId)
                .eq(ScheduleEvent::getStatus, ScheduleVisibility.EVENT_ACTIVE)
                .set(ScheduleEvent::getStatus, ScheduleVisibility.EVENT_CANCELED));
        return updated > 0;
    }

    /** 纪要写入：仅未取消行，显式 set 摘要与文档 id（支持清空为 null）。 */
    public void updateMinutes(Long eventId, String summary, Long minutesDocId) {
        baseMapper.update(null, new LambdaUpdateWrapper<ScheduleEvent>()
                .eq(ScheduleEvent::getId, eventId)
                .eq(ScheduleEvent::getStatus, ScheduleVisibility.EVENT_ACTIVE)
                .set(ScheduleEvent::getSummary, summary)
                .set(ScheduleEvent::getMinutesDocId, minutesDocId));
    }
}
