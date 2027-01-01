package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 审批条件字段快照列（#576，ADR 0094；review #587）：发起时冻结本次判断所需的字段及取值，
 * 后续业务数据或模板变更不改变这份快照。列宽用 {@code MEDIUMTEXT}，容纳表单值加上模板标签
 * 与系统字段后仍可能超过 {@code TEXT} 上限的合法快照。幂等：按列存在性与容量探测，
 * 已执行过旧版迁移的库按需拓宽。
 */
public class V167__ProcessConditionSnapshot extends BaseJavaMigration {

    private static final String PROCESS_TABLE = "oa_process";
    private static final String COLUMN = "condition_snapshot";
    private static final long MEDIUMTEXT_MAX_BYTES = 16_777_215L;

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, PROCESS_TABLE, COLUMN)) {
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + PROCESS_TABLE + " ADD COLUMN " + COLUMN + " MEDIUMTEXT");
            return;
        }
        if (!isMySql(connection)) {
            // H2 合同库等把 MEDIUMTEXT 映射为 CLOB，容量已足够且 ALTER 语法不同；无需改变。
            return;
        }
        if (columnMaxLength(connection, PROCESS_TABLE, COLUMN) >= MEDIUMTEXT_MAX_BYTES) {
            return;
        }
        MigrationSchemaSupport.execute(connection,
                "ALTER TABLE " + PROCESS_TABLE + " MODIFY COLUMN " + COLUMN + " MEDIUMTEXT");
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
