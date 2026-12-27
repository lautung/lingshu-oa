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
 * 会议室存活名称唯一（#510，中 60）：新增生成列 {@code active_name}（存活行取 name，
 * 软删行为 NULL）并建唯一索引 {@code uk_meeting_room_active_name}，让并发创建/改名由
 * 数据库唯一约束兜底，同时允许历史软删行保留原名、同名会议室可重新创建。
 *
 * <p>软删切换 {@code is_deleted = 1} 时生成列自动变 NULL，名称随之释放；不用把已删行改名。
 * H2 与 MySQL 8.4 均支持生成列与唯一索引。
 */
public class V155__MeetingRoomActiveNameUnique extends BaseJavaMigration {

    private static final String TABLE = "meeting_room";
    private static final String COLUMN = "active_name";
    private static final String INDEX = "uk_meeting_room_active_name";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!hasColumn(connection, TABLE, COLUMN)) {
            execute(connection, "ALTER TABLE " + TABLE + " ADD COLUMN " + COLUMN
                    + " VARCHAR(60) GENERATED ALWAYS AS "
                    + "(CASE WHEN is_deleted = 0 THEN name ELSE NULL END)");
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
