package com.lautung.lingshu.oa.expense;

import db.h2migration.V145__ExpenseSchemaAndMenu;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #383 的迁移合同：V145 在 H2 上跑真迁移建出三张报销表与全部索引、
 * {@code oa_attachment} 业务键两列与索引、报销菜单（/business/expense 目录/两页/付款按钮）
 * 与 super_admin 补授、{@code expense_type} 字典六项、{@code finance} 角色与其授予；
 * 迁移重复执行幂等（菜单、授予、字典、索引都不增行）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_expense_migration;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@ActiveProfiles("test")
@Import(InMemoryRedisConfig.class)
class ExpenseMigrationContractTest {

    private static final List<String> EXPENSE_TABLES = List.of(
            "expense_claim",
            "expense_claim_item",
            "expense_invoice");

    private static final List<String> EXPENSE_INDEXES = List.of(
            "idx_expense_claim_applicant_status",
            "idx_expense_claim_dept_status",
            "idx_expense_claim_status_submit",
            "idx_expense_item_claim",
            "idx_expense_item_invoice",
            "idx_expense_item_type_date",
            "idx_expense_invoice_claim");

    private static final List<String> EXPENSE_PAGES = List.of(
            "/business/expense/ledger",
            "/business/expense/stat");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void v145BuildsExpenseTablesAttachmentBusinessKeyMenusDictAndFinanceRoleIdempotently()
            throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '145' AND success = TRUE"));

        for (String table : EXPENSE_TABLES) {
            assertTrue(tableExists(table), "缺表: " + table);
            assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                    + "WHERE table_name = '" + table.toUpperCase() + "' "
                    + "AND column_name = 'IS_DELETED'"), table + " 缺 is_deleted");
        }
        // 金额精度：ADR 0072 用 DECIMAL(14,2)。
        assertEquals(2, count("SELECT NUMERIC_SCALE FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = 'EXPENSE_CLAIM' AND column_name = 'TOTAL_AMOUNT'"));
        assertEquals(14, count("SELECT NUMERIC_PRECISION FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = 'EXPENSE_CLAIM' AND column_name = 'TOTAL_AMOUNT'"));
        assertEquals(2, count("SELECT NUMERIC_SCALE FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = 'EXPENSE_CLAIM_ITEM' AND column_name = 'AMOUNT'"));
        for (String index : EXPENSE_INDEXES) {
            assertTrue(indexExists(index, EXPENSE_TABLES), "缺索引: " + index);
        }

        // oa_attachment 业务键两列与索引（ADR 0072）。
        for (String column : List.of("BUSINESS_TYPE", "BUSINESS_ID")) {
            assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                    + "WHERE table_name = 'OA_ATTACHMENT' AND column_name = '" + column + "'"),
                    "oa_attachment 缺 " + column);
        }
        assertTrue(indexExists("idx_oa_attachment_business", List.of("oa_attachment")),
                "缺索引: idx_oa_attachment_business");

        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                + "WHERE c.path='/business/expense' AND c.type=0 AND c.is_deleted=0 "
                + "AND d.path='/business' AND d.type=0"));
        for (String page : EXPENSE_PAGES) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                    + "WHERE c.path='" + page + "' AND c.type=1 AND c.is_deleted=0 "
                    + "AND d.path='/business/expense' AND d.type=0"), "缺页面: " + page);
        }
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b WHERE b.perms='expense:claim:pay' "
                + "AND b.type=2 AND b.is_deleted=0"));

        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=0 AND m.path='/business/expense'"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=1 AND m.path IN ('/business/expense/ledger','/business/expense/stat')"));

        assertEquals(1, count("SELECT COUNT(*) FROM sys_dict_type "
                + "WHERE dict_type='expense_type' AND is_deleted=0"));
        assertEquals(6, count("SELECT COUNT(*) FROM sys_dict_data "
                + "WHERE dict_type='expense_type' AND is_deleted=0 AND status=1"));
        assertEquals(6, count("SELECT COUNT(*) FROM sys_dict_data "
                + "WHERE dict_type='expense_type' AND status=1 "
                + "AND dict_label IN ('交通','餐饮','住宿','办公','通讯','其他')"));

        // finance 角色：数据范围全部（1），授予两页与付款按钮，不绑账号。
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role "
                + "WHERE role_code='finance' AND data_scope=1 AND is_deleted=0"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='finance' AND rm.is_deleted=0 "
                + "AND m.type=1 AND m.path IN ('/business/expense/ledger','/business/expense/stat')"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='finance' AND rm.is_deleted=0 "
                + "AND m.perms='expense:claim:pay'"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id "
                + "WHERE r.role_code='finance' AND ur.is_deleted=0"));

        replayMigrationIsIdempotent();
    }

    private void replayMigrationIsIdempotent() throws Exception {
        int menus = count("SELECT COUNT(*) FROM sys_menu");
        int grants = count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0");
        int roles = count("SELECT COUNT(*) FROM sys_role");
        int dictTypes = count("SELECT COUNT(*) FROM sys_dict_type");
        int dictData = count("SELECT COUNT(*) FROM sys_dict_data");
        int indexes = count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'idx_expense_%' OR index_name = 'idx_oa_attachment_business'");
        int attachmentColumns = count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = 'OA_ATTACHMENT' "
                + "AND column_name IN ('BUSINESS_TYPE', 'BUSINESS_ID')");
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V145__ExpenseSchemaAndMenu().migrate(context);
            new V145__ExpenseSchemaAndMenu().migrate(context);
        }
        assertEquals(menus, count("SELECT COUNT(*) FROM sys_menu"));
        assertEquals(grants, count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0"));
        assertEquals(roles, count("SELECT COUNT(*) FROM sys_role"));
        assertEquals(dictTypes, count("SELECT COUNT(*) FROM sys_dict_type"));
        assertEquals(dictData, count("SELECT COUNT(*) FROM sys_dict_data"));
        assertEquals(indexes, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'idx_expense_%' OR index_name = 'idx_oa_attachment_business'"));
        assertEquals(attachmentColumns, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE table_name = 'OA_ATTACHMENT' "
                + "AND column_name IN ('BUSINESS_TYPE', 'BUSINESS_ID')"));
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

    private boolean indexExists(String indexName, List<String> tables) throws SQLException {
        for (String table : tables) {
            try (Connection connection = dataSource.getConnection();
                 ResultSet indexes = connection.getMetaData().getIndexInfo(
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

    private int count(String sql) {
        Integer result = jdbcTemplate.queryForObject(sql, Integer.class);
        return result == null ? 0 : result;
    }
}
