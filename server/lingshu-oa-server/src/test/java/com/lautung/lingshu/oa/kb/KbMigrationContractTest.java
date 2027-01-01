package com.lautung.lingshu.oa.kb;

import db.h2migration.V149__KbSchemaAndMenu;
import db.h2migration.V152__SchemaIndexesConstraintsAndDefaults;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static com.lautung.lingshu.oa.auth.LoginAuthContractTest.InMemoryRedisConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #391 的迁移合同：V149 在 H2 上跑真迁移建出五张知识库表与全部索引、知识库管理菜单
 * （/business/kb 目录、/business/kb/spaces 页面与四按钮）与 super_admin 补授；迁移重复执行幂等
 * （菜单与授予都不增行）。
 *
 * <p>{@code kb_space_member}、{@code kb_doc_member} 与 {@code kb_image} 采用物理删除，刻意不设
 * {@code is_deleted}（ADR 0081）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_migration;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@ActiveProfiles("test")
@Import(InMemoryRedisConfig.class)
class KbMigrationContractTest {

    private static final List<String> SOFT_DELETE_TABLES = List.of("kb_space", "kb_doc");

    private static final List<String> HARD_DELETE_TABLES = List.of(
            "kb_space_member", "kb_doc_member", "kb_image", "kb_chunk", "kb_index_outbox");

    private static final List<String> ALL_TABLES = List.of(
            "kb_space", "kb_space_member", "kb_doc", "kb_doc_member", "kb_image", "kb_doc_version",
            "kb_chunk", "kb_index_outbox");

    private static final List<String> UNIQUE_INDEXES = List.of(
            "uk_kb_space_member", "uk_kb_doc_member", "uk_kb_doc_version_doc",
            "uk_kb_chunk_doc_version_chunk");

    private static final List<String> ORDINARY_INDEXES = List.of(
            "idx_kb_space_status_sort",
            "idx_kb_space_owner",
            "idx_kb_space_member_target",
            "idx_kb_doc_space_parent",
            "idx_kb_doc_space_type_status",
            "idx_kb_doc_creator",
            "idx_kb_doc_member_target",
            "idx_kb_image_orphan",
            "idx_kb_image_uploader",
            "idx_kb_chunk_doc",
            "idx_kb_index_outbox_due");

    private static final List<String> KB_BUTTONS = List.of(
            "kb:space:add", "kb:space:edit", "kb:space:archive", "kb:space:remove", "kb:reindex");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void v149BuildsFiveTablesIndexesAndKbMenusIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '149' AND success = TRUE"));
        // #640 T08（D5）：增量 schema 走无版本号的 repeatable 迁移，不往 h2migration 添加版本。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE script = 'R__kb_640_schema.sql' AND success = TRUE"));

        for (String table : ALL_TABLES) {
            assertTrue(tableExists(table), "缺表: " + table);
        }
        for (String table : SOFT_DELETE_TABLES) {
            assertEquals(1L, columnCount(table, "is_deleted"), table + " 缺 is_deleted");
        }
        for (String table : HARD_DELETE_TABLES) {
            assertEquals(0L, columnCount(table, "is_deleted"),
                    table + " 采用物理删除，不应有 is_deleted");
        }
        // 版本快照不可变（ADR 0110）：不软删、不更新，删文档后行保留但随文档不可见。
        assertEquals(0L, columnCount("kb_doc_version", "is_deleted"), "版本快照不设 is_deleted");
        assertEquals(0L, columnCount("kb_doc_version", "update_time"), "版本快照不可更新，不设 update_time");

