package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 登录与组织权限域在真实 PostgreSQL 上的 HTTP 合同（#639 T02）：用户/部门/角色/菜单的增删改查、
 * 分页、唯一性、自增 id、审计字段与种子登录。
 */
@PostgresDbIntegrationTest
class PostgresIdentityDbIntegration {

    private static final String PLAIN_PASSWORD = "111111";
    private static final Timestamp BACKDATED = Timestamp.valueOf(LocalDateTime.of(2020, 1, 1, 0, 0));

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_identity_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SysUserService sysUserService;

    @AfterEach
    void cleanFixtures() {
        PostgresTestFixtures.cleanIdentityFixturesWithMenus(jdbcTemplate,
                "pgid_%", "pgid_%", "PGID%", "/system/pgid%", "pgid:%", "PGID%");
    }

    @Test
    void seededAdminLogsInAndReadsBackofficeOnPostgresBaseline() throws Exception {
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE version IN ('1', '2', '3') AND success = TRUE",
                Integer.class));

        String token = login("admin", PLAIN_PASSWORD);

        mockMvc.perform(get("/admin/system/index/info").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.roles[0]").value("super_admin"))
                .andExpect(jsonPath("$.data.name").value("管理员"));

        mockMvc.perform(get("/admin/system/sysUser/1/10").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void userCrudIdentityAuditPaginationAndUsernameUniqueness() throws Exception {
        String token = login("admin", PLAIN_PASSWORD);

        saveUser(token, "pgid_user1", "PGID用户一", "13800000001", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long firstId = userId("pgid_user1");

        saveUser(token, "pgid_user2", "PGID用户二", "13800000002", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long secondId = userId("pgid_user2");

        assertTrue(firstId > 2, "新用户 id 应接续 PostgreSQL identity 序列（种子最大 id=2）");
        assertEquals(firstId + 1, secondId,
                "MyBatis-Plus IdType.AUTO 应回填 PG identity 生成的连续主键");
        assertAuditColumnsPresent("sys_user", firstId);

        // 审计字段由应用时钟填充：改回旧时间后更新，create_time 不变、update_time 前进。
        backdate("sys_user", firstId);
        mockMvc.perform(put("/admin/system/sysUser/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + firstId + ",\"username\":\"pgid_user1\","
                                + "\"name\":\"PGID用户一改\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(BACKDATED, timestamp("sys_user", "create_time", firstId),
                "更新不应改写 create_time");
        assertTrue(timestamp("sys_user", "update_time", firstId).after(BACKDATED),
                "更新应由公共字段处理器刷新 update_time");

        mockMvc.perform(get("/admin/system/sysUser/get/" + firstId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(firstId))
                .andExpect(jsonPath("$.data.username").value("pgid_user1"))
                .andExpect(jsonPath("$.data.name").value("PGID用户一改"))
                .andExpect(jsonPath("$.data.createTime").exists());

        // 用户名唯一：重名新增在 PG 唯一索引与查重下都返回同一命名拒绝。
        saveUser(token, "pgid_user1", "重名", "13800000003", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户名已存在"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'pgid_user1'"));

        // 改名撞到其他用户同样拒绝，原用户名不变。
        mockMvc.perform(put("/admin/system/sysUser/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + secondId + ",\"username\":\"pgid_user1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户名已存在"));
        assertEquals("pgid_user2", string("SELECT username FROM sys_user WHERE id = ?", secondId));

        // 条件分页：关键字命中 3 行，按 1/2 与 2/2 翻页记录数正确且并集不重不漏。
        for (int i = 1; i <= 3; i++) {
            saveUser(token, "pgid_page" + i, "PGID分页" + i, null, null)
                    .andExpect(jsonPath("$.code").value(200));
        }
        List<String> pagedUsernames = new ArrayList<>();
        String page1 = mockMvc.perform(get("/admin/system/sysUser/1/2")
                        .param("keyword", "pgid_page").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        pagedUsernames.addAll(JsonPath.read(page1, "$.data.records[*].username"));
        String page2 = mockMvc.perform(get("/admin/system/sysUser/2/2")
                        .param("keyword", "pgid_page").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        pagedUsernames.addAll(JsonPath.read(page2, "$.data.records[*].username"));
        assertEquals(3, pagedUsernames.size());
        assertTrue(pagedUsernames.containsAll(List.of("pgid_page1", "pgid_page2", "pgid_page3")));

        // 唯一索引与软删的交互：软删时用户名置空释放唯一索引，同名可重建且新 id 继续前进。
        mockMvc.perform(delete("/admin/system/sysUser/remove/" + firstId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Map<String, Object> deletedRow = jdbcTemplate.queryForMap(
                "SELECT username, is_deleted FROM sys_user WHERE id = ?", firstId);
        assertNull(deletedRow.get("username"), "软删让位应把 username 置空（PG 唯一索引允许多个 NULL）");
        assertEquals(1, ((Number) deletedRow.get("is_deleted")).intValue());

        mockMvc.perform(get("/admin/system/sysUser/1/20")
                        .param("keyword", "pgid_user1").header("token", token))
                .andExpect(jsonPath("$.data.total").value(0));
        saveUser(token, "pgid_user1", "PGID用户重建", null, null)
                .andExpect(jsonPath("$.code").value(200));
        long recreatedId = userId("pgid_user1");
        assertTrue(recreatedId > firstId, "重建用户应使用新 identity，不复用软删行 id");
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'pgid_user1' AND is_deleted = 0"));
    }

    @Test
    void deptCrudTreeLeaderAuditAndDeleteProtection() throws Exception {
        String token = login("admin", PLAIN_PASSWORD);

        createDept(token, 0, "PGID根A", 20, null);
        long rootA = deptId("PGID根A");
        createDept(token, rootA, "PGID子A", 5, null);
        long childA = deptId("PGID子A");
        createDept(token, childA, "PGID孙A", 1, null);
        long grandchildA = deptId("PGID孙A");
        createDept(token, 0, "PGID根B", 1, null);
        long rootB = deptId("PGID根B");

        assertEquals(rootA + 1, childA, "部门 identity 主键应连续自增");
        assertEquals(childA + 1, grandchildA);
        assertEquals(",0," + rootA + ",", ancestors("sys_dept", rootA));
        assertEquals(",0," + rootA + "," + childA + ",", ancestors("sys_dept", childA));
        assertEquals(",0," + rootA + "," + childA + "," + grandchildA + ",", ancestors("sys_dept", grandchildA));
        assertAuditColumnsPresent("sys_dept", rootA);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM sys_dept WHERE id = ?", Integer.class, rootA),
                "新建部门默认启用");

        // 审计字段：更新后 create_time 不变、update_time 前进。
        backdate("sys_dept", rootA);
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + rootA + ",\"name\":\"PGID根A改\",\"sortValue\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(BACKDATED, timestamp("sys_dept", "create_time", rootA));
        assertTrue(timestamp("sys_dept", "update_time", rootA).after(BACKDATED));

        // 负责人显式设/清与省略保留。
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + rootA + ",\"leaderUserId\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT leader_user_id FROM sys_dept WHERE id = ?", Long.class, rootA));
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + rootA + ",\"sortValue\":21}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT leader_user_id FROM sys_dept WHERE id = ?", Long.class, rootA));
        mockMvc.perform(put("/admin/system/sysDept/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + rootA + ",\"leaderUserId\":null}"))
                .andExpect(jsonPath("$.code").value(200));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT leader_user_id FROM sys_dept WHERE id = ?", Long.class, rootA));

        // 树读取：根按 sortValue 升序，嵌套子节点与 ancestors 形状一致。
        String treeBody = mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> roots = JsonPath.read(treeBody, "$.data");
        List<Map<String, Object>> pgidRoots = roots.stream()
                .filter(node -> String.valueOf(node.get("name")).startsWith("PGID"))
                .toList();
        assertEquals(List.of("PGID根B", "PGID根A改"),
                pgidRoots.stream().map(node -> (String) node.get("name")).toList());
        Map<String, Object> childNode = onlyChild(pgidRoots.get(1), "PGID子A");
        assertEquals(childA, ((Number) childNode.get("id")).longValue());
        Map<String, Object> grandchildNode = onlyChild(childNode, "PGID孙A");
        assertEquals(grandchildA, ((Number) grandchildNode.get("id")).longValue());

        // 删除保护：有下级或用户都拒绝；无引用叶子删除成功并软删。
        mockMvc.perform(delete("/admin/system/sysDept/remove/" + rootA).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该部门存在下级部门，不允许删除"));
        mockMvc.perform(delete("/admin/system/sysDept/remove/" + grandchildA).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_dept WHERE id = " + grandchildA + " AND is_deleted = 1"));
        saveUser(token, "pgid_dept_user", "PGID部门用户", null, childA)
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/admin/system/sysDept/remove/" + childA).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该部门存在用户，不允许删除"));
        mockMvc.perform(delete("/admin/system/sysDept/remove/999999").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("部门不存在"));
    }

    @Test
    void roleCrudPaginationDataScopeAndDeleteReclaimsRelations() throws Exception {
        String token = login("admin", PLAIN_PASSWORD);

        createDept(token, 0, "PGID角色部门1", 1, null);
        createDept(token, 0, "PGID角色部门2", 2, null);
        long dept1 = deptId("PGID角色部门1");
        long dept2 = deptId("PGID角色部门2");

        mockMvc.perform(post("/admin/system/sysRole/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleName\":\"PGID角色1\",\"roleCode\":\"pgid_role1\","
                                + "\"description\":\"PG 测试角色\",\"dataScope\":2,"
                                + "\"deptIds\":[" + dept1 + "," + dept2 + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long roleId = roleId("pgid_role1");

        assertTrue(roleId > 3, "新角色 id 应接续种子角色序列");
        assertAuditColumnsPresent("sys_role", roleId);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT data_scope FROM sys_role WHERE id = ?", Integer.class, roleId));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_dept WHERE role_id = " + roleId
                + " AND is_deleted = 0 AND dept_id IN (" + dept1 + "," + dept2 + ")"));

        mockMvc.perform(get("/admin/system/sysRole/get/" + roleId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.roleCode").value("pgid_role1"))
                .andExpect(jsonPath("$.data.dataScope").value(2))
                .andExpect(jsonPath("$.data.deptIds", containsInAnyOrder((int) dept1, (int) dept2)));

        // 局部更新：只改名称保留 dataScope 2 与自定部门行；改档位清空；显式空列表清空。
        backdate("sys_role", roleId);
        mockMvc.perform(put("/admin/system/sysRole/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + roleId + ",\"roleName\":\"PGID角色1改\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(BACKDATED, timestamp("sys_role", "create_time", roleId));
        assertTrue(timestamp("sys_role", "update_time", roleId).after(BACKDATED));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT data_scope FROM sys_role WHERE id = ?", Integer.class, roleId));
        assertEquals(2, count("SELECT COUNT(*) FROM sys_role_dept WHERE role_id = " + roleId
                + " AND is_deleted = 0"));

        mockMvc.perform(put("/admin/system/sysRole/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + roleId + ",\"dataScope\":3}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_role_dept WHERE role_id = " + roleId
                + " AND is_deleted = 0"));

        // 角色分页：按角色名模糊筛选，total 与每页记录数正确。
        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/admin/system/sysRole/save").header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleName\":\"PGID分页" + i + "\",\"roleCode\":\"pgid_page" + i + "\"}"))
                    .andExpect(jsonPath("$.code").value(200));
        }
        mockMvc.perform(get("/admin/system/sysRole/1/2")
                        .param("roleName", "PGID分页").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records.length()").value(2));
        mockMvc.perform(get("/admin/system/sysRole/2/2")
                        .param("roleName", "PGID分页").header("token", token))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records.length()").value(1));

        // 删除角色回收用户-角色、角色-菜单与自定部门关系（逻辑删除）。
        saveUser(token, "pgid_role_user", "PGID角色用户", null, null)
                .andExpect(jsonPath("$.code").value(200));
        long userId = userId("pgid_role_user");
        long pageId = menuIdByPath("/system/sysMenu");
        mockMvc.perform(post("/admin/system/sysMenu/doAssign").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":" + roleId + ",\"menuIdList\":[" + pageId + "]}"))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/system/sysRole/doAssign").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + userId + ",\"roleIdList\":[" + roleId + "]}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(delete("/admin/system/sysRole/remove/" + roleId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE id = " + roleId + " AND is_deleted = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role WHERE role_id = " + roleId
                + " AND is_deleted = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = " + roleId
                + " AND is_deleted = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = " + roleId
                + " AND is_deleted = 1"));
        mockMvc.perform(get("/admin/system/sysRole/1/20")
                        .param("roleName", "PGID角色1改").header("token", token))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void menuCrudTreeButtonPermsUniquenessAndProtectedPath() throws Exception {
        String token = login("admin", PLAIN_PASSWORD);

        mockMvc.perform(post("/admin/system/sysMenu/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"PGID页面\",\"type\":1,"
                                + "\"path\":\"/system/pgidPage\",\"component\":\"system/pgid/index\","
                                + "\"sortValue\":60,\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long pageId = menuIdByPath("/system/pgidPage");
        assertAuditColumnsPresent("sys_menu", pageId);

        mockMvc.perform(post("/admin/system/sysMenu/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":" + pageId + ",\"name\":\"PGID按钮\",\"type\":2,"
                                + "\"perms\":\"pgid:menu:test\",\"path\":\"\",\"component\":\"\","
                                + "\"sortValue\":1,\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long buttonId = menuIdByPerms("pgid:menu:test");
        assertEquals(pageId + 1, buttonId, "菜单 identity 主键应连续自增");
        assertAuditColumnsPresent("sys_menu", buttonId);

        // 按钮权限标识唯一：另一个页面下重名按钮被 201 命名拒绝。
        mockMvc.perform(post("/admin/system/sysMenu/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"PGID页面二\",\"type\":1,"
                                + "\"path\":\"/system/pgidPage2\",\"component\":\"system/pgid/index2\","
                                + "\"status\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        long page2Id = menuIdByPath("/system/pgidPage2");
        mockMvc.perform(post("/admin/system/sysMenu/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":" + page2Id + ",\"name\":\"PGID重复按钮\",\"type\":2,"
                                + "\"perms\":\"pgid:menu:test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("权限标识已存在"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE perms = 'pgid:menu:test' AND is_deleted = 0"));

        // 局部更新：改名称保留 path/component 等未提交列。
        backdate("sys_menu", pageId);
        mockMvc.perform(put("/admin/system/sysMenu/update").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + pageId + ",\"name\":\"PGID页面改\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(BACKDATED, timestamp("sys_menu", "create_time", pageId));
        assertTrue(timestamp("sys_menu", "update_time", pageId).after(BACKDATED));
        Map<String, Object> updated = jdbcTemplate.queryForMap(
                "SELECT name, path, component FROM sys_menu WHERE id = ?", pageId);
        assertEquals("PGID页面改", updated.get("name"));
        assertEquals("/system/pgidPage", updated.get("path"));
        assertEquals("system/pgid/index", updated.get("component"));

        // 树读取包含新页面与按钮。
        mockMvc.perform(get("/admin/system/sysMenu/findNodes").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].children[*].name", hasItem("PGID页面改")))
                .andExpect(jsonPath("$..[?(@.perms == 'pgid:menu:test')].name", hasItems("PGID按钮")));

        // 删除保护：有子菜单不能删；叶子按钮/页面顺序软删。
        mockMvc.perform(delete("/admin/system/sysMenu/remove/" + pageId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单不能删除"));
        mockMvc.perform(delete("/admin/system/sysMenu/remove/" + buttonId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + buttonId + " AND is_deleted = 1"));
        mockMvc.perform(delete("/admin/system/sysMenu/remove/" + pageId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + pageId + " AND is_deleted = 1"));

        // 受保护入口不可删除或改名。
        long sysUserMenuId = menuIdByPath("/system/sysUser");
        mockMvc.perform(delete("/admin/system/sysMenu/remove/" + sysUserMenuId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("配置菜单入口不能删除"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_menu WHERE id = " + sysUserMenuId
                + " AND is_deleted = 0"));
    }

    @Test
    void dateRangeFiltersBindTimestampsOnPostgresForUsersLoginAndOperLogs() throws Exception {
        String token = login("admin", PLAIN_PASSWORD);

        saveUser(token, "pgid_time_early", "PGID时间早", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        saveUser(token, "pgid_time_late", "PGID时间晚", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        for (String invalid : List.of("2025-02-30 12:00:00", "2025-01-01 24:00:00")) {
            mockMvc.perform(get("/admin/system/sysUser/1/10").header("token", token)
                            .param("createTimeBegin", invalid))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(201))
                    .andExpect(jsonPath("$.message").value("时间格式无效：" + invalid));
        }
        jdbcTemplate.update("UPDATE sys_user SET create_time = ? WHERE username = ?",
                Timestamp.valueOf("2026-01-01 10:00:00"), "pgid_time_early");
        jdbcTemplate.update("UPDATE sys_user SET create_time = ? WHERE username = ?",
                Timestamp.valueOf("2026-06-01 10:00:00"), "pgid_time_late");

        mockMvc.perform(get("/admin/system/sysUser/1/10").header("token", token)
                        .param("keyword", "pgid_time_")
                        .param("createTimeBegin", "2026-05-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("pgid_time_late"));
        mockMvc.perform(get("/admin/system/sysUser/1/10").header("token", token)
                        .param("keyword", "pgid_time_")
                        .param("createTimeEnd", "2026-02-01 00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("pgid_time_early"));

        jdbcTemplate.update("INSERT INTO sys_login_log (username, user_id, dept_id, ip, browser, os, "
                        + "status, msg, create_time) VALUES (?, 1, NULL, ?, 'Chrome', 'Windows', 0, NULL, ?)",
                "pgid_login_early", "203.0.113.61", Timestamp.valueOf("2026-06-02 10:00:00"));
        jdbcTemplate.update("INSERT INTO sys_login_log (username, user_id, dept_id, ip, browser, os, "
                        + "status, msg, create_time) VALUES (?, 1, NULL, ?, 'Chrome', 'Windows', 0, NULL, ?)",
                "pgid_login_late", "203.0.113.62", Timestamp.valueOf("2026-06-04 10:00:00"));
        mockMvc.perform(get("/admin/system/sysLoginLog/1/20").header("token", token)
                        .param("username", "pgid_login_")
                        .param("createTimeBegin", "2026-06-01 00:00:00")
                        .param("createTimeEnd", "2026-06-03 23:59:59"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("pgid_login_early"));

        for (String[] fixture : new String[][] {
                {"pgid_oper_early", "2026-07-02 10:00:00"},
                {"pgid_oper_late", "2026-07-04 10:00:00"}}) {
            jdbcTemplate.update("INSERT INTO sys_oper_log (title, business_type, method, request_method, "
                            + "oper_id, oper_name, dept_id, dept_name, oper_url, oper_ip, oper_param, "
                            + "result_code, result_message, status, error_msg, cost_time, create_time) "
                            + "VALUES ('PGID日期日志', 1, 'm', 'GET', 1, ?, NULL, NULL, '/x', '127.0.0.1', "
                            + "NULL, 200, '成功', 0, NULL, 1, ?)",
                    fixture[0], Timestamp.valueOf(fixture[1]));
        }
        mockMvc.perform(get("/admin/system/sysOperLog/1/20").header("token", token)
                        .param("title", "PGID日期日志")
                        .param("createTimeBegin", "2026-07-01 00:00:00")
                        .param("createTimeEnd", "2026-07-03 23:59:59"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].operName").value("pgid_oper_early"));
    }

    @Test
    void usernameLoginUniquenessAndBatchLookupIgnoreCaseOnPostgres() throws Exception {
        String admin = login("admin", PLAIN_PASSWORD);

        createDept(admin, 0, "PGID审计归属", 20, null);
        long auditDeptId = deptId("PGID审计归属");
        saveUser(admin, "pgid_CaseUser", "PGID大小写", null, auditDeptId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        saveUser(admin, "pgid_case_other", "PGID改名目标", null, null)
                .andExpect(jsonPath("$.code").value(200));
        long caseUserId = userId("pgid_CaseUser");
        assertEquals("pgid_CaseUser",
                string("SELECT username FROM sys_user WHERE id = ?", caseUserId),
                "表达式唯一索引不应改写原始大小写显示值");

        // 登录按 LOWER(username) 匹配：任意大小写都能登录同一账号。
        String userToken = login("PGID_CASEUSER", PLAIN_PASSWORD);
        assertTrue(userToken != null && !userToken.isBlank());

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_login_log WHERE username = 'PGID_CASEUSER' "
                        + "AND user_id = ? AND dept_id = ?", Integer.class, caseUserId, auditDeptId));

        // 新增与改名查重都不区分大小写：大小写不同的同名一律 201 拒绝。
        saveUser(admin, "pgid_caseuser", "PGID重名", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户名已存在"));
        assertEquals(1, count(
                "SELECT COUNT(*) FROM sys_user WHERE LOWER(username) = LOWER('pgid_caseuser')"));

        mockMvc.perform(put("/admin/system/sysUser/update").header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId("pgid_case_other")
                                + ",\"username\":\"PGID_CASEUSER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户名已存在"));
        assertEquals("pgid_case_other",
                string("SELECT username FROM sys_user WHERE id = ?", userId("pgid_case_other")));

        // 数据库兜底：绕过服务直接插入大小写不同的同名行仍被表达式唯一索引拒绝。
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                "INSERT INTO sys_user (username, password, name, status, is_deleted) "
                        + "VALUES ('PGID_CASEUSER', '', 'PGID重复插入', 1, 0)"));

        // 按用户名批读（待处理名单显示名）也按大小写不敏感匹配。
        List<SysUser> matched = sysUserService.listByUsernames(
                List.of("PGID_CASEUSER", "pgid_no_such"));
        assertEquals(1, matched.size());
        assertEquals(caseUserId, matched.get(0).getId().longValue());
    }

    @Test
    void auditListsOrderNullCreateTimesLastOnPostgres() throws Exception {
        String admin = login("admin", PLAIN_PASSWORD);

        jdbcTemplate.update("INSERT INTO sys_login_log (username, user_id, dept_id, ip, browser, os, "
                        + "status, msg, create_time) VALUES (?, 1, NULL, ?, 'Chrome', 'Windows', 0, NULL, ?)",
                "pgid_log_late", "203.0.113.71", Timestamp.valueOf("2026-06-02 10:00:00"));
        jdbcTemplate.update("INSERT INTO sys_login_log (username, user_id, dept_id, ip, browser, os, "
                        + "status, msg, create_time) VALUES (?, 1, NULL, ?, 'Chrome', 'Windows', 0, NULL, NULL)",
                "pgid_log_none", "203.0.113.72");

        mockMvc.perform(get("/admin/system/sysLoginLog/1/10").header("token", admin)
                        .param("username", "pgid_log_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].username").value("pgid_log_late"))
                .andExpect(jsonPath("$.data.records[1].username").value("pgid_log_none"));
        mockMvc.perform(get("/admin/system/sysLoginLog/1/1").header("token", admin)
                        .param("username", "pgid_log_"))
                .andExpect(jsonPath("$.data.records[0].username").value("pgid_log_late"));

        jdbcTemplate.update("INSERT INTO sys_oper_log (title, business_type, method, request_method, "
                        + "oper_id, oper_name, oper_url, oper_ip, result_code, result_message, status, "
                        + "cost_time, create_time) VALUES ('PGID空时间日志', 1, 'm', 'GET', 1, ?, "
                        + "'/x', '127.0.0.1', 200, '成功', 0, 1, ?)",
                "pgid_oper_late", Timestamp.valueOf("2026-06-02 10:00:00"));
        jdbcTemplate.update("INSERT INTO sys_oper_log (title, business_type, method, request_method, "
                        + "oper_id, oper_name, oper_url, oper_ip, result_code, result_message, status, "
                        + "cost_time, create_time) VALUES ('PGID空时间日志', 1, 'm', 'GET', 1, ?, "
                        + "'/x', '127.0.0.1', 200, '成功', 0, 1, NULL)",
                "pgid_oper_none");
        mockMvc.perform(get("/admin/system/sysOperLog/1/10").header("token", admin)
                        .param("operName", "pgid_oper_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].operName").value("pgid_oper_late"))
                .andExpect(jsonPath("$.data.records[1].operName").value("pgid_oper_none"));
    }

    private ResultActions saveUser(String token, String username, String name, String phone, Long deptId)
            throws Exception {
        StringBuilder body = new StringBuilder("{\"username\":\"").append(username)
                .append("\",\"password\":\"").append(PLAIN_PASSWORD)
                .append("\",\"name\":\"").append(name).append("\",\"status\":1");
        if (phone != null) {
            body.append(",\"phone\":\"").append(phone).append("\"");
        }
        if (deptId != null) {
            body.append(",\"deptId\":").append(deptId);
        }
        body.append("}");
        return mockMvc.perform(post("/admin/system/sysUser/save").header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private void createDept(String token, long parentId, String name, int sortValue, Long leaderUserId)
            throws Exception {
        StringBuilder body = new StringBuilder("{\"parentId\":").append(parentId)
                .append(",\"name\":\"").append(name).append("\",\"sortValue\":").append(sortValue);
        if (leaderUserId != null) {
            body.append(",\"leaderUserId\":").append(leaderUserId);
        }
        body.append("}");
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private String login(String username, String password) throws Exception {
        return PostgresTestFixtures.login(mockMvc, username, password);
    }

    private long userId(String username) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, username);
    }

    private long deptId(String name) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_dept WHERE name = ? AND is_deleted = 0", Long.class, name);
    }

    private long roleId(String roleCode) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = ? AND is_deleted = 0", Long.class, roleCode);
    }

    private long menuIdByPath(String path) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND is_deleted = 0", Long.class, path);
    }

    private long menuIdByPerms(String perms) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND is_deleted = 0", Long.class, perms);
    }

    private String ancestors(String table, long id) {
        return jdbcTemplate.queryForObject(
                "SELECT ancestors FROM " + table + " WHERE id = ?", String.class, id);
    }

    private Map<String, Object> onlyChild(Map<String, Object> parent, String name) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
        return children.stream()
                .filter(child -> name.equals(child.get("name")))
                .findFirst()
                .orElseThrow();
    }

    private void assertAuditColumnsPresent(String table, long id) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT create_time, update_time FROM " + table + " WHERE id = ?", id);
        assertTrue(row.get("create_time") != null, table + " 插入后应回填 create_time");
        assertTrue(row.get("update_time") != null, table + " 插入后应回填 update_time");
    }

    private void backdate(String table, long id) {
        jdbcTemplate.update("UPDATE " + table + " SET create_time = ?, update_time = ? WHERE id = ?",
                BACKDATED, BACKDATED, id);
    }

    private Timestamp timestamp(String table, String column, long id) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM " + table + " WHERE id = ?", Timestamp.class, id);
    }

    private String string(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, String.class, args);
    }

    private int count(String sql) {
        return PostgresTestFixtures.count(jdbcTemplate, sql);
    }
}
