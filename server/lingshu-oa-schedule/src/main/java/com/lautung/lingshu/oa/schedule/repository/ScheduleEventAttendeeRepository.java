package com.lautung.lingshu.oa.schedule.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.schedule.ScheduleEventAttendee;
import com.lautung.lingshu.oa.model.schedule.ScheduleVisibility;
import com.lautung.lingshu.oa.schedule.mapper.ScheduleEventAttendeeMapper;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventAttendeeRowVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 日程受邀关系持久化入口（#453，ADR 0086）：按日程/用户判存、已接受判定、整批重置待确认、
 * 按日程列表与批量装配读收在这里，service 不再构造 Wrapper。
 */
@Repository
public class ScheduleEventAttendeeRepository
        extends CrudRepository<ScheduleEventAttendeeMapper, ScheduleEventAttendee> {

    /** 某日程某用户的受邀行；不存在返回空。 */
    public Optional<ScheduleEventAttendee> findByEventAndUser(Long eventId, Long userId) {
        return Optional.ofNullable(baseMapper.selectOne(
                new LambdaQueryWrapper<ScheduleEventAttendee>()
                        .eq(ScheduleEventAttendee::getEventId, eventId)
                        .eq(ScheduleEventAttendee::getUserId, userId)));
    }

    /** 某用户是否是该日程的受邀人（任意响应态）。 */
    public boolean existsByEventAndUser(Long eventId, Long userId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ScheduleEventAttendee>()
                .eq(ScheduleEventAttendee::getEventId, eventId)
                .eq(ScheduleEventAttendee::getUserId, userId));
        return count != null && count > 0;
    }

    /** 某用户是否已接受该日程的邀请。 */
    public boolean existsAccepted(Long eventId, Long userId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<ScheduleEventAttendee>()
                .eq(ScheduleEventAttendee::getEventId, eventId)
                .eq(ScheduleEventAttendee::getUserId, userId)
                .eq(ScheduleEventAttendee::getResponseStatus, ScheduleVisibility.RESPONSE_ACCEPTED));
        return count != null && count > 0;
    }

    /** 改起止时间：该日程全部受邀人重置为待确认并清响应时间。 */
    public void resetToPending(Long eventId) {
        baseMapper.update(null, new LambdaUpdateWrapper<ScheduleEventAttendee>()
                .eq(ScheduleEventAttendee::getEventId, eventId)
                .set(ScheduleEventAttendee::getResponseStatus, ScheduleVisibility.RESPONSE_PENDING)
                .set(ScheduleEventAttendee::getRespondedAt, null));
    }

    /** 某日程当前的全部受邀行。 */
    public List<ScheduleEventAttendee> listByEventId(Long eventId) {
        return baseMapper.selectList(new LambdaQueryWrapper<ScheduleEventAttendee>()
                .eq(ScheduleEventAttendee::getEventId, eventId));
    }

    /** 一批日程的受邀人展示行（含响应态与展示名）：只读存活账号，空集合得零行。 */
    public List<ScheduleEventAttendeeRowVo> listRowsByEventIds(Collection<Long> eventIds) {
        return baseMapper.selectByEventIds(eventIds);
    }
}
