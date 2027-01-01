package com.lautung.lingshu.oa.auth;

import db.h2migration.V110__BackofficePermissionBase;
import db.h2migration.V113__AuditOperLogMenu;
import db.h2migration.V115__AuditLoginLogMenu;
import db.h2migration.V116__NoticeSchemaAndMenu;
import db.h2migration.V117__MonitorOnlineMenu;
import db.h2migration.V118__MonitorPages;
import db.h2migration.V122__ToolApiDocMenu;
import db.h2migration.V123__SysDeptMenu;
import db.h2migration.V124__SysPostMenu;
import db.h2migration.V125__SysUserResetPasswordMenu;
import db.h2migration.V127__SysConfigSchemaAndMenu;
import db.h2migration.V129__SysRoleAssignUserMenu;
import db.h2migration.V130__SysDictSchemaAndMenu;
import db.h2migration.V131__SysLoginLogEvent;
import db.h2migration.V132__SysUserExportMenu;
import db.h2migration.V133__SysUserImportMenu;
import db.h2migration.V134__DeptLeaderUserRef;
import db.h2migration.V151__SysDictForeignKey;
import db.h2migration.V152__SchemaIndexesConstraintsAndDefaults;
import db.h2migration.V154__AttendanceLeaveTypeOvertimeCreditSlot;
import db.h2migration.V157__ApprovalTemplateVersionLayer;
import db.h2migration.V167__ProcessConditionSnapshot;
import db.h2migration.V168__ProcessConditionRecordCapacity;
import db.h2migration.V169__ProcessTemplateSimulationCapacity;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.lautung.lingshu.oa.support.TestAuthTokens;

