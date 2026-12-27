package com.lautung.lingshu.oa.schedule;

import db.migration.V147__ScheduleSchemaAndMenu;
import db.migration.V155__MeetingRoomActiveNameUnique;
import db.migration.V156__MeetingBookingIdempotencyKey;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static com.lautung.lingshu.oa.auth.LoginAuthContractTest.InMemoryRedisConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #388 的迁移合同：V147 在 H2 上跑真迁移建出四张日程会议表与全部索引、会议管理菜单
 * （/business/meeting 目录/两页/五按钮）与 super_admin 补授；迁移重复执行幂等
 * （菜单与授予都不增行）。
 *
 * <p>参与关系表 {@code schedule_event_attendee} 是纯关系表（硬删），刻意没有
 * {@code is_deleted}——与考勤组成员同一约定，所以它单独断言「没有该列」。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_schedule_migration;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@ActiveProfiles("test")
@Import(InMemoryRedisConfig.class)
class ScheduleMigrationContractTest {

    private static final List<String> SOFT_DELETE_TABLES = List.of(
            "schedule_event",
            "meeting_room",
            "meeting_room_booking");

    /** 纯关系表：硬删，没有 is_deleted。 */
    private static final String ATTENDEE_TABLE = "schedule_event_attendee";

    private static final List<String> ALL_TABLES = List.of(
            "schedule_event",
            "schedule_event_attendee",
            "meeting_room",
            "meeting_room_booking");

    private static final List<String> UNIQUE_INDEXES = List.of("uk_schedule_attendee_event_user");

    private static final List<String> ORDINARY_INDEXES = List.of(
            "idx_schedule_event_time",
            "idx_schedule_event_organizer",
            "idx_schedule_attendee_user",
            "idx_meeting_room_status_sort",
            "idx_booking_room_time_status",
            "idx_booking_applicant_status",
            "idx_booking_event",
            "idx_booking_dept_time");

    private static final List<String> MEETING_PAGES = List.of(
            "/business/meeting/room",
            "/business/meeting/booking");

    private static final List<String> MEETING_BUTTONS = List.of(
            "meeting:room:add", "meeting:room:edit", "meeting:room:remove",
            "meeting:room:status", "meeting:booking:cancel");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void v147BuildsFourTablesIndexesAndMeetingMenusIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '147' AND success = TRUE"));

        for (String table : ALL_TABLES) {
            assertTrue(tableExists(table), "缺表: " + table);
        }
        for (String table : SOFT_DELETE_TABLES) {
            assertEquals(1L, columnCount(table, "is_deleted"), table + " 缺 is_deleted");
        }
        assertEquals(0L, columnCount(ATTENDEE_TABLE, "is_deleted"),
                ATTENDEE_TABLE + " 是纯关系表，不应有 is_deleted");

        // 关键列存在性：四张表的业务语义列少一个都会让后续票的 SQL 落空。
        assertEquals(1L, columnCount("schedule_event", "visibility"));
        assertEquals(1L, columnCount("schedule_event", "all_day"));
        assertEquals(1L, columnCount(ATTENDEE_TABLE, "response_status"));
        assertEquals(1L, columnCount("meeting_room", "need_approval"));
        assertEquals(1L, columnCount("meeting_room_booking", "dept_id"));
        assertEquals(1L, columnCount("meeting_room_booking", "event_id"));

