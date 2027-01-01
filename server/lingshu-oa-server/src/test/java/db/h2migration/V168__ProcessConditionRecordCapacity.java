package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * 审批条件判断记录字段值/求值结果列容量（review #587）：合法表单值里的大文本字段加上字段标题
 * 等元数据序列化后可能超过 {@code TEXT} 的 65,535 字节上限，把两列拓宽为 {@code MEDIUMTEXT}。
 * 幂等：按列存在性与容量探测，已执行过旧版 V163 的库按需拓宽；H2 合同库映射为 CLOB 时跳过。
 */
public class V168__ProcessConditionRecordCapacity extends BaseJavaMigration {

    private static final String TABLE = "oa_process_condition_record";
    private static final List<String> COLUMNS = List.of("field_values", "evaluations");
    private static final long MEDIUMTEXT_MAX_BYTES = 16_777_215L;

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!isMySql(connection)) {
            // H2 合同库等把 MEDIUMTEXT 映射为 CLOB，容量已足够且 ALTER 语法不同；无需改变。
            return;
        }
        for (String column : COLUMNS) {
            if (!MigrationSchemaSupport.hasColumn(connection, TABLE, column)) {
                continue;
            }
            if (columnMaxLength(connection, TABLE, column) >= MEDIUMTEXT_MAX_BYTES) {
                continue;
            }
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + TABLE + " MODIFY COLUMN " + column + " MEDIUMTEXT");
        }
    }

    private static long columnMaxLength(Connection connection, String table, String column)
            throws SQLException {
        String schema = schemaOrCatalog(connection);
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT CHARACTER_MAXIMUM_LENGTH
                FROM INFORMATION_SCHEMA.COLUMNS
                WHERE LOWER(TABLE_NAME) = LOWER(?)
                  AND LOWER(COLUMN_NAME) = LOWER(?)
                  AND LOWER(TABLE_SCHEMA) = LOWER(?)
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    private static boolean isMySql(Connection connection) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String product = metaData == null ? "" : metaData.getDatabaseProductName();
        if (product == null) {
            return false;
        }
        String normalized = product.toLowerCase();
        return normalized.contains("mysql") || normalized.contains("mariadb");
    }

    private static String schemaOrCatalog(Connection connection) throws SQLException {
        String schema = connection.getSchema();
        return schema != null ? schema : connection.getCatalog();
    }
}
