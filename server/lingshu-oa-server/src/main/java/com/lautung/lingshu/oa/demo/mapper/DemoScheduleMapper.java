package com.lautung.lingshu.oa.demo.mapper;

import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程与会议室演示种子（#457，ADR 0086）：原 17 个 JDBC 调用点的 SQL 全部搬入 XML。
 *
 * <p>时间表达式按原调用固定为静态 SQL（{@code CURRENT_DATE + INTERVAL ...}），不在 XML 里拼接
 * 字符串（CODING_STANDARDS 禁止 {@code ${}}）；保留 {@code seedPendingBooking} 查询无 status
 * 过滤、{@code firstRoomId} 无 status 过滤、{@code schedule_event_attendee} 无 is_deleted 等
 * 原语义。id 查询返回 {@code List<Long>} 以保留「无唯一约束时取首行」的原行为。
 */
public interface DemoScheduleMapper {

    /** 待审批演示预约判重：按房号 + 主题 + status 取最新一条的 id。 */
    List<Long> selectPendingBookingIds(@Param("roomId") Long roomId,
                                       @Param("subject") String subject,
                                       @Param("status") int status);

    /** 已有待审批预约行：只把匹配状态的存活行起止时间与 update_time 挪到新时段。 */
    int updatePendingBookingTimes(@Param("id") Long id,
                                  @Param("startTime") LocalDateTime startTime,
                                  @Param("endTime") LocalDateTime endTime,
                                  @Param("updateTime") LocalDateTime updateTime,
                                  @Param("status") int status);

    /** 清理「审批中但没有审批实例」的历史孤儿演示预约（软删，不按房号限定）。 */
    int cleanupOrphanPendingBooking(@Param("subject") String subject,
                                    @Param("status") int status);

    /** 按名称取启用且未删除的会议室 id（无 ORDER BY，调用方取首行）。 */
    List<Long> selectEnabledRoomIdsByName(@Param("name") String name);

    /** 已生效演示预约判重：房号 + 主题，未删除行数。 */
    int countBookingsByRoomAndSubject(@Param("roomId") Long roomId,
                                      @Param("subject") String subject);

    /** 已生效演示预约：仅更新匹配状态的存活行至新时段。 */
    int updateTomorrowActiveBooking(@Param("roomId") Long roomId,
                                    @Param("subject") String subject,
                                    @Param("startTime") LocalDateTime startTime,
                                    @Param("endTime") LocalDateTime endTime,
                                    @Param("status") int status);

    /** 已生效演示预约：插入新时段记录。 */
    int insertTomorrowActiveBooking(@Param("roomId") Long roomId,
                                    @Param("applicantUserId") Long applicantUserId,
                                    @Param("deptId") Long deptId,
                                    @Param("subject") String subject,
                                    @Param("startTime") LocalDateTime startTime,
                                    @Param("endTime") LocalDateTime endTime,
                                    @Param("status") int status);

    /** 按名称取会议室 id（不过滤 status，与原 firstRoomId 一致）。 */
    List<Long> selectRoomIdsByName(@Param("name") String name);

    /**
     * 用户部门 id；保留原 RowMapper {@code result.getLong("dept_id")} 语义：行存在但列为 NULL
     * 时返回 0（{@code COALESCE}），无行返回 {@code null}。
     */
    Long selectDeptIdByUserId(@Param("userId") Long userId);

    /** 日程判重：组织者 + 标题取全部未删除 id，升序。 */
    List<Long> selectEventIdsByOrganizerAndTitle(@Param("organizerUserId") Long organizerUserId,
                                                 @Param("title") String title);

    /** 今日日程更新：今天 10:00–11:00（静态 SQL）。 */
    int updateEventToTodayMorning(@Param("id") Long id,
                                  @Param("allDay") int allDay,
                                  @Param("visibility") int visibility,
                                  @Param("status") int status);

    /** 明日待确认日程更新：明天 14:00–15:00（静态 SQL）。 */
    int updateEventToTomorrowAfternoon(@Param("id") Long id,
                                       @Param("allDay") int allDay,
                                       @Param("visibility") int visibility,
                                       @Param("status") int status);

    /** 今日日程插入：今天 10:00–11:00（静态 SQL）。 */
    int insertEventTodayMorning(@Param("title") String title,
                                @Param("organizerUserId") Long organizerUserId,
                                @Param("allDay") int allDay,
                                @Param("visibility") int visibility,
                                @Param("status") int status);

    /** 明日待确认日程插入：明天 14:00–15:00（静态 SQL）。 */
    int insertEventToTomorrowAfternoon(@Param("title") String title,
                                       @Param("organizerUserId") Long organizerUserId,
                                       @Param("allDay") int allDay,
                                       @Param("visibility") int visibility,
                                       @Param("status") int status);

    /** 插入后按「组织者 + 标题」取最新一条未删除日程 id。 */
    Long selectLatestEventId(@Param("organizerUserId") Long organizerUserId,
                             @Param("title") String title);

    /** 受邀关系表判重（纯关系表无 is_deleted）：event_id + user_id 行数。 */
    int countAttendee(@Param("eventId") Long eventId, @Param("userId") Long userId);

    /** 已有受邀行只改响应态与更新时间。 */
    int updateAttendeeResponse(@Param("eventId") Long eventId,
                               @Param("userId") Long userId,
                               @Param("responseStatus") int responseStatus);

    /** 插入受邀行；响应态为 1 时写 responded_at，否则留空。 */
    int insertAttendee(@Param("eventId") Long eventId,
                       @Param("userId") Long userId,
                       @Param("responseStatus") int responseStatus);

    /** 按用户名取未删除用户 id（无 status 过滤，调用方取首行）。 */
    List<Long> selectUserIdsByUsername(@Param("username") String username);
}