import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_flyway_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class FlywayMigrationContractTest {

    private static final List<String> BUSINESS_TABLES = List.of(
            "sys_user",
            "sys_role",
            "sys_menu",
            "sys_role_menu",
            "sys_user_role",
            "sys_dept",
            "sys_post",
            "sys_user_post",
            "sys_role_dept",
            "sys_config",
            "sys_dict_type",
            "sys_dict_data",
            "oa_process_type",
            "oa_process_template",
            "oa_process_template_simulation",
            "oa_process_fragment",
            "oa_process_template_publish_schedule",
            "oa_process",
            "oa_process_condition_record",
            "oa_process_record",
            "oa_process_exception",
            "oa_process_approver_rule",
            "oa_attachment",
            "oa_notice",
            "oa_notice_read",
            "oa_notice_image",
            "sys_oper_log",
            "sys_login_log",
            "sys_job",
            "sys_job_log",
            "attendance_shift",
            "attendance_group",
            "attendance_group_member",
            "attendance_holiday",
            "attendance_punch",
            "attendance_leave_type",
            "attendance_leave_ledger",
            "attendance_leave",
            "attendance_overtime",
            "expense_claim",
            "expense_claim_item",
            "expense_invoice",
            "schedule_event",
            "schedule_event_attendee",
            "meeting_room",
            "meeting_room_booking",
            "kb_space",
            "kb_space_member",
            "kb_doc",
            "kb_doc_member",
            "kb_image");
    private static final List<String> BUTTON_PERMS = List.of(
            "system:user:add", "system:user:edit", "system:user:remove", "system:user:assignRole",
            "system:user:resetPwd", "system:user:export", "system:user:import",
            "system:role:add", "system:role:edit", "system:role:remove", "system:role:assignAuth",
            "system:role:assignUser",
            "system:menu:add", "system:menu:edit", "system:menu:remove",
            "system:dept:add", "system:dept:edit", "system:dept:remove",
            "system:post:add", "system:post:edit", "system:post:remove",
            "system:config:add", "system:config:edit", "system:config:remove",
            "system:dict:add", "system:dict:edit", "system:dict:remove",
            "process:type:add", "process:type:edit", "process:type:remove",
            "process:template:add", "process:template:edit", "process:template:remove",
            "process:template:upload", "process:template:publish", "process:template:simulate",
            "process:exception:reassign",
            "system:operLog:remove", "system:operLog:clean",
            "system:loginLog:remove", "system:loginLog:clean", "system:loginLog:unlock",
            "system:notice:add", "system:notice:edit", "system:notice:remove", "system:notice:publish",
            "monitor:online:forceLogout", "monitor:cache:clean",
            "monitor:job:edit", "monitor:job:run",
            "attendance:group:add", "attendance:group:edit", "attendance:group:remove",
            "attendance:record:repair",
            "attendance:type:add", "attendance:type:edit", "attendance:type:remove",
            "attendance:ledger:grant",
            "hr:employee:add", "hr:employee:edit", "hr:employee:remove",
            "hr:employee:transfer", "hr:employee:resign", "hr:employee:rehire",
            "hr:contract:add", "hr:contract:renew", "hr:contract:terminate",
            "expense:claim:pay",
            "meeting:room:add", "meeting:room:edit", "meeting:room:remove",
            "meeting:room:status", "meeting:booking:cancel",
            "kb:space:add", "kb:space:edit", "kb:space:archive", "kb:space:remove", "kb:reindex");
    private static final String UNPUBLISHED_LEAVE_FORM_PROPS =
            "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"请假原因\",\"$required\":true,\"props\":{\"placeholder\":\"请输入请假原因\"}},"
                    + "{\"type\":\"input\",\"field\":\"days\",\"title\":\"请假天数\",\"$required\":true,\"props\":{\"type\":\"number\",\"placeholder\":\"请输入请假天数\"}}]";
    private static final String UNPUBLISHED_LEAVE_FORM_OPTIONS =
            "{\"submitBtn\":false,\"form\":{\"labelPosition\":\"right\",\"labelWidth\":\"125px\"}}";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestAuthTokens authTokens;

    @AfterEach
    void clearBackofficeGrantFixtures() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (101, 102, 103)");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id IN (101, 102, 103)");
        jdbcTemplate.update("DELETE FROM sys_menu WHERE id IN (900, 901, 902, 1000, 1001)");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id IN (101, 102, 103)");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username IN ('user-manager', 'ordinary', 'no-config', 'menu-manager')");
    }

    @Test
    void flywayCreatesBusinessSchemaAndSeedsWhileFlowableCreatesEngineSchema() throws SQLException {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '5' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '102' AND success = TRUE"));
        // ADR 0031：公共字段默认值与引擎历史回填都必须真的跑过。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '103' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '104' AND success = TRUE"));
        // ADR 0032：发起提交标识的列与按用户唯一索引。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '105' AND success = TRUE"));
        // 权限底座（#221）：组织表、data_scope、菜单 0/1/2 与 super_admin 种子。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '110' AND success = TRUE"));
        // 后台页面路径绝对化（#222）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '111' AND success = TRUE"));
        // 操作日志表（#213，ADR 0054）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '112' AND success = TRUE"));
        // 日志管理菜单与操作日志按钮点（#214）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '113' AND success = TRUE"));
        // 登录日志表（#215，ADR 0054）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '114' AND success = TRUE"));
        // 登录日志页与按钮点（#216）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '115' AND success = TRUE"));
        // 通知公告三张表、菜单页与按钮点（#218，ADR 0055）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '116' AND success = TRUE"));
        // 系统监控目录与在线用户页/强退按钮（#235，ADR 0060）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '117' AND success = TRUE"));
        // 服务监控与数据监控页面（#236，ADR 0060）：无按钮点，页面授予覆盖读。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '118' AND success = TRUE"));
        // 缓存监控与缓存列表页、清理按钮点（#237，ADR 0060）。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '119' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu "
                + "WHERE path = '/monitor' AND parent_id = 0 AND type = 0 AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/monitor/online' AND c.type = 1 "
                + "AND c.component = 'monitor/online/index' AND p.path = '/monitor' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/monitor/online' "
                + "AND b.perms = 'monitor:online:forceLogout'"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/monitor/online' OR m.perms = 'monitor:online:forceLogout')"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/monitor/server' AND c.type = 1 "
                + "AND c.component = 'monitor/server/index' AND p.path = '/monitor' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/monitor/data' AND c.type = 1 "
                + "AND c.component = 'monitor/data/index' AND p.path = '/monitor' AND p.type = 0"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND m.path IN ('/monitor/server', '/monitor/data')"));
        // ADR 0056/0060：监控只读页不设按钮点。
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu b WHERE b.type = 2 AND b.is_deleted = 0 "
                + "AND b.perms LIKE 'monitor:server:%'"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu b WHERE b.type = 2 AND b.is_deleted = 0 "
                + "AND b.perms LIKE 'monitor:data:%'"));
        // 缓存监控与缓存列表（#237）：两个页面行 + 清理按钮挂在缓存列表下，super_admin 三行补授。
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/monitor/cache' AND c.type = 1 "
                + "AND c.component = 'monitor/cache/index' AND p.path = '/monitor' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/monitor/cacheList' AND c.type = 1 "
                + "AND c.component = 'monitor/cacheList/index' AND p.path = '/monitor' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/monitor/cacheList' "
                + "AND b.perms = 'monitor:cache:clean'"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/monitor/cache'"));
        assertEquals(3, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path IN ('/monitor/cache', '/monitor/cacheList') "
                + "OR m.perms = 'monitor:cache:clean')"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/notice' AND c.type = 1 "
                + "AND c.component = 'system/notice/list' AND p.path = '/system' AND p.type = 0"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/system/notice' "
                + "AND b.perms IN ('system:notice:add', 'system:notice:edit', "
                + "'system:notice:remove', 'system:notice:publish')"));
        // ADR 0056：读由页面授予覆盖，不种 system:notice:query。
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu WHERE perms = 'system:notice:query'"));
        assertEquals(5, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/system/notice' "
                + "OR m.perms IN ('system:notice:add', 'system:notice:edit', "
                + "'system:notice:remove', 'system:notice:publish'))"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = 'log' AND c.type = 0 AND p.path = '/system' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/log/operLog' AND c.type = 1 "
                + "AND c.component = 'system/operLog/list' AND p.path = 'log' AND p.type = 0"));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/system/log/operLog' "
                + "AND b.perms IN ('system:operLog:remove', 'system:operLog:clean')"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path IN ('log', '/system/log/operLog') "
                + "OR m.perms IN ('system:operLog:remove', 'system:operLog:clean'))"));
        // 登录日志页复用同一个 log 目录，按钮点三个（#216）。
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/log/loginLog' AND c.type = 1 "
                + "AND c.component = 'system/loginLog/list' AND p.path = 'log' AND p.type = 0"));
        assertEquals(3, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/system/log/loginLog' "
                + "AND b.perms IN ('system:loginLog:remove', 'system:loginLog:clean', 'system:loginLog:unlock')"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/system/log/loginLog' "
                + "OR m.perms IN ('system:loginLog:remove', 'system:loginLog:clean', 'system:loginLog:unlock'))"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu WHERE type = 1 AND path IN "
                + "('sysUser', 'sysRole', 'sysMenu', 'assignAuth') AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'oa_process' AND LOWER(COLUMN_NAME) = 'idempotency_key'"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user WHERE token_version <> 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'sys_role' AND LOWER(COLUMN_NAME) = 'data_scope'"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'sys_user' AND LOWER(COLUMN_NAME) = 'dept_id'"));
        assertEquals(0, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'sys_user' AND LOWER(COLUMN_NAME) = 'post_id'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE role_code = 'config_admin' AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE role_code = 'super_admin' AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE role_code = 'config_admin' AND data_scope = 4"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE role_code = 'super_admin' AND data_scope = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role ur JOIN sys_role r ON r.id = ur.role_id "
                + "WHERE r.role_code = 'config_admin' AND ur.is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user_role ur JOIN sys_role r ON r.id = ur.role_id "
                + "WHERE ur.user_id = 1 AND r.role_code = 'super_admin' AND ur.is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'config_admin' AND m.path = '/system/processSet/templateSet' AND rm.is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'admin' AND id = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'user'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE path = '/system' AND parent_id = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu WHERE path IN ('/processSet', '/processMgr') AND is_deleted = 0"));
        assertEquals(BUTTON_PERMS.size(), count("SELECT COUNT(*) FROM sys_menu WHERE type = 2 AND is_deleted = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu c LEFT JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.type = 2 AND c.is_deleted = 0 AND (p.id IS NULL OR p.type <> 1 "
                + "OR COALESCE(c.path, '') <> '' OR COALESCE(c.component, '') <> '' "
                + "OR COALESCE(c.perms, '') = '')"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = 'processSet' AND c.type = 0 AND p.path = '/system' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = 'processMgr' AND c.type = 0 AND p.path = '/system' AND p.type = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/processSet/processType' AND c.type = 1 AND p.path = 'processSet'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/processSet/processTemplate' AND c.type = 1 AND p.path = 'processSet'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/processSet/templateSet' AND c.type = 1 AND p.path = '/system/processSet/processTemplate'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/processMgr/process' AND c.type = 1 AND p.path = 'processMgr'"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE name = '请假申请' AND status = 1"));
        assertEquals(UNPUBLISHED_LEAVE_FORM_PROPS, jdbcTemplate.queryForObject(
                "SELECT form_props FROM oa_process_template WHERE name = '未发布病假'", String.class));
        assertEquals(UNPUBLISHED_LEAVE_FORM_OPTIONS, jdbcTemplate.queryForObject(
                "SELECT form_options FROM oa_process_template WHERE name = '未发布病假'", String.class));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template WHERE name LIKE '%草稿%'"));

        // 部门负责人升级为用户引用（ADR 0065/0069，#285）：leader 姓名列删除、leader_user_id 就位。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '134' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'sys_dept' AND LOWER(COLUMN_NAME) = 'leader_user_id'"));
        assertEquals(0, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'sys_dept' AND LOWER(COLUMN_NAME) = 'leader'"));
        // 审批异常清单与受限改派（#602，ADR 0099）：阻断记录表、独立页面与按钮点种子。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '172' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '173' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu "
                + "WHERE path = '/system/processMgr/exception' AND type = 1 AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.perms = 'process:exception:reassign' AND b.type = 2 AND p.type = 1 "
                + "AND p.path = '/system/processMgr/exception' AND b.is_deleted = 0"));
        assertEquals(3, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'oa_process_record' "
                + "AND LOWER(COLUMN_NAME) IN ('previous_user_id', 'previous_user_name', 'reason')"));
        // 条件判断记录表（#580，ADR 0094）：真实分流按审批 + 条件节点唯一追加。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '163' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE LOWER(TABLE_NAME) = 'oa_process_condition_record' "
                + "AND LOWER(INDEX_NAME) = 'uk_process_condition_node'"));
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '168' AND success = TRUE"));
        // 审批人规则子表（#285）：模板 + BPMN userTask 唯一定节点，未发布可改。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '135' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE LOWER(TABLE_NAME) = 'oa_process_approver_rule' "
                + "AND LOWER(INDEX_NAME) = 'uk_approver_rule_node'"));
        // 加签任务按审批查未决索引（#303，ADR 0076 跟进）：(process_id, status) 普通联合索引。
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '142' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE LOWER(TABLE_NAME) = 'oa_process_add_sign_task' "
                + "AND LOWER(INDEX_NAME) = 'idx_oa_process_add_sign_process'"));
        assertEquals(List.of("process_id", "status"), jdbcTemplate.queryForList(
                "SELECT LOWER(COLUMN_NAME) FROM INFORMATION_SCHEMA.INDEX_COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = 'oa_process_add_sign_task' "
                        + "AND LOWER(INDEX_NAME) = 'idx_oa_process_add_sign_process' "
                        + "ORDER BY ORDINAL_POSITION",
                String.class));

        List<String> tableNames = tableNames();
        BUSINESS_TABLES.forEach(table -> assertTrue(
                tableNames.stream().anyMatch(table::equalsIgnoreCase),
                "Flyway should create business table " + table));
        assertTrue(tableNames.stream().anyMatch("ACT_GE_PROPERTY"::equalsIgnoreCase),
                "Flowable should create its engine tables independently of Flyway");
    }

    @Test
    void adminInfoCarriesSeededPermissionsAndAbsoluteMenusOnTheNewContract() throws Exception {
        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(1L, "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.roles", hasItem("super_admin")))
                .andExpect(jsonPath("$.data.permissions", hasItems(BUTTON_PERMS.toArray(new String[0]))))
                .andExpect(jsonPath("$.data.menus[*].path", hasItems(
                        "/system",
                        "/system/sysUser",
                        "/system/sysRole",
                        "/system/sysDept",
                        "/system/sysPost",
                        "/system/config",
                        "/system/dict",
                        "/system/assignAuth",
                        "/system/processSet",
                        "/system/processSet/processType",
                        "/system/processSet/processTemplate",
                        "/system/processSet/templateSet",
                        "/system/processMgr",
                        "/system/processMgr/process",
                        "/system/log",
                        "/system/log/operLog",
                        "/system/log/loginLog",
                        "/system/notice",
                        "/monitor",
                        "/monitor/online",
                        "/monitor/server",
                        "/monitor/data",
                        "/monitor/cache",
                        "/monitor/cacheList",
                        "/tool",
                        "/tool/api-doc")))
                .andExpect(jsonPath("$.data.menus[*].path", not(hasItem("/processSet"))))
                .andExpect(jsonPath("$.data.menus[*].path", not(hasItem("/processMgr"))))
                .andExpect(jsonPath("$.data.configMenus").doesNotExist())
                .andExpect(jsonPath("$.data.buttons").doesNotExist());
    }

    @Test
    void v122SeedsTheSystemToolDirectoryAndApiDocPageForSuperAdmin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '122' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu "
                + "WHERE path = '/tool' AND parent_id = 0 AND type = 0 AND component = 'Layout' "
                + "AND icon = 'el-icon-s-tools' AND sort_value = 5 AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/tool/api-doc' AND c.type = 1 "
                + "AND c.component = 'tool/api-doc/index' AND COALESCE(c.perms, '') = '' "
                + "AND p.path = '/tool' AND p.type = 0"));
        // 只读页不设按钮点（ADR 0061）：系统工具本期只有接口文档这一张页面。
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND p.path = '/tool/api-doc'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND m.path = '/tool/api-doc'"));
    }

    @Test
    void v124SeedsTheSysPostPageAndButtonsForSuperAdmin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '124' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/sysPost' AND c.type = 1 "
                + "AND c.component = 'system/sysPost/index' AND COALESCE(c.perms, '') = '' "
                + "AND p.path = '/system' AND p.type = 0 AND c.is_deleted = 0"));
        // 三个按钮都挂在岗位页面下，path/component 为空、perms 唯一。
        assertEquals(3, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND p.path = '/system/sysPost' AND b.is_deleted = 0 "
                + "AND b.perms IN ('system:post:add','system:post:edit','system:post:remove') "
                + "AND COALESCE(b.path, '') = '' AND COALESCE(b.component, '') = ''"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/system/sysPost' "
                + "OR m.perms IN ('system:post:add','system:post:edit','system:post:remove'))"));
    }

    @Test
    void v125SeedsTheResetPasswordButtonForSuperAdmin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '125' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.name = '重置密码' AND b.type = 2 AND COALESCE(b.path, '') = '' "
                + "AND COALESCE(b.component, '') = '' AND b.perms = 'system:user:resetPwd' "
                + "AND b.sort_value = 5 AND p.path = '/system/sysUser' AND p.type = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND m.perms = 'system:user:resetPwd'"));
    }

    @Test
    void v132SeedsTheUserExportButtonForSuperAdmin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '132' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.name = '导出' AND b.type = 2 AND COALESCE(b.path, '') = '' "
                + "AND COALESCE(b.component, '') = '' AND b.perms = 'system:user:export' "
                + "AND p.path = '/system/sysUser' AND p.type = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND m.perms = 'system:user:export'"));
    }

    @Test
    void v133SeedsTheUserImportButtonForSuperAdmin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '133' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.name = '导入' AND b.type = 2 AND COALESCE(b.path, '') = '' "
                + "AND COALESCE(b.component, '') = '' AND b.perms = 'system:user:import' "
                + "AND p.path = '/system/sysUser' AND p.type = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND m.perms = 'system:user:import'"));
    }

    @Test
    void v130SeedsTheSysDictPageButtonsAndFourDictionaryGroups() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '130' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/dict' AND c.type = 1 "
                + "AND c.component = 'system/dict/index' AND p.path = '/system' AND p.type = 0"));
        assertEquals(3, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/system/dict' "
                + "AND b.perms IN ('system:dict:add','system:dict:edit','system:dict:remove')"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/system/dict' "
                + "OR m.perms IN ('system:dict:add','system:dict:edit','system:dict:remove'))"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_dict_type WHERE dict_type IN "
                + "('sys_notice_type','sys_notice_status','sys_job_status','sys_login_status') "
                + "AND status = 1 AND is_deleted = 0"));
        assertEquals(12, count("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN "
                + "('sys_notice_type','sys_notice_status','sys_job_status','sys_login_status') "
                + "AND status = 1 AND is_deleted = 0"));
    }

    @Test
    void v127SeedsTheSysConfigPageButtonsAndRegisterSwitch() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '127' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu c JOIN sys_menu p ON p.id = c.parent_id "
                + "WHERE c.path = '/system/config' AND c.type = 1 "
                + "AND c.component = 'system/config/index' AND p.path = '/system' AND p.type = 0"));
        assertEquals(3, count("SELECT COUNT(*) FROM sys_menu b JOIN sys_menu p ON p.id = b.parent_id "
                + "WHERE b.type = 2 AND b.is_deleted = 0 AND p.path = '/system/config' "
                + "AND b.perms IN ('system:config:add','system:config:edit','system:config:remove')"));
        assertEquals(4, count("SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id "
                + "JOIN sys_menu m ON m.id = rm.menu_id "
                + "WHERE r.role_code = 'super_admin' AND rm.is_deleted = 0 "
                + "AND (m.path = '/system/config' "
                + "OR m.perms IN ('system:config:add','system:config:edit','system:config:remove'))"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_config "
                + "WHERE config_key = 'sys.account.registerUser' AND config_value = 'false' "
                + "AND value_type = 'boolean' AND builtin = 1 AND is_deleted = 0"));
    }

    @Test
    void v131AddsTheLoginLogEventColumnDefaultingExistingRowsToLogin() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '131' AND success = TRUE"));
        // 迁移后不带 event 的插入落到 login：既有行与既有写入路径都不需要改。
        jdbcTemplate.update("INSERT INTO sys_login_log (username, status) VALUES ('event-default', 1)");
        assertEquals(1, count("SELECT COUNT(*) FROM sys_login_log "
                + "WHERE username = 'event-default' AND event = 'login'"));
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = 'event-default'");
    }

    @Test
    void v157BackfillsLegacyTemplatesAsIndependentVersionsAndReplaysIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '157' AND success = TRUE"));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template WHERE template_id IS NULL"),
                "迁移后每条模板记录都必须归属一个模板");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template t "
                + "LEFT JOIN oa_process_template_def d ON d.id = t.template_id "
                + "WHERE d.id IS NULL"), "每条模板记录都必须能查到模板层");

        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN (961, 962)");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id IN (961, 962)");
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = 961");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'v157.legacy.biz'");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (961, 962)");
        try {
            jdbcTemplate.update("INSERT INTO oa_process_template "
                    + "(id, name, icon_url, process_type_id, description, process_definition_key, "
                    + "process_definition_path, status, template_id, is_deleted) "
                    + "VALUES (961, '同名旧模板', '', 1, '旧说明', 'v157Published', "
                    + "'processes/sha256/old.zip', 1, NULL, 0)");
            jdbcTemplate.update("INSERT INTO oa_process_template "
                    + "(id, name, process_type_id, process_definition_key, status, template_id, is_deleted) "
                    + "VALUES (962, '同名旧模板', 2, 'v157Unpublished', 0, NULL, 0)");
            jdbcTemplate.update("INSERT INTO oa_process_template_publication "
                    + "(process_template_id, artifact_path, artifact_sha256, process_definition_key, "
                    + "deployment_id, process_definition_id) "
                    + "VALUES (961, 'processes/sha256/old.zip', 'old-sha', 'v157Published', 'old-dep', 'old-def')");
            jdbcTemplate.update("INSERT INTO oa_process_approver_rule "
                    + "(process_template_id, task_definition_key, source_type, target_id, is_deleted) "
                    + "VALUES (961, 'approve', 'DEPT_LEADER', NULL, 0)");
            jdbcTemplate.update("INSERT INTO oa_process "
                    + "(id, process_template_id, process_type_id, status, is_deleted) "
                    + "VALUES (961, 961, 1, 1, 0)");
            jdbcTemplate.update("INSERT INTO oa_business_template "
                    + "(business_type, process_template_id, is_deleted) "
                    + "VALUES ('v157.legacy.biz', 962, 0)");

            try (Connection connection = dataSource.getConnection()) {
                Context context = mock(Context.class);
                when(context.getConnection()).thenReturn(connection);
                new V157__ApprovalTemplateVersionLayer().migrate(context);
                new V157__ApprovalTemplateVersionLayer().migrate(context);
            }

            Long firstTemplateId = jdbcTemplate.queryForObject(
                    "SELECT template_id FROM oa_process_template WHERE id = 961", Long.class);
            Long secondTemplateId = jdbcTemplate.queryForObject(
                    "SELECT template_id FROM oa_process_template WHERE id = 962", Long.class);
            assertTrue(firstTemplateId != null && secondTemplateId != null);
            assertTrue(!firstTemplateId.equals(secondTemplateId), "同名旧记录不得合并进同一个模板");
            assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template "
                    + "WHERE id IN (961, 962) AND version_no = 1 AND process_source = 'UPLOAD'"));
            assertEquals(2, count("SELECT COUNT(*) FROM oa_process_template_def "
                    + "WHERE id IN (" + firstTemplateId + "," + secondTemplateId + ")"));

            // 已发布旧记录成为首个版本兼当前生效版本，证据、规则与在途绑定原样保留。
            assertEquals("UNKNOWN", jdbcTemplate.queryForObject(
                    "SELECT purpose FROM oa_process_template_def WHERE id = ?",
                    String.class, firstTemplateId), "无可信用途证据的旧记录不得猜测用途");
            assertEquals(961L, jdbcTemplate.queryForObject(
                    "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                    Long.class, firstTemplateId));
            assertEquals("BUSINESS", jdbcTemplate.queryForObject(
                    "SELECT purpose FROM oa_process_template_def WHERE id = ?",
                    String.class, secondTemplateId));
            assertEquals("v157.legacy.biz", jdbcTemplate.queryForObject(
                    "SELECT business_type FROM oa_process_template_def WHERE id = ?",
                    String.class, secondTemplateId));
            assertNull(jdbcTemplate.queryForObject(
                    "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                    Long.class, secondTemplateId));
            assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template WHERE id = 961 "
                    + "AND name = '同名旧模板' AND status = 1 AND process_definition_path = 'processes/sha256/old.zip'"));
            assertEquals(1, count("SELECT COUNT(*) FROM oa_process_template_publication "
                    + "WHERE process_template_id = 961 AND artifact_path = 'processes/sha256/old.zip' "
                    + "AND artifact_sha256 = 'old-sha' AND deployment_id = 'old-dep' "
                    + "AND process_definition_id = 'old-def'"));
            assertEquals(1, count("SELECT COUNT(*) FROM oa_process_approver_rule "
                    + "WHERE process_template_id = 961 AND task_definition_key = 'approve' "
                    + "AND source_type = 'DEPT_LEADER'"));
            assertEquals(1, count("SELECT COUNT(*) FROM oa_process "
                    + "WHERE id = 961 AND process_template_id = 961"));
        } finally {
            jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN (961, 962)");
            jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id IN (961, 962)");
            jdbcTemplate.update("DELETE FROM oa_process WHERE id = 961");
            jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'v157.legacy.biz'");
            jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (961, 962)");
            jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id NOT IN "
                    + "(SELECT template_id FROM oa_process_template WHERE template_id IS NOT NULL)");
        }
    }

    @Test
    void v159RewritesLegacyBusinessBindingsToTemplateLayerIds() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '159' AND success = TRUE"));
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'v159.legacy.biz'");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id = 971");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id = 973");
        try {
            jdbcTemplate.update("INSERT INTO oa_process_template_def "
                    + "(id, name, process_type_id, purpose, enabled, is_deleted) "
                    + "VALUES (973, 'v159旧业务模板', 1, 'UNKNOWN', 1, 0)");
            jdbcTemplate.update("INSERT INTO oa_process_template "
                    + "(id, name, process_type_id, process_definition_key, status, template_id, "
                    + "version_no, process_source, is_deleted) "
                    + "VALUES (971, 'v159旧业务模板', 1, 'v159Legacy', 0, 973, 1, 'UPLOAD', 0)");
            jdbcTemplate.update("INSERT INTO oa_business_template "
                    + "(business_type, process_template_id, is_deleted) "
                    + "VALUES ('v159.legacy.biz', 971, 0)");
            // 模拟老库：绑定仍指向版本 id，V159 把它改写成版本所属的模板层 id。
            try (Connection connection = dataSource.getConnection()) {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource(
                        "db/h2migration/V159__business_template_binding_targets_template.sql"));
            }
            assertEquals(973L, jdbcTemplate.queryForObject(
                    "SELECT process_template_id FROM oa_business_template WHERE business_type = 'v159.legacy.biz'",
                    Long.class));
            assertEquals("v159.legacy.biz", jdbcTemplate.queryForObject(
                    "SELECT business_type FROM oa_process_template_def WHERE id = 973", String.class));
        } finally {
            jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'v159.legacy.biz'");
            jdbcTemplate.update("DELETE FROM oa_process_template WHERE id = 971");
            jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id = 973");
        }
    }

    @Test
    void v151AddsDictDataForeignKeyAndReplaysIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '151' AND success = TRUE"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, sort_value, status, is_deleted) "
                        + "VALUES ('v151_orphan_type', '孤儿标签', '1', 0, 1, 0)"));

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V151__SysDictForeignKey().migrate(context);
            new V151__SysDictForeignKey().migrate(context);
        }
    }

    @Test
    void reapplyingThePermissionBaseMigrationKeepsSeedRowsStable() throws Exception {
        int menus = count("SELECT COUNT(*) FROM sys_menu");
        int buttons = count("SELECT COUNT(*) FROM sys_menu WHERE type = 2");
        int grants = count("SELECT COUNT(*) FROM sys_role_menu");
        int userRoles = count("SELECT COUNT(*) FROM sys_user_role");
        int userPosts = count("SELECT COUNT(*) FROM sys_user_post");
        int roles = count("SELECT COUNT(*) FROM sys_role");

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V110__BackofficePermissionBase().migrate(context);
            // 日志管理种子是 db/seed 下的纯 SQL，经 Java 迁移执行；重复执行也不得多出菜单/按钮/授予行。
            new V113__AuditOperLogMenu().migrate(context);
            new V115__AuditLoginLogMenu().migrate(context);
            // 通知公告（#218）：Java 迁移的建表/索引与 SQL 种子都必须可重复执行。
            new V116__NoticeSchemaAndMenu().migrate(context);
            new V117__MonitorOnlineMenu().migrate(context);
            // 监控页面种子（#236）也必须幂等可重放。
            new V118__MonitorPages().migrate(context);
            // 系统工具目录与接口文档页（#246）同样可重复执行。
            new V122__ToolApiDocMenu().migrate(context);
            // 部门管理页面与按钮点（#247）同样可重复执行。
            new V123__SysDeptMenu().migrate(context);
            // 岗位管理页面/按钮（#248）也必须幂等。
            new V124__SysPostMenu().migrate(context);
            // 用户重置密码按钮（#250）同样可重复执行。
            new V125__SysUserResetPasswordMenu().migrate(context);
            // 参数设置表/菜单/注册开关（#252）也必须幂等。
            new V127__SysConfigSchemaAndMenu().migrate(context);
            // 角色分配用户页面（#256）与字典管理（#251）的建表/菜单/授予种子（V129/V130）也必须幂等。
            new V129__SysRoleAssignUserMenu().migrate(context);
            new V130__SysDictSchemaAndMenu().migrate(context);
            // 登录日志 event 列（#253）重放时不得重复加列。
            new V131__SysLoginLogEvent().migrate(context);
            // 用户导出与导入按钮（#259）同样可重复执行。
            new V132__SysUserExportMenu().migrate(context);
            new V133__SysUserImportMenu().migrate(context);
            // 部门负责人用户引用迁移（#285）：重放不得重复加列或重复回填。
            new V134__DeptLeaderUserRef().migrate(context);
            // 字典父子外键约束（#483）：重放不得重复加约束。
            new V151__SysDictForeignKey().migrate(context);
            // 历史迁移 V116 重放会补回 idx_oa_notice_image_notice，随 V152 重放一并收口且验证 V152 幂等。
            new V152__SchemaIndexesConstraintsAndDefaults().migrate(context);
            // 条件字段快照列（#576/review #587）重放不得重复加列。
            new V167__ProcessConditionSnapshot().migrate(context);
            new V167__ProcessConditionSnapshot().migrate(context);
            // 条件判断记录列宽（review #587）重放不得重复改列或失败。
            new V168__ProcessConditionRecordCapacity().migrate(context);
            new V168__ProcessConditionRecordCapacity().migrate(context);
            // 模拟记录测试数据/结果列宽（review #587）重放不得重复改列或失败。
            new V169__ProcessTemplateSimulationCapacity().migrate(context);
            new V169__ProcessTemplateSimulationCapacity().migrate(context);
        }

        assertEquals(menus, count("SELECT COUNT(*) FROM sys_menu"));
        assertEquals(buttons, count("SELECT COUNT(*) FROM sys_menu WHERE type = 2"));
        assertEquals(grants, count("SELECT COUNT(*) FROM sys_role_menu"));
        assertEquals(userRoles, count("SELECT COUNT(*) FROM sys_user_role"));
        assertEquals(userPosts, count("SELECT COUNT(*) FROM sys_user_post"));
        assertEquals(roles, count("SELECT COUNT(*) FROM sys_role"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu WHERE path IN ('/processSet', '/processMgr') AND is_deleted = 0"));
    }

    @Test
    void v169SimulationCapacityMigrationReplaysIdempotently() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V169__ProcessTemplateSimulationCapacity().migrate(context);
            new V169__ProcessTemplateSimulationCapacity().migrate(context);
        }
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_template_simulation"));
    }

    @Test
    void v110BackfillsLegacyPostsBeforeDroppingTheColumnAndReplaysIdempotently() throws Exception {
        // 模拟 V110 之前的库：旧列还在、有一行非空 post_id；迁移必须先建 sys_user_post、
        // 回填再删列，第二次重放时列已不存在，整段跳过且不重复写。
        jdbcTemplate.execute("ALTER TABLE sys_user ADD COLUMN post_id BIGINT DEFAULT NULL");
        jdbcTemplate.update("INSERT INTO sys_user "
                + "(id, username, password, name, status, post_id, is_deleted) "
                + "VALUES (981, 'legacy-post', '', '旧岗位用户', 1, 77, 0)");

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V110__BackofficePermissionBase().migrate(context);
            new V110__BackofficePermissionBase().migrate(context);

            assertEquals(1, count("SELECT COUNT(*) FROM sys_user_post "
                    + "WHERE user_id = 981 AND post_id = 77 AND is_deleted = 0"));
            assertEquals(0, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                    + "WHERE LOWER(TABLE_NAME) = 'sys_user' AND LOWER(COLUMN_NAME) = 'post_id'"));
        } finally {
            jdbcTemplate.execute("ALTER TABLE sys_user DROP COLUMN IF EXISTS post_id");
            jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id = 981");
            jdbcTemplate.update("DELETE FROM sys_user WHERE id = 981");
        }
    }

    @Test
    void v134BackfillsDeptLeaderByUniqueEnabledNameThenDropsTheColumnAndReplaysIdempotently() throws Exception {
        // 模拟 V134 之前的库：leader 姓名列还在；迁移必须按姓名唯一匹配「启用」用户回填，
        // 重名/无匹配/仅停用同名一律置空并记日志，最后删除 leader 列；重放时列已不存在整段跳过。
        jdbcTemplate.execute("ALTER TABLE sys_dept ADD COLUMN leader VARCHAR(50) DEFAULT NULL");
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (971, 'unique-leader', '', '王唯一', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (972, 'dup-one', '', '李重名', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (973, 'dup-two', '', '李重名', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (974, 'disabled-leader', '', '赵停用', 0, 0)");
        jdbcTemplate.update("INSERT INTO sys_dept (id, name, leader, status, is_deleted) "
                + "VALUES (951, '研发部', '王唯一', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_dept (id, name, leader, status, is_deleted) "
                + "VALUES (952, '市场部', '李重名', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_dept (id, name, leader, status, is_deleted) "
                + "VALUES (953, '财务部', '查无此人', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_dept (id, name, leader, status, is_deleted) "
                + "VALUES (954, '人事部', '赵停用', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_dept (id, name, leader, status, is_deleted) "
                + "VALUES (955, '已删部门', '王唯一', 1, 1)");

        try {
            try (Connection connection = dataSource.getConnection()) {
                Context context = mock(Context.class);
                when(context.getConnection()).thenReturn(connection);
                new V134__DeptLeaderUserRef().migrate(context);
                new V134__DeptLeaderUserRef().migrate(context);
            }

            assertEquals(971L, jdbcTemplate.queryForObject(
                    "SELECT leader_user_id FROM sys_dept WHERE id = 951", Long.class));
            assertNull(jdbcTemplate.queryForObject("SELECT leader_user_id FROM sys_dept WHERE id = 952", Long.class),
                    "重名不得猜测回填");
            assertNull(jdbcTemplate.queryForObject("SELECT leader_user_id FROM sys_dept WHERE id = 953", Long.class),
                    "无匹配置空");
            assertNull(jdbcTemplate.queryForObject("SELECT leader_user_id FROM sys_dept WHERE id = 954", Long.class),
                    "仅停用同名视为无负责人");
            assertEquals(0, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                    + "WHERE LOWER(TABLE_NAME) = 'sys_dept' AND LOWER(COLUMN_NAME) = 'leader'"));
        } finally {
            jdbcTemplate.update("DELETE FROM sys_dept WHERE id IN (951, 952, 953, 954, 955)");
            jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (971, 972, 973, 974)");
        }
    }

    @Test
    void menuMaintenanceAcceptsButtonsOnlyUnderAPageWithPerms() throws Exception {
        int userPageId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/sysUser' AND type = 1", Integer.class);
        int systemRootId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system' AND parent_id = 0", Integer.class);

        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(1L, "admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"测试按钮\",\"parentId\":" + userPageId
                                + ",\"type\":2,\"path\":\"\",\"component\":\"\",\"perms\":\"system:user:test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE perms = 'system:user:test' AND type = 2"));
        jdbcTemplate.update("DELETE FROM sys_menu WHERE perms = 'system:user:test'");

        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(1L, "admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"按钮挂目录\",\"parentId\":" + systemRootId
                                + ",\"type\":2,\"path\":\"\",\"component\":\"\",\"perms\":\"system:user:test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("按钮必须挂在页面下"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_menu WHERE perms = 'system:user:test'"));

        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(1L, "admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"按钮缺标识\",\"parentId\":" + userPageId
                                + ",\"type\":2,\"path\":\"\",\"component\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("按钮权限标识不能为空"));
    }

    @Test
    void configurationMenuGrantsAuthorizeTheMatchingRoleAndUserOperations() throws Exception {
        int roleMenuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/sysRole'", Integer.class);
        int userMenuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/sysUser'", Integer.class);
        int menuAdminMenuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/sysMenu'", Integer.class);
        int processTypeMenuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/processSet/processType'", Integer.class);
        int systemRootId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system' AND parent_id = 0", Integer.class);
        int roleAssignAuthId = buttonId("system:role:assignAuth");
        int userAssignRoleId = buttonId("system:user:assignRole");
        int menuAddId = buttonId("system:menu:add");
        int menuEditId = buttonId("system:menu:edit");
        int menuRemoveId = buttonId("system:menu:remove");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, is_deleted) VALUES (101, '角色页权限', 0)");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, data_scope, is_deleted) VALUES (102, '用户页权限', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, is_deleted) VALUES (103, '菜单页权限', 0)");
        // 固定 id 先把自序列拨到高位：种子授予行数会随迁移增长，不再保证落在低位
        // （V139 考勤菜单补授后越过 100 行，原 101 起的固定 id 与种子行相撞）。
        jdbcTemplate.execute("ALTER TABLE sys_role_menu ALTER COLUMN id RESTART WITH 2000");
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1001, 101, ?, 0)", roleMenuId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1002, 102, ?, 0)", userMenuId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1003, 103, ?, 0)", menuAdminMenuId);
        jdbcTemplate.update(
                "INSERT INTO sys_menu (id, parent_id, name, type, path, status, is_deleted) VALUES (1000, ?, '角色新增按钮', 2, '', 1, 0)",
                roleMenuId);
        jdbcTemplate.update(
                "INSERT INTO sys_menu (id, parent_id, name, type, path, component, status, is_deleted) VALUES (900, 0, '办事', 0, '/work', 'Layout', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_menu (id, parent_id, name, type, path, component, status, is_deleted) VALUES (901, 900, '办事设置', 1, 'settings', 'system/settings/list', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_menu (id, parent_id, name, type, path, status, is_deleted) VALUES (902, 0, '坏类型', 3, 'badType', 1, 0)");
        jdbcTemplate.execute("ALTER TABLE sys_user_role ALTER COLUMN id RESTART WITH 2000");
        jdbcTemplate.update(
                "INSERT INTO sys_user_role (id, role_id, user_id, is_deleted) VALUES (1001, 101, 2, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user_role (id, role_id, user_id, is_deleted) VALUES (1002, 102, 3, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user_role (id, role_id, user_id, is_deleted) VALUES (1003, 103, 6, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, name, status, is_deleted) VALUES (3, 'user-manager', '', '用户管理员', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, name, status, is_deleted) VALUES (4, 'ordinary', '', '普通用户', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, name, status, is_deleted) VALUES (5, 'no-config', '', '无配置用户', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, name, status, is_deleted) VALUES (6, 'menu-manager', '', '菜单管理员', 1, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1004, 101, 1000, 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1005, 101, ?, 0)", roleAssignAuthId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1006, 102, ?, 0)", userAssignRoleId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1007, 103, ?, 0)", menuAddId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1008, 103, ?, 0)", menuEditId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1009, 103, ?, 0)", menuRemoveId);

        mockMvc.perform(get("/admin/system/sysRole/1/10")
                        .header("token", authTokens.token(1L, "admin")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/system/sysRole/1/10")
                        .header("token", authTokens.token(2L, "user")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/system/sysMenu/toAssign/1")
                        .header("token", authTokens.token(2L, "user")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", authTokens.token(2L, "user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":101,\"menuIdList\":[" + roleMenuId + "," + processTypeMenuId
                                + ",1000," + roleAssignAuthId + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + roleMenuId + " AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + processTypeMenuId + " AND is_deleted = 0"));
        // 按钮点可授予；不在提交里的旧授予随重提交被丢弃。
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = 1000 AND is_deleted = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = 901 AND is_deleted = 0"));
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", authTokens.token(2L, "user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":101,\"menuIdList\":[" + roleMenuId + "," + processTypeMenuId + ",1000,902]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只能授予配置菜单"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + roleMenuId + " AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + processTypeMenuId + " AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = 1000 AND is_deleted = 0"));
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", authTokens.token(2L, "user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":101,\"menuIdList\":[" + roleMenuId + "," + processTypeMenuId + ",902]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只能授予配置菜单"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + roleMenuId + " AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + processTypeMenuId + " AND is_deleted = 0"));
        mockMvc.perform(get("/admin/system/sysMenu/toAssign/1")
                        .header("token", authTokens.token(3L, "user-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", authTokens.token(3L, "user-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":101,\"menuIdList\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysMenu/toAssign/1")
                        .header("token", authTokens.token(5L, "no-config")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":101,\"menuIdList\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = 101 AND menu_id = " + roleMenuId + " AND is_deleted = 0"));
        mockMvc.perform(get("/admin/system/sysMenu/findNodes")
                        .header("token", authTokens.token(2L, "user")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysMenu/findNodes")
                        .header("token", authTokens.token(6L, "menu-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + menuAdminMenuId + ",\"name\":\"角色管理\",\"parentId\":" + systemRootId
                                + ",\"type\":1,\"path\":\"/system/sysRole\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        // 配置入口不能改成办事路径：保护路由的身份变更先于任何目录规则拒绝。
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + systemRootId + ",\"name\":\"系统管理\",\"parentId\":0,\"type\":0,\"path\":\"/work\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + systemRootId + " AND path = '/system' AND is_deleted = 0"));
        // 保护路由本身不能改名：换到受保护页面路径也仍是「不可重定义」。
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + systemRootId + ",\"name\":\"系统管理\",\"parentId\":0,\"type\":0,\"path\":\"/system/sysUser\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + systemRootId + " AND path = '/system' AND is_deleted = 0"));
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + systemRootId
                                + ",\"name\":\"系统管理\",\"parentId\":0,\"type\":0,\"path\":\"/system\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + systemRootId + " AND status = 1 AND is_deleted = 0"));
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + menuAdminMenuId + ",\"name\":\"菜单管理\",\"parentId\":" + systemRootId
                                + ",\"type\":1,\"path\":\"/system/sysMenu\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + menuAdminMenuId + " AND status = 1 AND is_deleted = 0"));
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"角色管理\",\"parentId\":" + systemRootId
                                + ",\"type\":1,\"path\":\"/system/sysRole\",\"component\":\"system/sysRole/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单路由不可重定义"));
        mockMvc.perform(delete("/admin/system/sysMenu/remove/" + menuAdminMenuId)
                        .header("token", authTokens.token(6L, "menu-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("配置菜单入口不能删除"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + menuAdminMenuId + " AND is_deleted = 0"));
        // 未授权的判据用良构请求体：畸形体会在校验期就 201 返回，那样这条用例就不再证明 gate 拦住了谁（ADR 0034）。
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"审计\",\"parentId\":" + systemRootId
                                + ",\"type\":1,\"path\":\"audit\",\"component\":\"system/audit/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        // 祖先不存在的目录不是后台菜单：type 合法且体良构，save 以「只能维护配置菜单」拒绝。
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"孤儿页\",\"parentId\":999999,\"type\":1,\"path\":\"orphanChild\","
                                + "\"component\":\"system/audit/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只能维护配置菜单"));
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + menuAdminMenuId + ",\"name\":\"菜单管理\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        // 顺序契约：校验先于配置 gate，所以空体对未授权用户也是字段文案的 201（ADR 0034）。
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单名称不能为空；路由地址不能为空；上级菜单不能为空；菜单类型不能为空"));
        // 目录转菜单页而不发 component：请求为空即沿用旧行，service 按落库形状判（ADR 0036）。
        jdbcTemplate.update(
                "INSERT INTO sys_menu (id, parent_id, name, type, path, component, status, is_deleted) VALUES (1001, ?, '报表目录', 0, 'reports', '', 1, 0)",
                systemRootId);
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", authTokens.token(6L, "menu-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1001,\"parentId\":" + systemRootId
                                + ",\"type\":1,\"name\":\"报表页\",\"path\":\"reports\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("类型为菜单时组件路径不能为空"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = 1001 AND type = 0 AND is_deleted = 0"));
        mockMvc.perform(delete("/admin/system/sysMenu/remove/999")
                        .header("token", authTokens.token(5L, "no-config")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysRole/toAssign/4")
                        .header("token", authTokens.token(2L, "user")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/system/sysRole/doAssign")
                        .header("token", authTokens.token(2L, "user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":4,\"roleIdList\":[101]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(get("/admin/system/sysRole/1/10")
                        .header("token", authTokens.token(3L, "user-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysRole/toAssign/4")
                        .header("token", authTokens.token(3L, "user-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/sysRole/doAssign")
                        .header("token", authTokens.token(3L, "user-manager"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":4,\"roleIdList\":[101]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/system/sysRole/findAll")
                        .header("token", authTokens.token(3L, "user-manager")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysRole/1/10")
                        .header("token", authTokens.token(5L, "no-config")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/sysRole/toAssign/4")
                        .header("token", authTokens.token(5L, "no-config")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/system/sysRole/doAssign")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":4,\"roleIdList\":[101]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role WHERE user_id = 5"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user_role WHERE user_id = 4 AND role_id = 101"));
        mockMvc.perform(get("/admin/system/sysRole/1/10")
                        .header("token", authTokens.token(4L, "ordinary")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        jdbcTemplate.update("DELETE FROM sys_menu WHERE id IN (1000, 900, 901, 902, 1001)");
    }

    @Test
    void sysRoleBatchRemoveRejectsAnEmptyIdListAfterTheGate() throws Exception {
        int roleMenuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = '/system/sysRole'", Integer.class);
        int roleRemoveId = buttonId("system:role:remove");
        // 固定 id 先把自序列拨到高位：种子授予行数会随迁移增长（V139 后越过 100 行），
        // 低位固定 id 会与种子行相撞。
        jdbcTemplate.execute("ALTER TABLE sys_role_menu ALTER COLUMN id RESTART WITH 2000");
        jdbcTemplate.execute("ALTER TABLE sys_user_role ALTER COLUMN id RESTART WITH 2000");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, is_deleted) VALUES (101, '角色页权限', 0)");
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1001, 101, ?, 0)", roleMenuId);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (id, role_id, menu_id, is_deleted) VALUES (1002, 101, ?, 0)", roleRemoveId);
        jdbcTemplate.update(
                "INSERT INTO sys_user_role (id, role_id, user_id, is_deleted) VALUES (1001, 101, 2, 0)");

        // 授予用户：空列表不是幂等无操作，由 service 明确拒绝并给出命名文案（#156，ADR 0040）。
        mockMvc.perform(delete("/admin/system/sysRole/batchRemove")
                        .header("token", authTokens.token(2L, "user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("删除列表不能为空"));

        // gate 先于 service：未授予用户提交空列表仍是 205，不冒充校验文案（ADR 0034 顺序）。
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, name, status, is_deleted) VALUES (5, 'no-config', '', '无配置用户', 1, 0)");
        mockMvc.perform(delete("/admin/system/sysRole/batchRemove")
                        .header("token", authTokens.token(5L, "no-config"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void v152HardensIndexesColumnWidthsApproverRuleNotNullAndTimeDefaultsIdempotently() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '152' AND success = TRUE"));

        // 新增关键索引及列序
        assertIndexColumns("oa_process_record", "idx_oa_process_record_process",
                List.of("process_id", "action_type", "create_time"));
        assertIndexColumns("sys_oper_log", "idx_sys_oper_log_dept_id_create_time",
                List.of("dept_id", "create_time"));
        assertIndexColumns("sys_login_log", "idx_sys_login_log_user_id_create_time",
                List.of("user_id", "create_time"));
        assertIndexColumns("sys_login_log", "idx_sys_login_log_dept_id_create_time",
                List.of("dept_id", "create_time"));
        assertIndexColumns("sys_role_menu", "idx_sys_role_menu_role", List.of("role_id", "is_deleted"));
        assertIndexColumns("sys_role_menu", "idx_sys_role_menu_menu", List.of("menu_id", "is_deleted"));
        assertIndexColumns("sys_user_role", "idx_sys_user_role_user", List.of("user_id", "is_deleted"));
        assertIndexColumns("sys_user_role", "idx_sys_user_role_role", List.of("role_id", "is_deleted"));
        assertIndexColumns("sys_user_post", "idx_sys_user_post_user", List.of("user_id", "is_deleted"));
        assertIndexColumns("sys_user_post", "idx_sys_user_post_post", List.of("post_id", "is_deleted"));
        assertIndexColumns("sys_role_dept", "idx_sys_role_dept_role", List.of("role_id", "is_deleted"));

        // 冗余索引已清理
        assertEquals(0, indexCount("oa_notice_image", "idx_oa_notice_image_notice"));
        assertEquals(0, indexCount("kb_image", "idx_kb_image_doc"));
        assertEquals(0, indexCount("sys_oper_log", "idx_sys_oper_log_dept_id"));
        assertEquals(0, indexCount("sys_login_log", "idx_sys_login_log_user_id"));
        assertEquals(0, indexCount("sys_login_log", "idx_sys_login_log_dept_id"));

        // 加签名单列宽至少容纳 50 人（50 * 20 + 49 + 前后缀 = 1053，拓宽至 2000）
        assertTrue(columnSize("oa_process", "description") >= 2000);
        assertTrue(columnSize("oa_process_record", "target_user_name") >= 2000);

        // V135 必填列 NOT NULL（target_id 仍可空）且唯一索引可靠
        assertEquals("NO", columnNullable("oa_process_approver_rule", "process_template_id"));
        assertEquals("NO", columnNullable("oa_process_approver_rule", "task_definition_key"));
        assertEquals("NO", columnNullable("oa_process_approver_rule", "source_type"));
        assertEquals("YES", columnNullable("oa_process_approver_rule", "target_id"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type) "
                        + "VALUES (NULL, 't1', 'DEPT_LEADER')"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type) "
                        + "VALUES (9999, NULL, 'DEPT_LEADER')"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type) "
                        + "VALUES (9999, 't1', NULL)"));

        // V2 / V3 / V110 / V135 / V138 / V149 时间列默认值就位
        for (String[] tableCol : List.of(
                new String[]{"oa_attachment", "update_time"},
                new String[]{"oa_process_cc_rule", "update_time"},
                new String[]{"oa_process_cc", "update_time"},
                new String[]{"sys_dept", "create_time"},
                new String[]{"sys_dept", "update_time"},
                new String[]{"sys_post", "create_time"},
                new String[]{"sys_post", "update_time"},
                new String[]{"sys_user_post", "create_time"},
                new String[]{"sys_user_post", "update_time"},
                new String[]{"sys_role_dept", "create_time"},
                new String[]{"sys_role_dept", "update_time"},
                new String[]{"oa_process_approver_rule", "create_time"},
                new String[]{"oa_process_approver_rule", "update_time"},
                new String[]{"oa_business_template", "create_time"},
                new String[]{"oa_business_template", "update_time"},
                new String[]{"kb_space", "create_time"},
                new String[]{"kb_space", "update_time"},
                new String[]{"kb_space_member", "create_time"},
                new String[]{"kb_space_member", "update_time"},
                new String[]{"kb_doc", "create_time"},
                new String[]{"kb_doc", "update_time"},
                new String[]{"kb_doc_member", "create_time"},
                new String[]{"kb_doc_member", "update_time"},
                new String[]{"kb_image", "create_time"},
                new String[]{"kb_image", "update_time"})) {
            assertTrue(hasColumnDefault(tableCol[0], tableCol[1]),
                    tableCol[0] + "." + tableCol[1] + " 缺少默认时间");
        }

        // 模拟老库遗留冗余索引后重放 V152：应自动清理且重放幂等
        jdbcTemplate.execute("CREATE INDEX idx_sys_oper_log_dept_id ON sys_oper_log (dept_id)");
        jdbcTemplate.execute("CREATE INDEX idx_kb_image_doc ON kb_image (doc_id)");
        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V152__SchemaIndexesConstraintsAndDefaults().migrate(context);
            new V152__SchemaIndexesConstraintsAndDefaults().migrate(context);
        }
        assertEquals(0, indexCount("sys_oper_log", "idx_sys_oper_log_dept_id"));
        assertEquals(0, indexCount("kb_image", "idx_kb_image_doc"));
    }

    @Test
    void v154EnforcesOvertimeCreditSlotUniquenessAndIsIdempotent() throws Exception {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '154' AND success = TRUE"));
        assertEquals(1, count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(TABLE_NAME) = 'attendance_leave_type' "
                + "AND LOWER(COLUMN_NAME) = 'overtime_credit_slot'"));
        assertEquals(1, indexCount("attendance_leave_type",
                "uk_attendance_leave_type_overtime_credit_slot"));
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_type "
                + "WHERE overtime_credit_slot = 1 AND is_deleted = 0"));

        // 唯一槽位禁止两个活跃行同时占 1，但允许多个 NULL 存在。
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO attendance_leave_type (name, balance_required, overtime_credit, "
                        + "overtime_credit_slot, status, sort_no, is_deleted) "
                        + "VALUES ('并发冲突测试', 1, 1, 1, 1, 0, 0)"));

        try (Connection connection = dataSource.getConnection()) {
            Context context = mock(Context.class);
            when(context.getConnection()).thenReturn(connection);
            new V154__AttendanceLeaveTypeOvertimeCreditSlot().migrate(context);
            new V154__AttendanceLeaveTypeOvertimeCreditSlot().migrate(context);
        }
        assertEquals(1, indexCount("attendance_leave_type",
                "uk_attendance_leave_type_overtime_credit_slot"));
    }
    @Test
    void v177ProcessExceptionOpenUniqueKeyRejectsDuplicateOpenRowsIdempotently() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '177' AND success = TRUE"));
        assertEquals(1, indexCount("oa_process_exception", "uk_oa_process_exception_open"));
        assertIndexColumns("oa_process_exception", "uk_oa_process_exception_open", List.of("open_key"));

        // 发起阻断（process_id 为 NULL）同一申请人+模板+阶段+节点只允许一条 OPEN。
        jdbcTemplate.update("INSERT INTO oa_process_exception "
                + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                + "VALUES (NULL, 2, 10, 'START', 'node_1', 'OPEN')");
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_exception "
                        + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                        + "VALUES (NULL, 2, 10, 'START', 'node_1', 'OPEN')"));
        // RESOLVED 行与不同节点/审批不受唯一键限制。
        jdbcTemplate.update("INSERT INTO oa_process_exception "
                + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                + "VALUES (NULL, 2, 10, 'START', 'node_1', 'RESOLVED')");
        jdbcTemplate.update("INSERT INTO oa_process_exception "
                + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                + "VALUES (NULL, 2, 10, 'START', 'node_2', 'OPEN')");

        // 中途阻断按 process_id+阶段+节点唯一。
        jdbcTemplate.update("INSERT INTO oa_process_exception "
                + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                + "VALUES (99, 2, 10, 'MIDWAY', 'node_1', 'OPEN')");
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO oa_process_exception "
                        + "(process_id, applicant_id, process_template_id, phase, node_id, status) "
                        + "VALUES (99, 2, 10, 'MIDWAY', 'node_1', 'OPEN')"));

        jdbcTemplate.update("DELETE FROM oa_process_exception WHERE process_id = 99 "
                + "OR node_id IN ('node_1', 'node_2')");
    }

    @Test
    void v178AddsReassignActionIndexForPagedTrailQuery() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '178' AND success = TRUE"));
        assertIndexColumns("oa_process_record", "idx_oa_process_record_action",
                List.of("action_type", "id"));
    }

    @Test
    void v179AddsInProgressScopeIndexForPagedExceptionScan() {
        assertEquals(1, count("SELECT COUNT(*) FROM flyway_schema_history "
                + "WHERE version = '179' AND success = TRUE"));
        assertIndexColumns("oa_process", "idx_oa_process_status_id",
                List.of("is_deleted", "status", "id"));
    }

    private void assertIndexColumns(String table, String indexName, List<String> expectedColumns) {
        assertEquals(1, indexCount(table, indexName), "缺少索引: " + table + "." + indexName);
        List<String> actual = jdbcTemplate.queryForList(
                "SELECT LOWER(COLUMN_NAME) FROM INFORMATION_SCHEMA.INDEX_COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = ? AND LOWER(INDEX_NAME) = ? "
                        + "ORDER BY ORDINAL_POSITION",
                String.class, table, indexName);
        assertEquals(expectedColumns, actual, "索引列序不匹配: " + indexName);
    }

    private int indexCount(String table, String indexName) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                        + "WHERE LOWER(TABLE_NAME) = ? AND LOWER(INDEX_NAME) = ?",
                Integer.class, table, indexName);
        return n == null ? 0 : n;
    }

    private long columnSize(String table, String column) {
        Long size = jdbcTemplate.queryForObject(
                "SELECT CHARACTER_MAXIMUM_LENGTH FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = ? AND LOWER(COLUMN_NAME) = ?",
                Long.class, table, column);
        return size == null ? 0L : size;
    }

    private String columnNullable(String table, String column) {
        return jdbcTemplate.queryForObject(
                "SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = ? AND LOWER(COLUMN_NAME) = ?",
                String.class, table, column);
    }

    private boolean hasColumnDefault(String table, String column) {
        String def = jdbcTemplate.queryForObject(
                "SELECT COLUMN_DEFAULT FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE LOWER(TABLE_NAME) = ? AND LOWER(COLUMN_NAME) = ?",
                String.class, table, column);
        return def != null && !def.isBlank();
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }

    private int buttonId(String permission) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                Integer.class,
                permission);
    }

    private List<String> tableNames() throws SQLException {
        List<String> names = new ArrayList<>();
        try (var connection = dataSource.getConnection();
             ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                String tableName = tables.getString("TABLE_NAME");
                if (tableName != null) {
                    names.add(tableName.toUpperCase(Locale.ROOT));
                }
            }
        }
        return names;
    }
}
