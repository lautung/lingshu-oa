package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 文档知识库底座（#391，ADR 0081）：五张表 + 索引 + 知识库管理菜单（/business/kb 目录/一页/四按钮）。
 *
 * <p>建表用 {@code CREATE TABLE IF NOT EXISTS} 保证幂等；MySQL 8 不支持 {@code CREATE INDEX IF NOT EXISTS}，
 * 索引先查元数据再建（与 V139/V143/V145/V147 同一纪律）。
 *
 * <p>{@code kb_space_member}、{@code kb_doc_member} 与 {@code kb_image} 采用物理删除而不设 {@code is_deleted}。
 * 无外键，跨表一致性由服务层保证。菜单与按钮行放 {@code db/seed/kb_menu_v149.sql}，全部由 {@code NOT EXISTS} 守住。
 */
public class V149__KbSchemaAndMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/kb_menu_v149.sql";

    private static final String SPACE_TABLE = """
            CREATE TABLE IF NOT EXISTS kb_space (
              id BIGINT NOT NULL AUTO_INCREMENT,
              name VARCHAR(100) NOT NULL,
              description VARCHAR(500) DEFAULT NULL,
              visibility VARCHAR(20) NOT NULL,
              owner_id BIGINT NOT NULL,
              status TINYINT NOT NULL DEFAULT 1,
              sort_no INT NOT NULL DEFAULT 0,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 纯关系表（物理删除）：无 is_deleted。 */
    private static final String SPACE_MEMBER_TABLE = """
            CREATE TABLE IF NOT EXISTS kb_space_member (
              id BIGINT NOT NULL AUTO_INCREMENT,
              space_id BIGINT NOT NULL,
              target_type VARCHAR(16) NOT NULL,
              target_id BIGINT NOT NULL,
              role VARCHAR(16) NOT NULL,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              PRIMARY KEY (id)
            )
            """;

    private static final String DOC_TABLE = """
            CREATE TABLE IF NOT EXISTS kb_doc (
              id BIGINT NOT NULL AUTO_INCREMENT,
              space_id BIGINT NOT NULL,
              parent_id BIGINT NOT NULL DEFAULT 0,
              ancestors VARCHAR(500) NOT NULL,
              node_type VARCHAR(16) NOT NULL,
              title VARCHAR(100) NOT NULL,
              content MEDIUMTEXT DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 1,
              sort_no INT NOT NULL DEFAULT 0,
              created_by BIGINT NOT NULL,
              updated_by BIGINT NOT NULL,
              publish_time DATETIME DEFAULT NULL,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 纯关系表（物理删除）：无 is_deleted。 */
    private static final String DOC_MEMBER_TABLE = """
            CREATE TABLE IF NOT EXISTS kb_doc_member (
              id BIGINT NOT NULL AUTO_INCREMENT,
              doc_id BIGINT NOT NULL,
              target_type VARCHAR(16) NOT NULL,
              target_id BIGINT NOT NULL,
              role VARCHAR(16) NOT NULL,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              PRIMARY KEY (id)
            )
            """;

    /** 正文内嵌图片表（物理删除）：无 is_deleted。 */
    private static final String IMAGE_TABLE = """
            CREATE TABLE IF NOT EXISTS kb_image (
              id BIGINT NOT NULL AUTO_INCREMENT,
              doc_id BIGINT DEFAULT NULL,
              uploader_id BIGINT NOT NULL,
              object_key VARCHAR(255) NOT NULL,
              content_type VARCHAR(100) NOT NULL,
              size BIGINT NOT NULL,
              create_time DATETIME DEFAULT NULL,
              update_time DATETIME DEFAULT NULL,
              PRIMARY KEY (id)
            )
            """;

    private static final String[][] INDEXES = {
            {"idx_kb_space_status_sort",
                    "CREATE INDEX idx_kb_space_status_sort ON kb_space (is_deleted, status, sort_no, id)"},
            {"idx_kb_space_owner",
                    "CREATE INDEX idx_kb_space_owner ON kb_space (owner_id, is_deleted)"},
            {"uk_kb_space_member",
                    "CREATE UNIQUE INDEX uk_kb_space_member ON kb_space_member (space_id, target_type, target_id)"},
            {"idx_kb_space_member_target",
                    "CREATE INDEX idx_kb_space_member_target ON kb_space_member (target_type, target_id)"},
            {"idx_kb_doc_space_parent",
                    "CREATE INDEX idx_kb_doc_space_parent ON kb_doc (space_id, parent_id, is_deleted, sort_no, id)"},
            {"idx_kb_doc_space_type_status",
                    "CREATE INDEX idx_kb_doc_space_type_status ON kb_doc (space_id, node_type, status, is_deleted)"},
            {"idx_kb_doc_creator",
                    "CREATE INDEX idx_kb_doc_creator ON kb_doc (created_by, status, is_deleted)"},
            {"uk_kb_doc_member",
                    "CREATE UNIQUE INDEX uk_kb_doc_member ON kb_doc_member (doc_id, target_type, target_id)"},
            {"idx_kb_doc_member_target",
                    "CREATE INDEX idx_kb_doc_member_target ON kb_doc_member (target_type, target_id)"},
            {"idx_kb_image_doc",
                    "CREATE INDEX idx_kb_image_doc ON kb_image (doc_id)"},
            {"idx_kb_image_orphan",
                    "CREATE INDEX idx_kb_image_orphan ON kb_image (doc_id, update_time)"},
            {"idx_kb_image_uploader",
                    "CREATE INDEX idx_kb_image_uploader ON kb_image (uploader_id)"},
    };

    private static final String[] TABLES = {
            "kb_space", "kb_space_member", "kb_doc", "kb_doc_member", "kb_image"};

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute(SPACE_TABLE);
            statement.execute(SPACE_MEMBER_TABLE);
            statement.execute(DOC_TABLE);
            statement.execute(DOC_MEMBER_TABLE);
            statement.execute(IMAGE_TABLE);
        }
        for (String[] index : INDEXES) {
            if (!hasIndex(connection, index[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(index[1]);
                }
            }
        }
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED_RESOURCE));
    }

    private boolean hasIndex(Connection connection, String indexName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        for (String table : TABLES) {
            try (ResultSet indexes = metaData.getIndexInfo(
                    connection.getCatalog(), null, table, false, false)) {
                while (indexes.next()) {
                    String name = indexes.getString("INDEX_NAME");
                    if (name != null && name.equalsIgnoreCase(indexName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
