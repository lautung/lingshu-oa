package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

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
        if (!hasColumn(connection, TABLE, COLUMN)) {
            execute(connection, "ALTER TABLE " + TABLE + " ADD COLUMN " + COLUMN
                    + " VARCHAR(64) DEFAULT NULL");
        }
        if (!hasIndex(connection, TABLE, INDEX)) {
            execute(connection, "CREATE UNIQUE INDEX " + INDEX + " ON " + TABLE
                    + " (applicant_user_id, " + COLUMN + ")");
        }
    }

    private boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        String schema = schemaOrCatalog(connection);
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT COUNT(*)
                FROM INFORMATION_SCHEMA.COLUMNS
                WHERE LOWER(TABLE_NAME) = LOWER(?)
                  AND LOWER(COLUMN_NAME) = LOWER(?)
                  AND LOWER(TABLE_SCHEMA) = LOWER(?)
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0;
            }
        }
    }

    private boolean hasIndex(Connection connection, String table, String indexName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String resolvedTable = resolveTableName(metaData, connection.getCatalog(), table);
        if (resolvedTable == null) {
            return false;
        }
        try (ResultSet indexes = metaData.getIndexInfo(
                connection.getCatalog(), null, resolvedTable, false, false)) {
            while (indexes.next()) {
                String name = indexes.getString("INDEX_NAME");
                if (name != null && name.equalsIgnoreCase(indexName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private String resolveTableName(DatabaseMetaData metaData, String catalog, String target)
            throws SQLException {
        try (ResultSet tables = metaData.getTables(catalog, null, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                String name = tables.getString("TABLE_NAME");
                if (name != null && name.equalsIgnoreCase(target)) {
                    return name;
                }
            }
        }
        return null;
    }

    private static String schemaOrCatalog(Connection connection) throws SQLException {
        String schema = connection.getSchema();
        return schema != null ? schema : connection.getCatalog();
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
