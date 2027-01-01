package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 访问拒绝与权限生效边界在真实 PostgreSQL 上的 HTTP 合同（#639 T02）：部门调整及数据范围、
 * 撤权后的页面/按钮门禁、禁用用户、改密重置密码后的会话失效。
 */
@PostgresDbIntegrationTest
class PostgresAccessControlDbIntegration {

    private static final String PLAIN_PASSWORD = "111111";
    private static final Timestamp BACKDATED = Timestamp.valueOf(LocalDateTime.of(2020, 1, 1, 0, 0));

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_access_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'pgac_%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'pgac_%') "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'pgac_%')");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'pgac_%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'pgac_%'");
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'pgac_%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'PGAC%'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name LIKE 'pgac_%'");
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username LIKE 'pgac_%'");
    }

    @Test
    void movingDepartmentRecalculatesSubtreeAndChangesUserDeptFilter() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);

        createDept(adminToken, 0, "PGAC部门A");
        long a = deptId("PGAC部门A");
        createDept(adminToken, a, "PGAC部门B");
        long b = deptId("PGAC部门B");
        createDept(adminToken, b, "PGAC部门C");
        long c = deptId("PGAC部门C");
        createDept(adminToken, 0, "PGAC部门D");
        long d = deptId("PGAC部门D");

        saveUser(adminToken, "pgac_ua", a);
        saveUser(adminToken, "pgac_ub", b);
        saveUser(adminToken, "pgac_uc", c);
        saveUser(adminToken, "pgac_ud", d);

        // 移动 B 到 D 下：B 与整棵子树（C）的 ancestors 同步重算；A 分支不变。
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + b + ",\"parentId\":" + d + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(",0," + d + "," + b + ",", ancestors(b));
        assertEquals(",0," + d + "," + b + "," + c + ",", ancestors(c));
        assertEquals(",0," + a + ",", ancestors(a));
        assertEquals(d, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM sys_dept WHERE id = ?", Long.class, b));

        // 部门过滤按新树生效：D 子树含 uB/uC/uD，A 只剩 uA；用户 dept_id 本身不被移动改写。
        mockMvc.perform(get("/admin/system/sysUser/1/50")
                        .param("deptId", String.valueOf(d)).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records[*].username",
                        containsInAnyOrder("pgac_ub", "pgac_uc", "pgac_ud")));
        mockMvc.perform(get("/admin/system/sysUser/1/50")
                        .param("deptId", String.valueOf(a)).header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[*].username", containsInAnyOrder("pgac_ua")));

        // 移回顶层后子树再次重算。
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + b + ",\"parentId\":0}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(",0," + b + ",", ancestors(b));
        assertEquals(",0," + b + "," + c + ",", ancestors(c));
        mockMvc.perform(get("/admin/system/sysUser/1/50")
                        .param("deptId", String.valueOf(d)).header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[*].username", containsInAnyOrder("pgac_ud")));
        mockMvc.perform(get("/admin/system/sysUser/1/50")
                        .param("deptId", String.valueOf(b)).header("token", adminToken))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].username",
                        containsInAnyOrder("pgac_ub", "pgac_uc")));

        // 非法移动拒绝且不留下半截路径。
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + b + ",\"parentId\":" + c + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("不能把部门移动到自己的下级部门"));
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + b + ",\"parentId\":" + b + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("上级部门不能是自己"));
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + b + ",\"parentId\":999999}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("上级部门不存在"));
        assertEquals(",0," + b + ",", ancestors(b));
        assertEquals(",0," + b + "," + c + ",", ancestors(c));
    }

    @Test
    void revokingMenuGrantsAndRoleAssignmentDeniesAccessAndWritesNoSideEffects() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleId = createRole(adminToken, "pgac_role", "PGAC角色");
        long pageId = menuIdByPath("/system/sysDept");
        long addButtonId = menuIdByPerms("system:dept:add");
        long userId = saveUser(adminToken, "pgac_user", null);

        assignMenus(adminToken, roleId, pageId, addButtonId);
        assignRoles(adminToken, userId, roleId);

        String userToken = login("pgac_user", PLAIN_PASSWORD);
        mockMvc.perform(get("/admin/system/index/info").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.menus[*].path", hasItem("/system/sysDept")))
                .andExpect(jsonPath("$.data.permissions", hasItem("system:dept:add")));

        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        createDept(userToken, 0, "PGAC部门1");

        // 只撤回按钮点：页面仍可读，写被 205 拒绝且零落库、零新增操作日志；参数校验仍先于门禁。
        assignMenus(adminToken, roleId, pageId);
        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":0,\"name\":\"PGAC部门2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("部门名称不能为空"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_dept WHERE name = 'PGAC部门2'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_oper_log "
                + "WHERE oper_name = 'pgac_user' AND title = '部门·新增'"));

        // 全部撤回菜单授予：页面读与写都 205 拒绝；操作日志不增加。
        assignMenus(adminToken, roleId);
        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":0,\"name\":\"PGAC部门3\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_dept WHERE name = 'PGAC部门3'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_oper_log "
                + "WHERE oper_name = 'pgac_user' AND title = '部门·新增'"));

        // 只有按钮没有页面：读与写都拒绝（按钮点不构成后台权限）。
        assignMenus(adminToken, roleId, addButtonId);
        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":0,\"name\":\"PGAC部门4\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 恢复页面+按钮后放行；撤掉用户角色分配后再次拒绝。
        assignMenus(adminToken, roleId, pageId, addButtonId);
        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/sysRole/doAssign").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + userId + ",\"roleIdList\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(get("/admin/system/index/info").header("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.menus[*].path", org.hamcrest.Matchers.not(hasItem("/system/sysDept"))));
    }

    @Test
    void disablingUserDeniesTokenRefreshAndLoginUntilReenabled() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long userId = saveUser(adminToken, "pgac_disable", null);
        String loginBody = loginBody("pgac_disable", PLAIN_PASSWORD);
        String accessToken = JsonPath.read(loginBody, "$.data.token");
        String refreshToken = JsonPath.read(loginBody, "$.data.refreshToken");

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(put("/admin/system/sysUser/updateStatus/" + userId + "/0")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM sys_user WHERE id = ?", Integer.class, userId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Long.class, userId),
                "停用应推进 token_version 使旧会话永久失效");

        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.data.reason").value("ACCOUNT_DISABLED"));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pgac_disable\",\"password\":\"" + PLAIN_PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209))
                .andExpect(jsonPath("$.message").value("账号已停用"));

        // 重新启用：旧 Access/Refresh 不会复活（token_version 仍不匹配），新登录正常。
        mockMvc.perform(put("/admin/system/sysUser/updateStatus/" + userId + "/1")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM sys_user WHERE id = ?", Integer.class, userId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Long.class, userId));
        mockMvc.perform(get("/admin/system/index/info").header("token", accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));

        String freshToken = login("pgac_disable", PLAIN_PASSWORD);
        mockMvc.perform(get("/admin/system/index/info").header("token", freshToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void resettingPasswordRequiresSafeAuthAndRetiresOldSessions() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long userId = saveUser(adminToken, "pgac_reset", null);
        String oldLogin = loginBody("pgac_reset", PLAIN_PASSWORD);
        String oldAccess = JsonPath.read(oldLogin, "$.data.token");
        String oldRefresh = JsonPath.read(oldLogin, "$.data.refreshToken");

        // 未完成二级认证：210 且不改密、不推进 token_version、旧令牌仍有效。
        mockMvc.perform(post("/admin/system/sysUser/" + userId + "/resetPassword")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"654321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(210))
                .andExpect(jsonPath("$.data.reason").value("SAFE_AUTH_REQUIRED"));
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Long.class, userId));
        mockMvc.perform(get("/admin/system/index/info").header("token", oldAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/system/index/openSafe").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"" + PLAIN_PASSWORD + "\",\"service\":\"resetPwd\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.safe").value(true))
                .andExpect(jsonPath("$.data.service").value("resetPwd"));

        jdbcTemplate.update("UPDATE sys_user SET update_time = ? WHERE id = ?", BACKDATED, userId);
        String resetResponse = mockMvc.perform(post("/admin/system/sysUser/" + userId + "/resetPassword")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"654321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertFalse(resetResponse.contains("654321"), "响应不得回显新密码");

        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Long.class, userId));
        assertTrue(timestamp("sys_user", "update_time", userId).after(BACKDATED),
                "改密 SQL 的 CURRENT_TIMESTAMP 在 PG timestamp 列上应晚于回填值");

        mockMvc.perform(get("/admin/system/index/info").header("token", oldAccess))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + oldRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        // 操作者自己的会话不受影响。
        mockMvc.perform(get("/admin/system/index/info").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pgac_reset\",\"password\":\"" + PLAIN_PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        String freshToken = login("pgac_reset", "654321");
        mockMvc.perform(get("/admin/system/index/info").header("token", freshToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String operParam = jdbcTemplate.queryForObject(
                "SELECT oper_param FROM sys_oper_log WHERE oper_id = 1 "
                        + "AND title = '用户·重置密码' ORDER BY id DESC LIMIT 1", String.class);
        assertTrue(operParam.contains("***"), "操作日志参数应打码: " + operParam);
        assertFalse(operParam.contains("654321"), "操作日志不得回显明文密码: " + operParam);
    }

    private long saveUser(String token, String username, Long deptId) throws Exception {
        StringBuilder body = new StringBuilder("{\"username\":\"").append(username)
                .append("\",\"password\":\"").append(PLAIN_PASSWORD)
                .append("\",\"name\":\"").append(username).append("\",\"status\":1");
        if (deptId != null) {
            body.append(",\"deptId\":").append(deptId);
        }
        body.append("}");
        mockMvc.perform(post("/admin/system/sysUser/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, username);
    }

    private void createDept(String token, long parentId, String name) throws Exception {
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":" + parentId + ",\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private long createRole(String token, String roleCode, String roleName) throws Exception {
        mockMvc.perform(post("/admin/system/sysRole/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleName\":\"" + roleName + "\",\"roleCode\":\"" + roleCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = ? AND is_deleted = 0", Long.class, roleCode);
    }

    private void assignMenus(String token, long roleId, long... menuIds) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (long id : menuIds) {
            if (ids.length() > 0) {
                ids.append(',');
            }
            ids.append(id);
        }
        mockMvc.perform(post("/admin/system/sysMenu/doAssign").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":" + roleId + ",\"menuIdList\":[" + ids + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void assignRoles(String token, long userId, long... roleIds) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (long id : roleIds) {
            if (ids.length() > 0) {
                ids.append(',');
            }
            ids.append(id);
        }
        mockMvc.perform(post("/admin/system/sysRole/doAssign").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + userId + ",\"roleIdList\":[" + ids + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private String loginBody(String username, String password) throws Exception {
        return mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
    }

    private String login(String username, String password) throws Exception {
        return JsonPath.read(loginBody(username, password), "$.data.token");
    }

    private long deptId(String name) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_dept WHERE name = ? AND is_deleted = 0", Long.class, name);
    }

    private long menuIdByPath(String path) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND is_deleted = 0", Long.class, path);
    }

    private long menuIdByPerms(String perms) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND is_deleted = 0", Long.class, perms);
    }

    private String ancestors(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT ancestors FROM sys_dept WHERE id = ?", String.class, id);
    }

    private Timestamp timestamp(String table, String column, long id) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM " + table + " WHERE id = ?", Timestamp.class, id);
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
