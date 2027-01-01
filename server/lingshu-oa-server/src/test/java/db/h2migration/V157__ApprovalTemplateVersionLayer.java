package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 审批模板版本层（#566，ADR 0093/0094）：新增模板层 {@code oa_process_template_def}
 * （基本信息、用途、启停、当前生效版本），并给既有 {@code oa_process_template} 增加
 * {@code template_id} / {@code version_no} / {@code process_source} / {@code design_definition}。
 *
 * <p>每条旧记录独立归入一个模板的首个版本（version_no = 1，来源 UPLOAD），保留原 ID、
 * 发布状态、审批人规则与冻结发布产物，不按同名合并；用途只在有 {@code oa_business_template}
 * 映射证据时确认为 BUSINESS，其余记为 UNKNOWN 待核实（不猜测、不默认开放通用发起）。
 * 已发布记录挂为模板的当前生效版本；不改发布记录、审批人规则与在途审批的绑定。
 *
 * <p>幂等/可重启：建表用 IF NOT EXISTS，列与索引按元数据探测，回填只处理 template_id IS NULL
 * 的行；重放不会新增模板或覆盖已确认用途。
 */
public class V157__ApprovalTemplateVersionLayer extends BaseJavaMigration {

    private static final String TEMPLATE_TABLE = "oa_process_template";
    private static final String DEF_TABLE = "oa_process_template_def";
    private static final String VERSION_INDEX = "uk_process_template_template_version";
    private static final String UNPUBLISHED_INDEX = "uk_process_template_unpublished_slot";
    private static final String UNPUBLISHED_COLUMN = "unpublished_slot";

    private static final String CREATE_DEF_TABLE = """
            CREATE TABLE IF NOT EXISTS oa_process_template_def (
              id BIGINT NOT NULL AUTO_INCREMENT,
              name VARCHAR(50) DEFAULT NULL,
              icon_url VARCHAR(200) DEFAULT NULL,
              process_type_id BIGINT DEFAULT NULL,
              description VARCHAR(255) DEFAULT NULL,
              purpose VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN',
              business_type VARCHAR(64) DEFAULT NULL,
              enabled TINYINT NOT NULL DEFAULT 1,
              current_version_id BIGINT DEFAULT NULL,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        MigrationSchemaSupport.execute(connection, CREATE_DEF_TABLE);

        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "template_id")) {
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + TEMPLATE_TABLE + " ADD COLUMN template_id BIGINT DEFAULT NULL");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "version_no")) {
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + TEMPLATE_TABLE + " ADD COLUMN version_no INT NOT NULL DEFAULT 1");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "process_source")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TEMPLATE_TABLE
                    + " ADD COLUMN process_source VARCHAR(20) NOT NULL DEFAULT 'UPLOAD'");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "design_definition")) {
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + TEMPLATE_TABLE + " ADD COLUMN design_definition TEXT");
        }

        backfillLegacyTemplates(connection);

        if (!MigrationSchemaSupport.hasIndex(connection, TEMPLATE_TABLE, VERSION_INDEX)) {
            MigrationSchemaSupport.execute(connection, "CREATE UNIQUE INDEX " + VERSION_INDEX
                    + " ON " + TEMPLATE_TABLE + " (template_id, version_no)");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, UNPUBLISHED_COLUMN)) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TEMPLATE_TABLE
                    + " ADD COLUMN " + UNPUBLISHED_COLUMN + " BIGINT GENERATED ALWAYS AS "
                    + "(CASE WHEN status = 0 AND is_deleted = 0 THEN template_id ELSE NULL END)");
        }
        if (!MigrationSchemaSupport.hasIndex(connection, TEMPLATE_TABLE, UNPUBLISHED_INDEX)) {
            MigrationSchemaSupport.execute(connection, "CREATE UNIQUE INDEX " + UNPUBLISHED_INDEX
                    + " ON " + TEMPLATE_TABLE + " (" + UNPUBLISHED_COLUMN + ")");
        }
    }

    private void backfillLegacyTemplates(Connection connection) throws SQLException {
        java.util.List<LegacyTemplate> legacy = new java.util.ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT id, name, icon_url, process_type_id, description, status, is_deleted, "
                        + "create_time, update_time "
                        + "FROM " + TEMPLATE_TABLE + " WHERE template_id IS NULL ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                legacy.add(new LegacyTemplate(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("icon_url"),
                        rs.getObject("process_type_id") == null ? null : rs.getLong("process_type_id"),
                        rs.getString("description"),
                        rs.getObject("status") == null ? 0 : rs.getInt("status"),
                        rs.getObject("is_deleted") == null ? 0 : rs.getInt("is_deleted"),
                        rs.getTimestamp("create_time"),
                        rs.getTimestamp("update_time")));
            }
        }
        for (LegacyTemplate template : legacy) {
            String businessType = findBusinessType(connection, template.id());
            String purpose = businessType != null ? "BUSINESS" : "UNKNOWN";
            long defId = insertTemplateDef(connection, template, purpose, businessType);
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE " + TEMPLATE_TABLE + " SET template_id = ?, version_no = 1, "
                            + "process_source = 'UPLOAD' WHERE id = ? AND template_id IS NULL")) {
                ps.setLong(1, defId);
                ps.setLong(2, template.id());
                ps.executeUpdate();
            }
            if (template.deleted() == 0 && template.status() == 1) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE " + DEF_TABLE + " SET current_version_id = ? WHERE id = ?")) {
                    ps.setLong(1, template.id());
                    ps.setLong(2, defId);
                    ps.executeUpdate();
                }
            }
        }
    }

    private record LegacyTemplate(long id, String name, String iconUrl, Long processTypeId,
                                  String description, int status, int deleted,
                                  java.sql.Timestamp createTime, java.sql.Timestamp updateTime) {
    }

    private String findBusinessType(Connection connection, long templateId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT business_type FROM oa_business_template WHERE process_template_id = ? "
                        + "AND is_deleted = 0 ORDER BY business_type LIMIT 1")) {
            ps.setLong(1, templateId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException missingMappingTable) {
            // 业务映射表是 V138 引入的；极旧库若尚未建表时按无映射处理（用途待核实）。
            return null;
        }
    }

    private long insertTemplateDef(
            Connection connection, LegacyTemplate legacy, String purpose, String businessType)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + DEF_TABLE + " (name, icon_url, process_type_id, description, purpose, "
                        + "business_type, enabled, current_version_id, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 1, NULL, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, legacy.name());
            ps.setString(2, legacy.iconUrl());
            if (legacy.processTypeId() == null) ps.setObject(3, null);
            else ps.setLong(3, legacy.processTypeId());
            ps.setString(4, legacy.description());
            ps.setString(5, purpose);
            ps.setString(6, businessType);
            ps.setTimestamp(7, legacy.createTime());
            ps.setTimestamp(8, legacy.updateTime());
            ps.setInt(9, legacy.deleted());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("无法取得新模板 id: legacy template " + legacy.id());
                }
                return keys.getLong(1);
            }
        }
    }
}
