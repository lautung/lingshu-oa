package com.lautung.lingshu.oa.db;

import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 PostgreSQL 上的大小写不敏感关键字筛选合同（#639 review）：MySQL 默认排序规则使 LIKE
 * 大小写不敏感，PostgreSQL 的 LIKE 区分大小写，所有列表搜索统一用
 * {@code LOWER(col) LIKE LOWER(CONCAT('%', param, '%'))} 对齐旧语义。
 *
 * <p>覆盖补齐的大小写检索入口（用户、角色成员、角色名、岗位、登录/操作日志、配置、字典）
 * 与考勤主数据列表；同时断言未命中返回零行、空条件保持不过滤。
 */
@PostgresDbIntegrationTest
class PostgresCaseInsensitiveSearchDbIntegration {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_case_search_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'PGCS%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'PGCS%') "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'PGCS%')");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'PGCS%')");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'PGCS%') "
                + "OR post_id IN (SELECT id FROM sys_post WHERE post_code LIKE 'PGCS%')");
        jdbcTemplate.update("DELETE FROM sys_dict_data WHERE dict_type = 'pgcs_dict_type'");
        jdbcTemplate.update("DELETE FROM sys_dict_type WHERE dict_type = 'pgcs_dict_type'");
        jdbcTemplate.update("DELETE FROM sys_config WHERE config_key LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM attendance_group WHERE name LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM attendance_shift WHERE name LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM attendance_leave_type WHERE name LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM attendance_holiday WHERE name LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'PGCS%'");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 'PGCS%'");
    }

    @Test
    void userRolePostRoleMemberAndRoleNameFiltersMatchIgnoringCase() throws Exception {
        String token = adminToken();
        jdbcTemplate.update("INSERT INTO sys_user (username, password, name, phone, status, is_deleted) "
                + "VALUES ('PGCS_UserOne', '', 'PGCS姓名一', '13900000001', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_user (username, password, name, phone, status, is_deleted) "
                + "VALUES ('PGCS_RoleMember', '', 'PGCS成员姓名', '13900000002', 1, 0)");
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'PGCS_RoleMember' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO sys_role (role_name, role_code, data_scope, is_deleted) "
                + "VALUES ('PGCS角色Name', 'PGCS_Role', 1, 0)");
        long roleId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = 'PGCS_Role' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                memberId, roleId);
        jdbcTemplate.update("INSERT INTO sys_post (post_code, name, sort_value, status, is_deleted) "
                + "VALUES ('PGCS_Post', 'PGCS岗位', 90, 1, 0)");

        // 用户列表：username LIKE 大小写不敏感；未命中零行；空条件保持不过滤。
        mockMvc.perform(get("/admin/system/sysUser/1/20").header("token", token)
                        .param("keyword", "pgcs_userone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("PGCS_UserOne"));
        mockMvc.perform(get("/admin/system/sysUser/1/20").header("token", token)
                        .param("keyword", "pgcs_no_such_user"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysUser/1/20").header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(4));

        // 角色侧成员筛选：username / name / phone 任一命中，均大小写不敏感。
        mockMvc.perform(get("/admin/system/sysRole/{id}/users", roleId).header("token", token)
                        .param("assigned", "true").param("keyword", "pgcs_rolemember"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) memberId));
        mockMvc.perform(get("/admin/system/sysRole/{id}/users", roleId).header("token", token)
                        .param("assigned", "true").param("keyword", "pgcs成员姓名"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) memberId));
        mockMvc.perform(get("/admin/system/sysRole/{id}/users", roleId).header("token", token)
                        .param("assigned", "true").param("keyword", "13900000002"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/sysRole/{id}/users", roleId).header("token", token)
                        .param("assigned", "true").param("keyword", "pgcs_no_such_member"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysRole/{id}/users", roleId).header("token", token)
                        .param("assigned", "true").param("keyword", "   "))
                .andExpect(jsonPath("$.data.total").value(1));

        // 角色分页：角色名 LIKE 大小写不敏感。
        mockMvc.perform(get("/admin/system/sysRole/1/20").header("token", token)
                        .param("roleName", "pgcs角色name"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].roleCode").value("PGCS_Role"));
        mockMvc.perform(get("/admin/system/sysRole/1/20").header("token", token)
                        .param("roleName", "pgcs_no_such_role"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysRole/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(4));

        // 岗位分页：编码与名称 LIKE 均大小写不敏感。
        mockMvc.perform(get("/admin/system/sysPost/1/20").header("token", token)
                        .param("postCode", "pgcs_post"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].postCode").value("PGCS_Post"));
        mockMvc.perform(get("/admin/system/sysPost/1/20").header("token", token)
                        .param("name", "pgcs岗位"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/sysPost/1/20").header("token", token)
                        .param("postCode", "pgcs_no_such_post"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysPost/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));
    }

    @Test
    void auditConfigDictAndAttendanceFiltersMatchIgnoringCase() throws Exception {
        String token = adminToken();
        jdbcTemplate.update("INSERT INTO sys_login_log (username, user_id, dept_id, ip, browser, os, "
                        + "status, msg, create_time) VALUES ('PGCS_LogUser', 1, NULL, '2001:DB8::PGCS', "
                        + "'Chrome', 'Windows', 0, NULL, '2026-02-01 10:00:00')");
        jdbcTemplate.update("INSERT INTO sys_oper_log (title, business_type, method, request_method, "
                        + "oper_id, oper_name, oper_url, oper_ip, result_code, result_message, status, "
                        + "cost_time, create_time) VALUES ('PGCS操作Title', 1, 'm', 'GET', 1, 'PGCS_Oper', "
                        + "'/pgcs', '127.0.0.1', 200, '成功', 0, 1, '2026-02-01 10:00:00')");
        jdbcTemplate.update("INSERT INTO sys_config (config_key, config_value, config_name, value_type, "
                + "builtin, is_deleted) VALUES ('PGCS_Config_Key', 'v', 'PGCS配置名称', 'string', 0, 0)");
        jdbcTemplate.update("INSERT INTO sys_dict_type (dict_name, dict_type, status, is_deleted) "
                + "VALUES ('PGCS字典类型', 'pgcs_dict_type', 1, 0)");
        jdbcTemplate.update("INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, sort_value, "
                + "status, is_deleted) VALUES ('pgcs_dict_type', 'PGCS字典标签', 'pgcs_val', 0, 1, 0)");
        jdbcTemplate.update("INSERT INTO attendance_holiday (holiday_date, name, day_type) "
                + "VALUES (DATE '2031-06-01', 'PGCS节假日', 1)");
        jdbcTemplate.update("INSERT INTO attendance_leave_type (name, status, sort_no, is_deleted) "
                + "VALUES ('PGCS假期', 1, 99, 0)");
        jdbcTemplate.update("INSERT INTO attendance_shift (name, start_time, end_time, is_deleted) "
                + "VALUES ('PGCS班次', TIME '09:00:00', TIME '18:00:00', 0)");
        long shiftId = jdbcTemplate.queryForObject(
                "SELECT id FROM attendance_shift WHERE name = 'PGCS班次' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO attendance_group (name, shift_id, workdays, is_deleted) "
                + "VALUES ('PGCS考勤组', ?, '1,2,3,4,5', 0)", shiftId);

        // 登录日志：username / ip 大小写不敏感。
        mockMvc.perform(get("/admin/system/sysLoginLog/1/20").header("token", token)
                        .param("username", "pgcs_loguser"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/sysLoginLog/1/20").header("token", token)
                        .param("ip", "2001:db8::pgcs"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/sysLoginLog/1/20").header("token", token)
                        .param("username", "pgcs_no_such_login"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysLoginLog/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));

        // 操作日志：oper_name / title 大小写不敏感。
        mockMvc.perform(get("/admin/system/sysOperLog/1/20").header("token", token)
                        .param("operName", "pgcs_oper"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].operName").value("PGCS_Oper"));
        mockMvc.perform(get("/admin/system/sysOperLog/1/20").header("token", token)
                        .param("title", "pgcs操作title"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/sysOperLog/1/20").header("token", token)
                        .param("title", "pgcs_no_such_oper"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/sysOperLog/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));

        // 参数设置：config_key / config_name 大小写不敏感。
        mockMvc.perform(get("/admin/system/config/1/20").header("token", token)
                        .param("configKey", "pgcs_config_key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].configKey").value("PGCS_Config_Key"));
        mockMvc.perform(get("/admin/system/config/1/20").header("token", token)
                        .param("configName", "pgcs配置名称"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/config/1/20").header("token", token)
                        .param("configKey", "pgcs_no_such_config"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/config/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(2));

        // 字典类型与字典数据：名称/编码/标签大小写不敏感。
        mockMvc.perform(get("/admin/system/dict/type/1/20").header("token", token)
                        .param("dictName", "pgcs字典类型"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].dictType").value("pgcs_dict_type"));
        mockMvc.perform(get("/admin/system/dict/type/1/20").header("token", token)
                        .param("dictType", "PGCS_DICT_TYPE"))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/system/dict/type/1/20").header("token", token)
                        .param("dictName", "pgcs_no_such_dict"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/dict/type/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(7));
        mockMvc.perform(get("/admin/system/dict/data/1/20").header("token", token)
                        .param("dictType", "pgcs_dict_type").param("dictLabel", "pgcs字典标签"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].dictValue").value("pgcs_val"));
        mockMvc.perform(get("/admin/system/dict/data/1/20").header("token", token)
                        .param("dictType", "pgcs_dict_type").param("dictLabel", "pgcs_no_such_label"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/system/dict/data/1/20").header("token", token)
                        .param("dictType", "pgcs_dict_type"))
                .andExpect(jsonPath("$.data.total").value(1));

        // 考勤主数据：节假日/假期类型/班次/组名称大小写不敏感，假期类型保留 trim 语义。
        mockMvc.perform(get("/admin/attendance/holiday/1/20").header("token", token)
                        .param("name", "pgcs节假日"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/holiday/1/20").header("token", token)
                        .param("name", "pgcs_no_such_holiday"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/attendance/holiday/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/leave-type/1/20").header("token", token)
                        .param("name", "  pgcs假期  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/leave-type/1/20").header("token", token)
                        .param("name", "pgcs_no_such_leave_type"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/attendance/leave-type/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(6));
        mockMvc.perform(get("/admin/attendance/shift/1/20").header("token", token)
                        .param("name", "pgcs班次"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/shift/1/20").header("token", token)
                        .param("name", "pgcs_no_such_shift"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/attendance/shift/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/group/1/20").header("token", token)
                        .param("name", "pgcs考勤组"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/attendance/group/1/20").header("token", token)
                        .param("name", "pgcs_no_such_group"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/attendance/group/1/20").header("token", token))
                .andExpect(jsonPath("$.data.total").value(1));
    }

    private String adminToken() {
        return PostgresTestFixtures.adminToken(authTokens);
    }
}