        // 关键语义列存在性
        assertEquals(1L, columnCount("kb_space", "visibility"));
        assertEquals(1L, columnCount("kb_space", "owner_id"));
        assertEquals(1L, columnCount("kb_space_member", "target_type"));
        assertEquals(1L, columnCount("kb_space_member", "role"));
        assertEquals(1L, columnCount("kb_doc", "ancestors"));
        assertEquals(1L, columnCount("kb_doc", "node_type"));
        assertEquals(1L, columnCount("kb_doc", "content"));
        assertEquals(1L, columnCount("kb_doc", "publish_time"));
        assertEquals(1L, columnCount("kb_doc", "current_version"), "kb_doc 缺 current_version（#648）");
        assertEquals(1L, columnCount("kb_doc", "revision"), "kb_doc 缺 revision（#648）");
        for (String column : List.of("doc_id", "version_no", "title", "content", "image_ids",
                "attachment_ids", "content_digest", "editor_id", "publish_time", "change_note", "create_time")) {
            assertEquals(1L, columnCount("kb_doc_version", column), "kb_doc_version 缺列: " + column);
        }
        assertEquals(1L, columnCount("kb_doc_member", "target_type"));
        assertEquals(1L, columnCount("kb_doc_member", "role"));
        assertEquals(1L, columnCount("kb_image", "object_key"));
        assertEquals(1L, columnCount("kb_image", "uploader_id"));
        for (String column : List.of("doc_id", "version_no", "chunk_no", "title_text", "body_text",
                "content", "token_count", "create_time")) {
            assertEquals(1L, columnCount("kb_chunk", column), "kb_chunk 缺列: " + column);
        }
        for (String column : List.of("doc_id", "version_no", "chunk_no", "digest", "event_type",
                "status", "attempts", "next_attempt_time", "locked_at", "last_error",
                "create_time", "update_time")) {
            assertEquals(1L, columnCount("kb_index_outbox", column), "kb_index_outbox 缺列: " + column);
        }

        for (String index : UNIQUE_INDEXES) {
            assertTrue(indexExists(index), "缺唯一索引: " + index);
        }
        for (String index : ORDINARY_INDEXES) {
            assertTrue(indexExists(index), "缺索引: " + index);
        }
        assertFalse(indexExists("idx_kb_image_doc"), "冗余索引 idx_kb_image_doc 应已被 V152 清理");

        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                + "WHERE c.path='/business/kb' AND c.type=0 AND c.is_deleted=0 "
                + "AND d.path='/business' AND d.type=0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                + "WHERE c.path='/business/kb/spaces' AND c.type=1 AND c.is_deleted=0 "
                + "AND d.path='/business/kb' AND d.type=0"));
        for (String button : KB_BUTTONS) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b WHERE b.perms='" + button
                    + "' AND b.type=2 AND b.is_deleted=0"), "缺按钮点: " + button);
        }
        assertEquals(5, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id=b.parent_id "
                + "WHERE b.type=2 AND p.path='/business/kb/spaces' "
                + "AND b.perms IN ('kb:space:add','kb:space:edit','kb:space:archive','kb:space:remove',"
                + "'kb:reindex')"));

        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=0 AND m.path='/business/kb'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=1 AND m.path='/business/kb/spaces'"));
        assertEquals(5, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=2 AND m.perms IN ('kb:space:add','kb:space:edit',"
                + "'kb:space:archive','kb:space:remove','kb:reindex')"));

        replayMigrationIsIdempotent();
    }

    private void replayMigrationIsIdempotent() throws Exception {
        long menus = count("SELECT COUNT(*) FROM sys_menu");
        long grants = count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0");
        long indexes = count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_kb_%' OR index_name LIKE 'idx_kb_%'");
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V149__KbSchemaAndMenu().migrate(context);
            new V149__KbSchemaAndMenu().migrate(context);
            // 历史迁移 V149 仍包含 idx_kb_image_doc，重放后须经 V152 统一收口冗余索引。
            new V152__SchemaIndexesConstraintsAndDefaults().migrate(context);
        }
        assertEquals(menus, count("SELECT COUNT(*) FROM sys_menu"));
        assertEquals(grants, count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0"));
        assertEquals(indexes, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_kb_%' OR index_name LIKE 'idx_kb_%'"));
        assertFalse(indexExists("idx_kb_image_doc"));
    }

    private boolean tableExists(String table) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             ResultSet tables = connection.getMetaData().getTables(
                     connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            while (tables.next()) {
                if (table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean indexExists(String indexName) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            for (String table : ALL_TABLES) {
                try (ResultSet indexes = connection.getMetaData().getIndexInfo(
                        connection.getCatalog(), null, table, false, false)) {
                    while (indexes.next()) {
                        if (indexName.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private long columnCount(String table, String column) {
        return count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE TABLE_NAME = '" + table + "' AND COLUMN_NAME = '" + column + "'");
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }
}
