package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 会议室预约创建幂等键（#510，中 53）：新增可空列 {@code idempotency_key} 与按申请人
 * 唯一的索引 {@code uk_meeting_booking_applicant_idempotency}，让免审直入路径也有同键
 * 重放兜底；历史行与旧客户端不带键时保持 NULL（MySQL/H2 唯一索引允许多个 NULL）。
 */
public class V156__MeetingBookingIdempotencyKey extends BaseJavaMigration {

    private static final String TABLE = "meeting_room_booking";
    private static final String COLUMN = "idempotency_key";
    private static final String INDEX = "uk_meeting_booking_applicant_idempotency";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, TABLE, COLUMN)) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TABLE + " ADD COLUMN " + COLUMN
                    + " VARCHAR(64) DEFAULT NULL");
        }
        if (!MigrationSchemaSupport.hasIndex(connection, TABLE, INDEX)) {
            MigrationSchemaSupport.execute(connection, "CREATE UNIQUE INDEX " + INDEX + " ON " + TABLE
                    + " (applicant_user_id, " + COLUMN + ")");
        }
    }
}
