package db.h2migration;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Java 迁移共享脚手架（#505）：元数据存在性探测与 DDL 执行收在这里，状态按连接现查现用。
 *
 * <p>类名不以 {@code V} 开头且不实现 {@code JavaMigration}/{@code BaseJavaMigration}，
 * 不会被 Flyway 识别为迁移脚本；只供 {@code db.h2migration} 下的 V* 迁移复用。
 */
final class MigrationSchemaSupport {

    private MigrationSchemaSupport() {
    }

    static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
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

    static boolean hasIndex(Connection connection, String table, String indexName) throws SQLException {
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

    static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String resolveTableName(DatabaseMetaData metaData, String catalog, String target)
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
}