        for (String index : UNIQUE_INDEXES) {
            assertTrue(indexExists(index), "缺唯一索引: " + index);
        }
        for (String index : ORDINARY_INDEXES) {
            assertTrue(indexExists(index), "缺索引: " + index);
        }

        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                + "WHERE c.path='/business/meeting' AND c.type=0 AND c.is_deleted=0 "
                + "AND d.path='/business' AND d.type=0"));
        for (String page : MEETING_PAGES) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                    + "WHERE c.path='" + page + "' AND c.type=1 AND c.is_deleted=0 "
                    + "AND d.path='/business/meeting' AND d.type=0"), "缺页面: " + page);
        }
        for (String button : MEETING_BUTTONS) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b WHERE b.perms='" + button
                    + "' AND b.type=2 AND b.is_deleted=0"), "缺按钮点: " + button);
        }
        // 按钮挂在正确的父页上：会议室四个挂 room、强制取消挂 booking。
        assertEquals(4, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id=b.parent_id "
                + "WHERE b.type=2 AND p.path='/business/meeting/room' "
                + "AND b.perms IN ('meeting:room:add','meeting:room:edit','meeting:room:remove',"
                + "'meeting:room:status')"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id=b.parent_id "
                + "WHERE b.type=2 AND p.path='/business/meeting/booking' "
                + "AND b.perms='meeting:booking:cancel'"));

        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=0 AND m.path='/business/meeting'"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=1 AND m.path IN ('/business/meeting/room','/business/meeting/booking')"));
        assertEquals(5, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=2 AND m.perms IN ('meeting:room:add','meeting:room:edit',"
                + "'meeting:room:remove','meeting:room:status','meeting:booking:cancel')"));

        replayMigrationIsIdempotent();
    }

    @Test
    void v155EnforcesUniqueActiveMeetingRoomNameAndReplaysIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '155' AND success = TRUE"));
        assertEquals(1L, columnCount("meeting_room", "active_name"));
        assertTrue(indexExists("uk_meeting_room_active_name"));

        String name = "T510唯一会议室";
        try {
            jdbcTemplate.update("INSERT INTO meeting_room (name, capacity, need_approval, status, "
                    + "sort_order, is_deleted) VALUES (?, 4, 0, 1, 0, 0)", name);
            assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                    "INSERT INTO meeting_room (name, capacity, need_approval, status, "
                            + "sort_order, is_deleted) VALUES (?, 4, 0, 1, 0, 0)", name));

            // 软删后生成列为 NULL，同名会议室可重新创建。
            jdbcTemplate.update("UPDATE meeting_room SET is_deleted = 1 WHERE name = ?", name);
            jdbcTemplate.update("INSERT INTO meeting_room (name, capacity, need_approval, status, "
                    + "sort_order, is_deleted) VALUES (?, 4, 0, 1, 0, 0)", name);
            assertEquals(1, count("SELECT COUNT(*) FROM meeting_room WHERE name = 'T510唯一会议室' "
                    + "AND is_deleted = 0"));
        } finally {
            jdbcTemplate.update("DELETE FROM meeting_room WHERE name = ?", name);
        }

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V155__MeetingRoomActiveNameUnique().migrate(context);
            new V155__MeetingRoomActiveNameUnique().migrate(context);
        }
        assertEquals(1L, columnCount("meeting_room", "active_name"));
        assertTrue(indexExists("uk_meeting_room_active_name"));
    }

    @Test
    void v156AddsBookingIdempotencyKeyUniquePerApplicantAndReplaysIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '156' AND success = TRUE"));
        assertEquals(1L, columnCount("meeting_room_booking", "idempotency_key"));
        assertTrue(indexExists("uk_meeting_booking_applicant_idempotency"));

        String insert = "INSERT INTO meeting_room_booking (room_id, applicant_user_id, dept_id, subject, "
                + "start_time, end_time, status, idempotency_key, is_deleted) "
                + "VALUES (9999, ?, 1, 'T510幂等', '2026-03-10 10:00:00', '2026-03-10 11:00:00', 2, ?, 0)";
        try {
            jdbcTemplate.update(insert, 9510L, "k1");
            jdbcTemplate.update(insert, 9510L, "k2");
            // 同键不同申请人互不影响（索引按申请人隔离）。
            jdbcTemplate.update(insert, 9511L, "k1");
            // 同申请人同键冲突由唯一索引兜底。
            assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(insert, 9510L, "k1"));
            // 可空键允许多个 NULL（历史行/旧客户端不带键）。
            jdbcTemplate.update(insert, 9510L, null);
            jdbcTemplate.update(insert, 9510L, null);
            assertEquals(2, count("SELECT COUNT(*) FROM meeting_room_booking "
                    + "WHERE applicant_user_id = 9510 AND idempotency_key IS NULL"));
        } finally {
            jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE applicant_user_id IN (9510, 9511)");
        }

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V156__MeetingBookingIdempotencyKey().migrate(context);
            new V156__MeetingBookingIdempotencyKey().migrate(context);
        }
        assertEquals(1L, columnCount("meeting_room_booking", "idempotency_key"));
        assertTrue(indexExists("uk_meeting_booking_applicant_idempotency"));
    }

    private void replayMigrationIsIdempotent() throws Exception {
        long menus = count("SELECT COUNT(*) FROM sys_menu");
        long grants = count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0");
        long indexes = count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_schedule_%' OR index_name LIKE 'idx_schedule_%' "
                + "OR index_name LIKE 'idx_meeting_%' OR index_name LIKE 'idx_booking_%'");
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V147__ScheduleSchemaAndMenu().migrate(context);
            new V147__ScheduleSchemaAndMenu().migrate(context);
        }
        assertEquals(menus, count("SELECT COUNT(*) FROM sys_menu"));
        assertEquals(grants, count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0"));
        assertEquals(indexes, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_schedule_%' OR index_name LIKE 'idx_schedule_%' "
                + "OR index_name LIKE 'idx_meeting_%' OR index_name LIKE 'idx_booking_%'"));
    }

    private boolean tableExists(String table) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             ResultSet tables = connection.getMetaData().getTables(
                     connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            while (tables.next()) {
                if (table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private long columnCount(String table, String column) {
        Long result = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = ? AND column_name = ?", Long.class,
                table.toUpperCase(), column.toUpperCase());
        return result == null ? 0L : result;
    }

    private boolean indexExists(String indexName) throws SQLException {
        for (String table : ALL_TABLES) {
            try (Connection connection = dataSource.getConnection();
                 ResultSet indexes = connection.getMetaData().getIndexInfo(
                         connection.getCatalog(), null, table, false, false)) {
                while (indexes.next()) {
                    String name = indexes.getString("INDEX_NAME");
                    if (name != null && name.equalsIgnoreCase(indexName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }
}
