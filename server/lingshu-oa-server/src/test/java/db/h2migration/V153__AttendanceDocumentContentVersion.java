package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * 考勤请假/加班单据内容版本列（#491）：为 {@code attendance_leave} 与
 * {@code attendance_overtime} 新增 {@code content_version INT NOT NULL DEFAULT 0}，
 * 每次草稿修改递增、提交状态 CAS 校验内容版本，保证提交快照与事务内版本一致。
 */
public class V153__AttendanceDocumentContentVersion extends BaseJavaMigration {

    private static final List<String> TABLES = List.of("attendance_leave", "attendance_overtime");
    private static final String COLUMN = "content_version";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        for (String table : TABLES) {
            if (!hasColumn(connection, table, COLUMN)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("ALTER TABLE " + table + " ADD COLUMN " + COLUMN
                            + " INT NOT NULL DEFAULT 0");
                }
            }
        }
    }

    private boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet columns = metaData.getColumns(connection.getCatalog(), null, null, null)) {
            while (columns.next()) {
                if (table.equalsIgnoreCase(columns.getString("TABLE_NAME"))
                        && column.equalsIgnoreCase(columns.getString("COLUMN_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }
}
