package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 假期类型加班入账目标唯一槽位（#493）：
 * 新增可空列 {@code overtime_credit_slot}（仅在 {@code is_deleted = 0 AND overtime_credit = 1} 时为 1，
 * 其余为 {@code NULL}）并建立唯一索引 {@code uk_attendance_leave_type_overtime_credit_slot}，
 * 在 H2 与 MySQL 8.4 上统一以数据库约束兜住并发唯一性。
 */
public class V154__AttendanceLeaveTypeOvertimeCreditSlot extends BaseJavaMigration {

    private static final String TABLE = "attendance_leave_type";
    private static final String COLUMN = "overtime_credit_slot";
    private static final String INDEX = "uk_attendance_leave_type_overtime_credit_slot";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!hasColumn(connection, TABLE, COLUMN)) {
            execute(connection, "ALTER TABLE " + TABLE + " ADD COLUMN " + COLUMN + " TINYINT DEFAULT NULL");
            execute(connection, "UPDATE " + TABLE
                    + " SET " + COLUMN + " = CASE WHEN is_deleted = 0 AND overtime_credit = 1 THEN 1 ELSE NULL END");
        }
        if (!hasIndex(connection, TABLE, INDEX)) {
            execute(connection, "CREATE UNIQUE INDEX " + INDEX + " ON " + TABLE + " (" + COLUMN + ")");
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
