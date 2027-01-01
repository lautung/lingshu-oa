package com.lautung.lingshu.oa.hr;

import db.h2migration.V143__HrSchemaAndMenu;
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
 * #376 的迁移合同：V143 在 H2 上跑真迁移建出五张人事表与全部索引、人事菜单
 * （/business/hr 目录/三页/九按钮）与 super_admin 补授、{@code hr_resign_reason} 字典；
 * 迁移重复执行幂等（菜单、授予、字典都不增行）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_migration;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@ActiveProfiles("test")
@Import(InMemoryRedisConfig.class)
class HrMigrationContractTest {

    private static final List<String> HR_TABLES = List.of(
            "hr_employee",
            "hr_employee_contract",
            "hr_employee_change",
            "hr_transfer",
            "hr_resign");

    private static final List<String> UNIQUE_INDEXES = List.of(
            "uk_hr_employee_no",
            "uk_hr_employee_user",
            "uk_hr_employee_id_card");

    private static final List<String> ORDINARY_INDEXES = List.of(
            "idx_hr_employee_dept_status",
            "idx_hr_employee_leader",
            "idx_hr_contract_employee_status",
            "idx_hr_contract_end_status",
            "idx_hr_change_employee_date",
            "idx_hr_change_dept_type",
            "idx_hr_change_user",
            "idx_hr_change_business",
            "idx_hr_transfer_employee_status",
            "idx_hr_transfer_dept_status",
            "idx_hr_resign_employee_status",
            "idx_hr_resign_dept_status");

    private static final List<String> HR_PAGES = List.of(
            "/business/hr/employee",
            "/business/hr/change",
            "/business/hr/contract");

    private static final List<String> HR_BUTTONS = List.of(
            "hr:employee:add", "hr:employee:edit", "hr:employee:remove",
            "hr:employee:transfer", "hr:employee:resign", "hr:employee:rehire",
            "hr:contract:add", "hr:contract:renew", "hr:contract:terminate");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void v143BuildsFiveTablesIndexesMenusAndResignReasonDictIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '143' AND success = TRUE"));

        for (String table : HR_TABLES) {
            assertTrue(tableExists(table), "缺表: " + table);
            assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                    + "WHERE table_name = '" + table.toUpperCase() + "' "
                    + "AND column_name = 'IS_DELETED'"), table + " 缺 is_deleted");
        }
        for (String index : UNIQUE_INDEXES) {
            assertTrue(indexExists(index), "缺唯一索引: " + index);
        }
        for (String index : ORDINARY_INDEXES) {
            assertTrue(indexExists(index), "缺索引: " + index);
        }

        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                + "WHERE c.path='/business/hr' AND c.type=0 AND c.is_deleted=0 "
                + "AND d.path='/business' AND d.type=0"));
        for (String page : HR_PAGES) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu d ON d.id=c.parent_id "
                    + "WHERE c.path='" + page + "' AND c.type=1 AND c.is_deleted=0 "
                    + "AND d.path='/business/hr' AND d.type=0"), "缺页面: " + page);
        }
        for (String button : HR_BUTTONS) {
            assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b WHERE b.perms='" + button
                    + "' AND b.type=2 AND b.is_deleted=0"), "缺按钮点: " + button);
        }

        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=0 AND m.path='/business/hr'"));
        assertEquals(3, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=1 AND m.path IN ('/business/hr/employee','/business/hr/change',"
                + "'/business/hr/contract')"));
        assertEquals(9, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id "
                + "JOIN sys_menu m ON m.id=rm.menu_id WHERE r.role_code='super_admin' AND rm.is_deleted=0 "
                + "AND m.type=2 AND m.perms IN ('hr:employee:add','hr:employee:edit','hr:employee:remove',"
                + "'hr:employee:transfer','hr:employee:resign','hr:employee:rehire',"
                + "'hr:contract:add','hr:contract:renew','hr:contract:terminate')"));

        assertEquals(1, count("SELECT COUNT(*) FROM sys_dict_type "
                + "WHERE dict_type='hr_resign_reason' AND is_deleted=0"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_dict_data "
                + "WHERE dict_type='hr_resign_reason' AND is_deleted=0"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_dict_data "
                + "WHERE dict_type='hr_resign_reason' AND status=1 "
                + "AND dict_label IN ('个人原因','家庭原因','合同到期','其他')"));

        replayMigrationIsIdempotent();
    }

    private void replayMigrationIsIdempotent() throws Exception {
        int menus = count("SELECT COUNT(*) FROM sys_menu");
        int grants = count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0");
        int dictTypes = count("SELECT COUNT(*) FROM sys_dict_type");
        int dictData = count("SELECT COUNT(*) FROM sys_dict_data");
        int indexes = count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_hr_%' OR index_name LIKE 'idx_hr_%'");
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V143__HrSchemaAndMenu().migrate(context);
            new V143__HrSchemaAndMenu().migrate(context);
        }
        assertEquals(menus, count("SELECT COUNT(*) FROM sys_menu"));
        assertEquals(grants, count("SELECT COUNT(*) FROM sys_role_menu WHERE is_deleted=0"));
        assertEquals(dictTypes, count("SELECT COUNT(*) FROM sys_dict_type"));
        assertEquals(dictData, count("SELECT COUNT(*) FROM sys_dict_data"));
        assertEquals(indexes, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE index_name LIKE 'uk_hr_%' OR index_name LIKE 'idx_hr_%'"));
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
        for (String table : HR_TABLES) {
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
