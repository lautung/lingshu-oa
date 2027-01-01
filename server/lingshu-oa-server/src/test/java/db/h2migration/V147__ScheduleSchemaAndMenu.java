package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 日程会议底座（#388，ADR 0080）：四张表 + 索引 + 会议管理菜单（/business/meeting 目录/两页/五按钮）。
 *
 * <p>本票只落结构与菜单种子，会议室/预约 CRUD 与并发占坑归 #389、个人与受邀日程/忙闲归 #390、
 * 演示种子与回归归 #392。建表用 {@code CREATE TABLE IF NOT EXISTS} 已是幂等；MySQL 8 不支持
 * {@code CREATE INDEX IF NOT EXISTS}，索引先查元数据再建（与 V110/V130/V139/V143 同一纪律）。
 *
 * <p>{@code schedule_event_attendee} 是纯关系表，硬删、无 {@code is_deleted}（与考勤组成员同一约定）。
 * 无外键：{@code meeting_room_booking.event_id} 只是可空关联列，跨表一致性由服务层保证。
 *
 * <p>菜单与按钮行是纯 DML，放 {@code db/seed/meeting_menu_v147.sql}，全部由 {@code NOT EXISTS} 守住。
 */
public class V147__ScheduleSchemaAndMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/meeting_menu_v147.sql";

    private static final String EVENT_TABLE = """
            CREATE TABLE IF NOT EXISTS schedule_event (
              id BIGINT NOT NULL AUTO_INCREMENT,
              title VARCHAR(100) NOT NULL,
              organizer_user_id BIGINT NOT NULL,
              start_time DATETIME NOT NULL,
              end_time DATETIME NOT NULL,
              all_day TINYINT NOT NULL DEFAULT 0,
              visibility TINYINT NOT NULL DEFAULT 1,
              location VARCHAR(100) DEFAULT NULL,
              description VARCHAR(1000) DEFAULT NULL,
              summary VARCHAR(2000) DEFAULT NULL,
              minutes_doc_id BIGINT DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 1,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 纯关系表（硬删）：带 create_time/update_time，没有 is_deleted。 */
    private static final String ATTENDEE_TABLE = """
            CREATE TABLE IF NOT EXISTS schedule_event_attendee (
              id BIGINT NOT NULL AUTO_INCREMENT,
              event_id BIGINT NOT NULL,
              user_id BIGINT NOT NULL,
              response_status TINYINT NOT NULL DEFAULT 0,
              responded_at DATETIME DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              PRIMARY KEY (id)
            )
            """;

    private static final String ROOM_TABLE = """
            CREATE TABLE IF NOT EXISTS meeting_room (
              id BIGINT NOT NULL AUTO_INCREMENT,
              name VARCHAR(60) NOT NULL,
              location VARCHAR(100) DEFAULT NULL,
              capacity INT NOT NULL,
              equipment VARCHAR(255) DEFAULT NULL,
              open_start TIME DEFAULT NULL,
              open_end TIME DEFAULT NULL,
              need_approval TINYINT NOT NULL DEFAULT 0,
              status TINYINT NOT NULL DEFAULT 1,
              sort_order INT NOT NULL DEFAULT 0,
              remark VARCHAR(255) DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String BOOKING_TABLE = """
            CREATE TABLE IF NOT EXISTS meeting_room_booking (
              id BIGINT NOT NULL AUTO_INCREMENT,
              room_id BIGINT NOT NULL,
              event_id BIGINT DEFAULT NULL,
              applicant_user_id BIGINT NOT NULL,
              dept_id BIGINT NOT NULL,
              subject VARCHAR(100) NOT NULL,
              start_time DATETIME NOT NULL,
              end_time DATETIME NOT NULL,
              status TINYINT NOT NULL DEFAULT 2,
              remark VARCHAR(255) DEFAULT NULL,
              cancel_reason VARCHAR(255) DEFAULT NULL,
              canceled_by BIGINT DEFAULT NULL,
              submit_time DATETIME DEFAULT NULL,
              finish_time DATETIME DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 索引名 → 建索引语句（表 ADR 0080 表结构草案，只加不改）。 */
    private static final String[][] INDEXES = {
            {"idx_schedule_event_time",
                    "CREATE INDEX idx_schedule_event_time ON schedule_event (start_time, end_time)"},
            {"idx_schedule_event_organizer",
                    "CREATE INDEX idx_schedule_event_organizer "
                            + "ON schedule_event (organizer_user_id, start_time)"},
            {"uk_schedule_attendee_event_user",
                    "CREATE UNIQUE INDEX uk_schedule_attendee_event_user "
                            + "ON schedule_event_attendee (event_id, user_id)"},
            {"idx_schedule_attendee_user",
                    "CREATE INDEX idx_schedule_attendee_user "
                            + "ON schedule_event_attendee (user_id, response_status)"},
            {"idx_meeting_room_status_sort",
                    "CREATE INDEX idx_meeting_room_status_sort ON meeting_room (status, sort_order)"},
            {"idx_booking_room_time_status",
                    "CREATE INDEX idx_booking_room_time_status "
                            + "ON meeting_room_booking (room_id, start_time, end_time, status)"},
            {"idx_booking_applicant_status",
                    "CREATE INDEX idx_booking_applicant_status "
                            + "ON meeting_room_booking (applicant_user_id, status)"},
            {"idx_booking_event", "CREATE INDEX idx_booking_event ON meeting_room_booking (event_id)"},
            {"idx_booking_dept_time",
                    "CREATE INDEX idx_booking_dept_time ON meeting_room_booking (dept_id, start_time)"},
    };

    private static final String[] TABLES = {
            "schedule_event", "schedule_event_attendee", "meeting_room", "meeting_room_booking"};

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute(EVENT_TABLE);
            statement.execute(ATTENDEE_TABLE);
            statement.execute(ROOM_TABLE);
            statement.execute(BOOKING_TABLE);
        }
        for (String[] index : INDEXES) {
            if (!hasIndex(connection, index[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(index[1]);
                }
            }
        }
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED_RESOURCE));
    }

    /**
     * H2 的索引在元数据里挂在表上，MySQL 挂在 catalog 上；按索引名在四张表上各找一遍即可
     * （索引名全库唯一，与 V139/V143 同一写法）。
     */
    private boolean hasIndex(Connection connection, String indexName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        for (String table : TABLES) {
            try (ResultSet indexes = metaData.getIndexInfo(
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
}
