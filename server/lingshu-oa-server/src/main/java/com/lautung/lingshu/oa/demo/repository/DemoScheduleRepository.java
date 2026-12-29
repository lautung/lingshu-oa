package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoScheduleMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 日程与会议室演示种子的持久化入口（#457，ADR 0086）：普通 {@code @Repository} 包装
 * {@link DemoScheduleMapper}（不继承 {@code CrudRepository}），SQL 与时间表达式全在 XML。
 *
 * <p>原来用 {@code List} + {@code findFirst()/get(0)} 的查询继续返回 {@link Optional}
 * 首行（不用单行 {@code selectOne}，避免无唯一约束时抛多行异常）。
 */
@Repository
public class DemoScheduleRepository {

    private final DemoScheduleMapper scheduleMapper;

    public DemoScheduleRepository(DemoScheduleMapper scheduleMapper) {
        this.scheduleMapper = scheduleMapper;
    }

    /** 待审批演示预约的最新一条 id（限定 status）。 */
    public Optional<Long> findLatestPendingBookingId(Long roomId, String subject, int status) {
        return scheduleMapper.selectPendingBookingIds(roomId, subject, status).stream().findFirst();
    }

    /** 更新待审批预约时段（仅更新匹配 status 的存活行）。 */
    public int updatePendingBookingTimes(Long id, LocalDateTime startTime, LocalDateTime endTime,
                                         LocalDateTime updateTime, int status) {
        return scheduleMapper.updatePendingBookingTimes(id, startTime, endTime, updateTime, status);
    }

    /** 清理历史孤儿待审批演示预约；返回软删行数。 */
    public int cleanupOrphanPendingBooking(String subject, int submittedStatus) {
        return scheduleMapper.cleanupOrphanPendingBooking(subject, submittedStatus);
    }

    /** 启用会议室按名称的首条 id；无则空。 */
    public Optional<Long> findEnabledRoomIdByName(String name) {
        return scheduleMapper.selectEnabledRoomIdsByName(name).stream().findFirst();
    }

    /** 已生效预约按房号 + 主题判重行数。 */
    public int countBookingsByRoomAndSubject(Long roomId, String subject) {
        return scheduleMapper.countBookingsByRoomAndSubject(roomId, subject);
    }

    /** 已生效演示预约：仅更新匹配状态的存活行至新时段。 */
    public int updateTomorrowActiveBooking(Long roomId, String subject,
                                           LocalDateTime startTime, LocalDateTime endTime,
                                           int status) {
        return scheduleMapper.updateTomorrowActiveBooking(
                roomId, subject, startTime, endTime, status);
    }

    /** 已生效演示预约：插入新时段记录。 */
    public int insertTomorrowActiveBooking(Long roomId, Long applicantUserId, Long deptId,
                                           String subject, LocalDateTime startTime,
                                           LocalDateTime endTime, int status) {
        return scheduleMapper.insertTomorrowActiveBooking(
                roomId, applicantUserId, deptId, subject, startTime, endTime, status);
    }

    /** 会议室按名称的首条 id（不过滤 status）；无则空。 */
    public Optional<Long> findRoomIdByName(String name) {
        return scheduleMapper.selectRoomIdsByName(name).stream().findFirst();
    }

    /**
     * 用户部门 id；账号不存在/已删返回空，行存在但 {@code dept_id} 为 NULL 时与原
     * {@code ResultSet.getLong} 一致返回 {@code 0L}。
     */
    public Optional<Long> findDeptIdByUserId(Long userId) {
        return Optional.ofNullable(scheduleMapper.selectDeptIdByUserId(userId));
    }

    /** 日程判重：组织者 + 标题的全部未删除 id，升序。 */
    public List<Long> findEventIds(Long organizerUserId, String title) {
        return scheduleMapper.selectEventIdsByOrganizerAndTitle(organizerUserId, title);
    }

    /** 今日日程更新为今天 10:00–11:00。 */
    public int updateEventToTodayMorning(Long id, int allDay, int visibility, int status) {
        return scheduleMapper.updateEventToTodayMorning(id, allDay, visibility, status);
    }

    /** 明日日程更新为明天 14:00–15:00。 */
    public int updateEventToTomorrowAfternoon(Long id, int allDay, int visibility, int status) {
        return scheduleMapper.updateEventToTomorrowAfternoon(id, allDay, visibility, status);
    }

    /** 插入今日日程（今天 10:00–11:00）。 */
    public int insertEventTodayMorning(String title, Long organizerUserId, int allDay,
                                       int visibility, int status) {
        return scheduleMapper.insertEventTodayMorning(
                title, organizerUserId, allDay, visibility, status);
    }

    /** 插入明日日程（明天 14:00–15:00）。 */
    public int insertEventToTomorrowAfternoon(String title, Long organizerUserId, int allDay,
                                              int visibility, int status) {
        return scheduleMapper.insertEventToTomorrowAfternoon(
                title, organizerUserId, allDay, visibility, status);
    }

    /** 插入后取最新一条未删除日程 id。 */
    public Long findLatestEventId(Long organizerUserId, String title) {
        return scheduleMapper.selectLatestEventId(organizerUserId, title);
    }

    /** 受邀关系表按 event_id + user_id 判重行数。 */
    public int countAttendee(Long eventId, Long userId) {
        return scheduleMapper.countAttendee(eventId, userId);
    }

    /** 更新已有受邀行的响应态。 */
    public int updateAttendeeResponse(Long eventId, Long userId, int responseStatus) {
        return scheduleMapper.updateAttendeeResponse(eventId, userId, responseStatus);
    }

    /** 插入受邀行。 */
    public int insertAttendee(Long eventId, Long userId, int responseStatus) {
        return scheduleMapper.insertAttendee(eventId, userId, responseStatus);
    }

    /** 按用户名的首条未删除用户 id；无则空。 */
    public Optional<Long> findUserIdByUsername(String username) {
        return scheduleMapper.selectUserIdsByUsername(username).stream().findFirst();
    }
}
