package com.lautung.lingshu.oa.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 演示日程会议的「开箱可见」补丁（#392，ADR 0080 §种子草案）。
 *
 * <p>V148 只种结构性数据（会议室、审批模板与映射），时间相关的日程与预约留给这里：
 * 演示栈每次启动都要让「今日日程」卡片与待确认受邀有内容，而 Flyway 迁移只在首次执行，
 * 写死日期的种子过一天就过期。这里按 {@code CURRENT_DATE} 每日重算一次，按
 * 「标题 + 组织者」判重，已有行只更新起止时间与受邀态，不重复插入。
 *
 * <p>失败不阻断演示栈：单段异常只记日志，页面显示空卡。
 */
@Component
@Profile("demo")
public class DemoScheduleSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoScheduleSeeder.class);

    private final JdbcTemplate jdbcTemplate;

    public DemoScheduleSeeder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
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
        Long eventId = upsertEvent(alice, "演示：今日项目周会", 0, 1, 0,
                "CURRENT_DATE + INTERVAL '10' HOUR", "CURRENT_DATE + INTERVAL '11' HOUR");
        upsertAttendee(eventId, bob, 1);
    }

    /** 明天的待确认受邀：bob 组织、alice 待确认（工作台与我的日程顶部都能练响应）。 */
    private void seedPendingInvite(Long alice, Long bob, Long carol) {
        Long eventId = upsertEvent(bob, "演示：明日方案评审", 0, 1, 0,
                "CURRENT_DATE + INTERVAL '1' DAY + INTERVAL '14' HOUR",
                "CURRENT_DATE + INTERVAL '1' DAY + INTERVAL '15' HOUR");
        upsertAttendee(eventId, alice, 0);
        upsertAttendee(eventId, carol, 0);
    }

    /** 已生效的会议室占用：放在明日 16:00，与演示日程错开，供时间轴演示。 */
    private void seedFreeRoomBooking(Long alice) {
        List<Long> rooms = jdbcTemplate.query(
                "SELECT id FROM meeting_room WHERE name = '301 小会议室' AND is_deleted = 0",
                (result, row) -> result.getLong("id"));
        if (rooms.isEmpty()) {
            log.warn("Compose 演示会议室不存在，跳过演示预约种子");
            return;
        }
        Long roomId = rooms.get(0);
        Long deptId = jdbcTemplate.query(
                "SELECT dept_id FROM sys_user WHERE id = ? AND is_deleted = 0",
                (result, row) -> result.getLong("dept_id"), alice).stream().findFirst().orElse(null);
        if (deptId == null) {
            log.warn("Compose 演示用户没有部门，跳过演示预约种子");
            return;
        }
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ? AND subject = ? "
                        + "AND is_deleted = 0", Integer.class, roomId, "演示：明日设备联调");
        if (existing != null && existing > 0) {
            jdbcTemplate.update(
                    "UPDATE meeting_room_booking SET start_time = CURRENT_DATE + INTERVAL '1' DAY "
                            + "+ INTERVAL '16' HOUR, end_time = CURRENT_DATE + INTERVAL '1' DAY "
                            + "+ INTERVAL '17' HOUR, update_time = CURRENT_TIMESTAMP "
                            + "WHERE room_id = ? AND subject = ? AND is_deleted = 0",
                    roomId, "演示：明日设备联调");
            return;
        }
        jdbcTemplate.update(
                "INSERT INTO meeting_room_booking (room_id, event_id, applicant_user_id, dept_id, subject, "
                        + "start_time, end_time, status, submit_time, finish_time, create_time, update_time, "
                        + "is_deleted) VALUES (?, NULL, ?, ?, ?, CURRENT_DATE + INTERVAL '1' DAY "
                        + "+ INTERVAL '16' HOUR, CURRENT_DATE + INTERVAL '1' DAY + INTERVAL '17' HOUR, "
                        + "2, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                roomId, alice, deptId, "演示：明日设备联调");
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
