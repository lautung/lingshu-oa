package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 演示日程会议的「开箱可见」补丁（#392，ADR 0080 §种子草案）。
 *
 * <p>V148 只种结构性数据（会议室、审批模板与映射），时间相关的日程与预约留给这里：
 * 演示栈每次启动都要让「今日日程」卡片与待确认受邀有内容，而 Flyway 迁移只在首次执行，
 * 写死日期的种子过一天就过期。这里按 {@code CURRENT_DATE} 每日重算一次，按
 * 「标题 + 组织者」判重，已有行只更新起止时间与受邀态，不重复插入。
 *
 * <p>「审批中」的演示预约不直接写库，而是走 {@link MeetingBookingService#create} 真实发起：
 * 状态 {@code 1} 的预约必须配一条 {@code oa_process}，否则在审批中心看不到、申请人也撤不回
 * （#398 发现的孤儿占坑）。
 *
 * <p>失败不阻断演示栈：单段异常只记日志，页面显示空卡。
 */
@Component
@Profile("demo")
public class DemoScheduleSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoScheduleSeeder.class);

    /** 日程状态（ADR 0080：1 正常 / -3 已取消）；读面一律 `status = 1`。 */
    private static final int EVENT_ACTIVE = 1;

    /** 预约状态（ADR 0080 §4）：1 审批中 / 2 已生效。 */
    private static final int BOOKING_SUBMITTED = 1;
    private static final int BOOKING_ACTIVE = 2;

    /** 已生效那条演示预约：免审会议室、明日 16:00。 */
    private static final String ACTIVE_BOOKING_SUBJECT = "演示：明日设备联调";

    /** 待审批那条演示预约：需审批会议室、明日 17:00（落在 09:00–18:00 开放时段内）。 */
    private static final String PENDING_BOOKING_ROOM = "302 大会议室";
    private static final String PENDING_BOOKING_SUBJECT = "演示：明日方案沟通（待审批）";
    private static final String PENDING_BOOKING_KEY = "demo-schedule-booking-pending";
    private static final int PENDING_BOOKING_HOUR = 17;

    private final JdbcTemplate jdbcTemplate;

    private final MeetingBookingService bookingService;

    public DemoScheduleSeeder(JdbcTemplate jdbcTemplate, MeetingBookingService bookingService) {
        this.jdbcTemplate = jdbcTemplate;
        this.bookingService = bookingService;
    }

    void seed() {
        try {
            Long alice = userId("alice");
            Long bob = userId("bob");
            Long carol = userId("carol");
            if (alice == null || bob == null || carol == null) {
                log.warn("Compose 演示用户不齐，跳过日程演示种子");
                return;
            }
            seedTodayEvent(alice, bob);
            seedPendingInvite(alice, bob, carol);
            seedFreeRoomBooking(alice);
        } catch (RuntimeException e) {
            log.warn("Compose 演示日程种子失败，演示栈继续: {}", e.getMessage(), e);
        }
    }

    /** 今天的日程：alice 组织、bob 已接受（今日卡片两侧都能看到）。 */
    private void seedTodayEvent(Long alice, Long bob) {
        // status 必须是 EVENT_ACTIVE(1)：读面一律 `and e.status = 1`，传 0 的日程开箱不可见。
        Long eventId = upsertEvent(alice, "演示：今日项目周会", 0, 1, EVENT_ACTIVE,
                "CURRENT_DATE + INTERVAL '10' HOUR", "CURRENT_DATE + INTERVAL '11' HOUR");
        upsertAttendee(eventId, bob, 1);
    }

    /** 明天的待确认受邀：bob 组织、alice 待确认（工作台与我的日程顶部都能练响应）。 */
    private void seedPendingInvite(Long alice, Long bob, Long carol) {
        Long eventId = upsertEvent(bob, "演示：明日方案评审", 0, 1, EVENT_ACTIVE,
                "CURRENT_DATE + INTERVAL '1' DAY + INTERVAL '14' HOUR",
                "CURRENT_DATE + INTERVAL '1' DAY + INTERVAL '15' HOUR");
        upsertAttendee(eventId, alice, 0);
        upsertAttendee(eventId, carol, 0);
    }

    /** 已生效的会议室占用：放在明日 16:00，与演示日程错开，供时间轴演示。 */
    private void seedFreeRoomBooking(Long alice) {
        Long roomId = firstRoomId();
        if (roomId == null) {
            return;
        }
        Long deptId = deptIdOf(alice);
        if (deptId == null) {
            return;
        }
        // 免审房只种「已生效」那一条：审批中那条必须走真实发起（见 seedPendingBooking）。
        upsertBooking(roomId, alice, deptId, ACTIVE_BOOKING_SUBJECT, 16);
        seedPendingBooking(alice);
    }

    /**
     * 待审批预约（#398）：必须走 {@code MeetingBookingService.create} 真实发起，让 oa_process
     * 一起产生。
     *
     * <p>此前这里直接在免审会议室上用 SQL 插一条 {@code status = 1}，没有任何审批实例——审批
     * 中心看不到它、申请人也撤不回，是一条永远卡在「审批中」的孤儿占坑。现在换成需审批的
     * 302 大会议室、落在开放时段内（17:00–18:00），由服务层判重并起审批。
     *
     * <p>防重：提交键固定，同日重放由服务层按「同键在途」返回原单；跨日重启时提交键已落在
     * 完成的提交上，因此先用「主题 + 未取消」判重，已有行就只把时段挪到明天。
     */
    private void seedPendingBooking(Long alice) {
        Long roomId = roomIdByName(PENDING_BOOKING_ROOM);
        if (roomId == null) {
            return;
        }
        String subject = PENDING_BOOKING_SUBJECT;
        // 旧版种子留下的孤儿（status = 1 但没有 oa_process）：先清掉，否则它既占坑又不可审批。
        cleanupOrphanPendingBooking(subject);
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(PENDING_BOOKING_HOUR, 0);
        Long existing = jdbcTemplate.query(
                "SELECT id FROM meeting_room_booking WHERE room_id = ? AND subject = ? "
                        + "AND is_deleted = 0 ORDER BY id DESC LIMIT 1",
                (result, row) -> result.getLong("id"), roomId, subject).stream().findFirst().orElse(null);
        if (existing != null) {
            jdbcTemplate.update(
                    "UPDATE meeting_room_booking SET start_time = ?, end_time = ?, update_time = ? "
                            + "WHERE id = ?",
                    start, start.plusHours(1), LocalDateTime.now(), existing);
            return;
        }
        MeetingBookingSaveRequest request = new MeetingBookingSaveRequest();
        request.setRoomId(roomId);
        request.setSubject(subject);
        request.setStartTime(start);
        request.setEndTime(start.plusHours(1));
        request.setRemark("演示：审批中即占坑，可在审批中心批准或由申请人撤回");
        request.setIdempotencyKey(PENDING_BOOKING_KEY);
        bookingService.create(alice, request);
    }

    /**
     * 清掉「审批中却没有审批实例」的历史种子行（旧版种子的遗留）。
     *
     * <p>刻意<em>不</em>按房号限定（#398）：旧版把这条演示预约种在免审的 301 小会议室上，
     * 新版改种到需审批的 302，按房号过滤就永远清不到存量孤儿。限定条件只有「演示主题 +
     * status = 1 + 无 oa_process」，非种子产生的真实预约都带审批行，不会被误删。
     */
    private void cleanupOrphanPendingBooking(String subject) {
        int removed = jdbcTemplate.update(
                "UPDATE meeting_room_booking b SET is_deleted = 1, update_time = CURRENT_TIMESTAMP "
                        + "WHERE b.subject = ? AND b.is_deleted = 0 AND b.status = ? "
                        + "AND NOT EXISTS (SELECT 1 FROM oa_process p "
                        + "WHERE p.business_type = 'schedule.room_booking' AND p.business_id = b.id "
                        + "AND p.is_deleted = 0)",
                subject, BOOKING_SUBMITTED);
        if (removed > 0) {
            log.info("清理历史孤儿演示预约 {} 条", removed);
        }
    }

    private Long roomIdByName(String name) {
        List<Long> rooms = jdbcTemplate.query(
                "SELECT id FROM meeting_room WHERE name = ? AND is_deleted = 0 AND status = 1",
                (result, row) -> result.getLong("id"), name);
        if (rooms.isEmpty()) {
            log.warn("Compose 演示会议室 {} 不存在或已停用，跳过待审批预约种子", name);
            return null;
        }
        return rooms.get(0);
    }

    /**
     * 按「会议室 + 主题」判重后落一条<em>已生效</em>预约，起止时间每天按 {@code CURRENT_DATE} 重算。
     *
     * <p>只服务免审会议室那条演示行：审批中的预约必须配 {@code oa_process}，由
     * {@link #seedPendingBooking} 走服务层真实发起。
     */
    private void upsertBooking(Long roomId, Long alice, Long deptId, String subject, int startHour) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ? AND subject = ? "
                        + "AND is_deleted = 0", Integer.class, roomId, subject);
        if (existing != null && existing > 0) {
            jdbcTemplate.update(
                    "UPDATE meeting_room_booking SET start_time = CURRENT_DATE + INTERVAL '1' DAY "
                            + "+ INTERVAL '" + startHour + "' HOUR, end_time = CURRENT_DATE "
                            + "+ INTERVAL '1' DAY + INTERVAL '" + (startHour + 1) + "' HOUR, "
                            + "update_time = CURRENT_TIMESTAMP "
                            + "WHERE room_id = ? AND subject = ? AND is_deleted = 0",
                    roomId, subject);
            return;
        }
        // 已生效的预约有终态时间：finish_time 取提交时刻，台账按 end_time 派生「已结束」。
        jdbcTemplate.update(
                "INSERT INTO meeting_room_booking (room_id, event_id, applicant_user_id, dept_id, subject, "
                        + "start_time, end_time, status, submit_time, finish_time, create_time, update_time, "
                        + "is_deleted) VALUES (?, NULL, ?, ?, ?, CURRENT_DATE + INTERVAL '1' DAY "
                        + "+ INTERVAL '" + startHour + "' HOUR, CURRENT_DATE + INTERVAL '1' DAY "
                        + "+ INTERVAL '" + (startHour + 1) + "' HOUR, "
                        + "?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                roomId, alice, deptId, subject, BOOKING_ACTIVE);
    }

    private Long firstRoomId() {
        List<Long> rooms = jdbcTemplate.query(
                "SELECT id FROM meeting_room WHERE name = '301 小会议室' AND is_deleted = 0",
                (result, row) -> result.getLong("id"));
        if (rooms.isEmpty()) {
            log.warn("Compose 演示会议室不存在，跳过演示预约种子");
            return null;
        }
        return rooms.get(0);
    }

    private Long deptIdOf(Long userId) {
        Long deptId = jdbcTemplate.query(
                "SELECT dept_id FROM sys_user WHERE id = ? AND is_deleted = 0",
                (result, row) -> result.getLong("dept_id"), userId).stream().findFirst().orElse(null);
        if (deptId == null) {
            log.warn("Compose 演示用户没有部门，跳过演示预约种子");
        }
        return deptId;
    }

    /**
     * 按「组织者 + 标题」判重后落一条日程，返回 id。
     *
     * <p>已有行只改时间与说明：演示日程每天都要落在「今天/明天」，写死的日期过一天就废。
     */
    private Long upsertEvent(Long organizerUserId, String title, int allDay, int visibility,
                            int status, String startExpr, String endExpr) {
        List<Long> ids = jdbcTemplate.query(
                "SELECT id FROM schedule_event WHERE organizer_user_id = ? AND title = ? "
                        + "AND is_deleted = 0 ORDER BY id",
                (result, row) -> result.getLong("id"), organizerUserId, title);
        if (!ids.isEmpty()) {
            jdbcTemplate.update(
                    "UPDATE schedule_event SET start_time = " + startExpr + ", end_time = " + endExpr
                            + ", all_day = ?, visibility = ?, status = ?, update_time = CURRENT_TIMESTAMP "
                            + "WHERE id = ?", allDay, visibility, status, ids.get(0));
            return ids.get(0);
        }
        jdbcTemplate.update(
                "INSERT INTO schedule_event (title, organizer_user_id, start_time, end_time, all_day, "
                        + "visibility, status, create_time, update_time, is_deleted) VALUES (?, ?, "
                        + startExpr + ", " + endExpr + ", ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                title, organizerUserId, allDay, visibility, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM schedule_event WHERE organizer_user_id = ? AND title = ? "
                        + "AND is_deleted = 0 ORDER BY id DESC LIMIT 1",
                Long.class, organizerUserId, title);
    }

    /** 受邀行按唯一索引 (event_id, user_id) 判重：已有行只改响应态，不重复插。 */
    private void upsertAttendee(Long eventId, Long userId, int responseStatus) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                Integer.class, eventId, userId);
        if (existing != null && existing > 0) {
            jdbcTemplate.update(
                    "UPDATE schedule_event_attendee SET response_status = ?, update_time = CURRENT_TIMESTAMP "
                            + "WHERE event_id = ? AND user_id = ?", responseStatus, eventId, userId);
            return;
        }
        jdbcTemplate.update(
                "INSERT INTO schedule_event_attendee (event_id, user_id, response_status, responded_at, "
                        + "create_time, update_time) VALUES (?, ?, ?, CASE WHEN ? = 1 THEN CURRENT_TIMESTAMP "
                        + "ELSE NULL END, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                eventId, userId, responseStatus, responseStatus);
    }

    private Long userId(String username) {
        return jdbcTemplate.query(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0",
                (result, row) -> result.getLong("id"), username).stream().findFirst().orElse(null);
    }
}
