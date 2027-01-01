package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;

/**
 * 数据库迁移收口（#489）：
 * <ol>
 *   <li>补齐关键查询索引（审批记录 {@code process_id} 前缀、审计 {@code dept_id/user_id + create_time}、
 *       角色/岗位关联）；</li>
 *   <li>清理左前缀被覆盖的冗余索引（先建新复合索引再删旧单列索引）；</li>
 *   <li>加签名单列宽（{@code oa_process.description}、{@code oa_process_record.target_user_name}）
 *       拓宽至 2000，容纳 50 人加签姓名拼接；</li>
 *   <li>{@code oa_process_approver_rule} 必填列（{@code process_template_id}、
 *       {@code task_definition_key}、{@code source_type}）收紧为 {@code NOT NULL} 并保证
 *       {@code uk_approver_rule_node} 可靠；</li>
 *   <li>补齐 V2 / V3 / V110 / V135 / V138 / V149 表公共时间列 {@code DEFAULT CURRENT_TIMESTAMP}。</li>
 * </ol>
 */
public class V152__SchemaIndexesConstraintsAndDefaults extends BaseJavaMigration {

    private static final int ADD_SIGN_TEXT_WIDTH = 2000;

    private record IndexSpec(String name, String table, String columns) {
    }

    private record IndexDrop(String table, String name) {
    }

    private record ColumnDefaultSpec(String table, String column, boolean timestampType) {
    }

    private static final List<IndexSpec> NEW_INDEXES = List.of(
            new IndexSpec("idx_oa_process_record_process", "oa_process_record",
                    "process_id, action_type, create_time"),
            new IndexSpec("idx_sys_oper_log_dept_id_create_time", "sys_oper_log",
                    "dept_id, create_time"),
            new IndexSpec("idx_sys_login_log_user_id_create_time", "sys_login_log",
                    "user_id, create_time"),
            new IndexSpec("idx_sys_login_log_dept_id_create_time", "sys_login_log",
                    "dept_id, create_time"),
            new IndexSpec("idx_sys_role_menu_role", "sys_role_menu", "role_id, is_deleted"),
            new IndexSpec("idx_sys_role_menu_menu", "sys_role_menu", "menu_id, is_deleted"),
            new IndexSpec("idx_sys_user_role_user", "sys_user_role", "user_id, is_deleted"),
            new IndexSpec("idx_sys_user_role_role", "sys_user_role", "role_id, is_deleted"),
            new IndexSpec("idx_sys_user_post_user", "sys_user_post", "user_id, is_deleted"),
            new IndexSpec("idx_sys_user_post_post", "sys_user_post", "post_id, is_deleted"),
            new IndexSpec("idx_sys_role_dept_role", "sys_role_dept", "role_id, is_deleted")
    );

    private static final List<IndexDrop> REDUNDANT_INDEXES = List.of(
            new IndexDrop("oa_notice_image", "idx_oa_notice_image_notice"),
            new IndexDrop("kb_image", "idx_kb_image_doc"),
            new IndexDrop("sys_oper_log", "idx_sys_oper_log_dept_id"),
            new IndexDrop("sys_login_log", "idx_sys_login_log_user_id"),
            new IndexDrop("sys_login_log", "idx_sys_login_log_dept_id")
    );

    private static final List<ColumnDefaultSpec> TIME_DEFAULTS = List.of(
            // V2
            new ColumnDefaultSpec("oa_attachment", "update_time", false),
            // V3
            new ColumnDefaultSpec("oa_process_cc_rule", "update_time", true),
            new ColumnDefaultSpec("oa_process_cc", "update_time", true),
            // V110
            new ColumnDefaultSpec("sys_dept", "create_time", false),
            new ColumnDefaultSpec("sys_dept", "update_time", false),
            new ColumnDefaultSpec("sys_post", "create_time", false),
            new ColumnDefaultSpec("sys_post", "update_time", false),
            new ColumnDefaultSpec("sys_user_post", "create_time", false),
            new ColumnDefaultSpec("sys_user_post", "update_time", false),
            new ColumnDefaultSpec("sys_role_dept", "create_time", false),
            new ColumnDefaultSpec("sys_role_dept", "update_time", false),
            // V135
            new ColumnDefaultSpec("oa_process_approver_rule", "create_time", false),
            new ColumnDefaultSpec("oa_process_approver_rule", "update_time", false),
            // V138
            new ColumnDefaultSpec("oa_business_template", "create_time", false),
            new ColumnDefaultSpec("oa_business_template", "update_time", false),
            // V149
            new ColumnDefaultSpec("kb_space", "create_time", false),
            new ColumnDefaultSpec("kb_space", "update_time", false),
            new ColumnDefaultSpec("kb_space_member", "create_time", false),
            new ColumnDefaultSpec("kb_space_member", "update_time", false),
            new ColumnDefaultSpec("kb_doc", "create_time", false),
            new ColumnDefaultSpec("kb_doc", "update_time", false),
            new ColumnDefaultSpec("kb_doc_member", "create_time", false),
            new ColumnDefaultSpec("kb_doc_member", "update_time", false),
            new ColumnDefaultSpec("kb_image", "create_time", false),
            new ColumnDefaultSpec("kb_image", "update_time", false)
    );

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean mysql = isMySql(connection);

