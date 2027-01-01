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
 * 字典父子表外键约束（#483）：为 {@code sys_dict_data.dict_type -> sys_dict_type.dict_type}
 * 补齐外键，防止并发或直连写入产生孤儿字典数据。
 *
 * <p>级联策略采用 {@code ON UPDATE CASCADE ON DELETE RESTRICT}：服务层在
 * {@code removeType} / 空类型 {@code updateType} 时会将 {@code sys_dict_type.dict_type}
 * 改名为 {@code __deleted__<id>} 或新编码，历史已软删的 {@code sys_dict_data} 行仍保留
 * 原 {@code dict_type}，级联更新可同步迁移这些软删行而不阻断删除空类型，同时禁止无父行
 * 插入/改名与物理删父行。
 *
 * <p>V130 在 {@code sys_dict_type(dict_type)} 上建的是 {@code UNIQUE INDEX}：MySQL 将其
 * 视为可被外键引用的 {@code UNIQUE} 约束，而 H2 2.x 要求显式 {@code UNIQUE} 约束；
 * 仅在库里尚未存在对应 {@code UNIQUE} 约束时补一条约束，避免 MySQL 产生冗余索引。
 */
public class V151__SysDictForeignKey extends BaseJavaMigration {

    private static final String TABLE_TYPE = "sys_dict_type";
    private static final String TABLE_DATA = "sys_dict_data";
    private static final String TYPE_UNIQUE_CONSTRAINT = "uq_sys_dict_type_code";
    private static final String FK_NAME = "fk_sys_dict_data_type";

    private static final String CLEAN_SOFT_DELETED_ORPHANS = """
            DELETE FROM sys_dict_data
            WHERE is_deleted = 1
              AND NOT EXISTS (
                SELECT 1 FROM sys_dict_type t WHERE t.dict_type = sys_dict_data.dict_type
              )
            """;

    private static final String ADD_TYPE_UNIQUE_CONSTRAINT =
            "ALTER TABLE sys_dict_type ADD CONSTRAINT " + TYPE_UNIQUE_CONSTRAINT
                    + " UNIQUE (dict_type)";

    private static final String ADD_FK = """
            ALTER TABLE sys_dict_data
            ADD CONSTRAINT fk_sys_dict_data_type
            FOREIGN KEY (dict_type) REFERENCES sys_dict_type (dict_type)
            ON UPDATE CASCADE ON DELETE RESTRICT
            """;

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (hasForeignKey(connection, TABLE_DATA, FK_NAME)) {
            return;
        }
        if (!hasUniqueConstraintOnDictType(connection)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute(ADD_TYPE_UNIQUE_CONSTRAINT);
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(CLEAN_SOFT_DELETED_ORPHANS);
            statement.execute(ADD_FK);
        }
    }

    private boolean hasUniqueConstraintOnDictType(Connection connection) throws SQLException {
        String catalog = connection.getCatalog();
        // MySQL 将库名放在 TABLE_SCHEMA 且 schema 为 null；H2 使用 schema 'PUBLIC'。
        String schema = connection.getSchema();
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT COUNT(*)
                FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
                JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu
                  ON tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME
                 AND tc.TABLE_NAME = kcu.TABLE_NAME
                 AND tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA
                WHERE tc.CONSTRAINT_TYPE = 'UNIQUE'
                  AND LOWER(tc.TABLE_NAME) = ?
                  AND LOWER(kcu.COLUMN_NAME) = 'dict_type'
                  AND LOWER(tc.TABLE_SCHEMA) = LOWER(?)
                """)) {
            ps.setString(1, TABLE_TYPE);
            ps.setString(2, schema != null ? schema : catalog);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    private boolean hasForeignKey(Connection connection, String table, String fkName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String resolvedTable = resolveTableName(metaData, connection.getCatalog(), table);
        if (resolvedTable == null) {
            return false;
        }
        try (ResultSet keys = metaData.getImportedKeys(connection.getCatalog(), null, resolvedTable)) {
            while (keys.next()) {
                String name = keys.getString("FK_NAME");
                if (name != null && name.equalsIgnoreCase(fkName)) {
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
}