        widenVarcharIfNarrower(connection, mysql, "oa_process", "description", ADD_SIGN_TEXT_WIDTH);
        widenVarcharIfNarrower(connection, mysql, "oa_process_record", "target_user_name", ADD_SIGN_TEXT_WIDTH);

        hardenApproverRuleTable(connection, mysql);

        for (IndexSpec index : NEW_INDEXES) {
            if (!hasIndex(connection, index.table(), index.name())) {
                execute(connection, "CREATE INDEX " + index.name()
                        + " ON " + index.table() + " (" + index.columns() + ")");
            }
        }
        for (IndexDrop drop : REDUNDANT_INDEXES) {
            if (hasIndex(connection, drop.table(), drop.name())) {
                if (mysql) {
                    execute(connection, "DROP INDEX " + drop.name() + " ON " + drop.table());
                } else {
                    execute(connection, "DROP INDEX " + drop.name());
                }
            }
        }

        for (ColumnDefaultSpec spec : TIME_DEFAULTS) {
            if (mysql && spec.timestampType()) {
                execute(connection, "ALTER TABLE " + spec.table()
                        + " MODIFY COLUMN " + spec.column() + " TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP");
            } else {
                execute(connection, "ALTER TABLE " + spec.table()
                        + " ALTER COLUMN " + spec.column() + " SET DEFAULT (CURRENT_TIMESTAMP)");
            }
        }
    }

    private void widenVarcharIfNarrower(
            Connection connection, boolean mysql, String table, String column, int minLength)
            throws SQLException {
        long currentSize = columnMaxLength(connection, table, column);
        if (currentSize >= minLength) {
            return;
        }
        if (mysql) {
            execute(connection, "ALTER TABLE " + table + " MODIFY COLUMN " + column
                    + " VARCHAR(" + minLength + ") DEFAULT NULL");
        } else {
            execute(connection, "ALTER TABLE " + table + " ALTER COLUMN " + column
                    + " VARCHAR(" + minLength + ")");
        }
    }

    private void hardenApproverRuleTable(Connection connection, boolean mysql) throws SQLException {
        boolean needTemplateId = isColumnNullable(connection, "oa_process_approver_rule", "process_template_id");
        boolean needTaskKey = isColumnNullable(connection, "oa_process_approver_rule", "task_definition_key");
        boolean needSourceType = isColumnNullable(connection, "oa_process_approver_rule", "source_type");

        if (needTemplateId || needTaskKey || needSourceType) {
            execute(connection, """
                    DELETE FROM oa_process_approver_rule
                    WHERE process_template_id IS NULL
                       OR task_definition_key IS NULL
                       OR source_type IS NULL
                    """);
        }
        if (needTemplateId) {
            executeNotNull(connection, mysql, "oa_process_approver_rule", "process_template_id", "BIGINT");
        }
        if (needTaskKey) {
            executeNotNull(connection, mysql, "oa_process_approver_rule", "task_definition_key", "VARCHAR(100)");
        }
        if (needSourceType) {
            executeNotNull(connection, mysql, "oa_process_approver_rule", "source_type", "VARCHAR(20)");
        }
        if (!hasIndex(connection, "oa_process_approver_rule", "uk_approver_rule_node")) {
            execute(connection, "CREATE UNIQUE INDEX uk_approver_rule_node "
                    + "ON oa_process_approver_rule (process_template_id, task_definition_key)");
        }
    }

    private void executeNotNull(
            Connection connection, boolean mysql, String table, String column, String sqlType)
            throws SQLException {
        if (mysql) {
            execute(connection, "ALTER TABLE " + table + " MODIFY COLUMN " + column + " " + sqlType + " NOT NULL");
        } else {
            execute(connection, "ALTER TABLE " + table + " ALTER COLUMN " + column + " SET NOT NULL");
        }
    }

    private long columnMaxLength(Connection connection, String table, String column) throws SQLException {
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

    private boolean isColumnNullable(Connection connection, String table, String column) throws SQLException {
        String schema = schemaOrCatalog(connection);
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT IS_NULLABLE
                FROM INFORMATION_SCHEMA.COLUMNS
                WHERE LOWER(TABLE_NAME) = LOWER(?)
                  AND LOWER(COLUMN_NAME) = LOWER(?)
                  AND LOWER(TABLE_SCHEMA) = LOWER(?)
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && "YES".equalsIgnoreCase(rs.getString(1));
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

    private static boolean isMySql(Connection connection) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName();
        return product != null && product.toLowerCase(Locale.ROOT).contains("mysql");
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
