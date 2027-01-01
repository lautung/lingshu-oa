package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresConcurrencySupport;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 真实 PostgreSQL 上的并发写入合同（#639 T02）：并发同名用户只成功一个、并发角色授权与
 * 部门调整的最终一致性、并发撤权与访问拒绝。使用栅栏同时起跑，只断言最终可观察结果与约束。
 */
@PostgresDbIntegrationTest
class PostgresAuthConcurrencyDbIntegration {

    private static final String PLAIN_PASSWORD = "111111";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_concurrency_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'pgcc_%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'pgcc_%') "
                + "OR role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'pgcc_%')");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE role_code LIKE 'pgcc_%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'pgcc_%'");
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'pgcc_%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'PGCC%'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_name LIKE 'pgcc_%'");
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username LIKE 'pgcc_%'");
    }

    @Test
    void concurrentCreateWithSameUsernameLeavesExactlyOneUser() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        int parties = 6;
        List<Outcome> outcomes = new CopyOnWriteArrayList<>();

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(parties, () -> {
            try {
                MvcResult result = mockMvc.perform(post("/admin/system/sysUser/save")
                                .header("token", adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"username\":\"pgcc_dup\",\"password\":\"" + PLAIN_PASSWORD
                                        + "\",\"name\":\"PGCC重名\",\"status\":1}"))
                        .andReturn();
                outcomes.add(readOutcome(result));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertNoErrors(errors);

        assertEquals(parties, outcomes.size());
        long success = outcomes.stream().filter(outcome -> outcome.code() == 200).count();
        assertEquals(1, success, "并发创建同名用户只应成功一个: " + outcomes);
        assertTrue(outcomes.stream().filter(outcome -> outcome.code() != 200)
                        .allMatch(outcome -> outcome.code() == 201 && "用户名已存在".equals(outcome.message())),
                "其余并发请求应收到同一命名拒绝: " + outcomes);

        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'pgcc_dup'"));
        assertEquals(1, count("SELECT COUNT(*) FROM sys_user WHERE username = 'pgcc_dup' AND is_deleted = 0"));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT create_time FROM sys_user WHERE username = 'pgcc_dup'", Object.class));
    }

    @Test
    void concurrentRoleMenuReplacementLeavesOneCompleteGrantSet() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleId = createRole(adminToken, "pgcc_role", "PGCC角色");
        long menuA = menuIdByPath("/system/sysDept");
        long menuB = menuIdByPath("/system/sysPost");

        List<Runnable> actions = new ArrayList<>();
        actions.add(() -> assignMenus(adminToken, roleId, menuA));
        actions.add(() -> assignMenus(adminToken, roleId, menuB));
        actions.add(() -> assignMenus(adminToken, roleId, menuA));
        actions.add(() -> assignMenus(adminToken, roleId, menuB));
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        assertNoErrors(errors);

        List<Long> liveMenuIds = jdbcTemplate.queryForList(
                "SELECT menu_id FROM sys_role_menu WHERE role_id = ? AND is_deleted = 0",
                Long.class, roleId);
        assertEquals(1, liveMenuIds.size(),
                "并发整体替换角色菜单后应只保留一个完整授予集合，不能并集或重复: " + liveMenuIds);
        assertTrue(Set.of(menuA, menuB).contains(liveMenuIds.get(0)),
                "保留的授予集合应来自某一次完整提交: " + liveMenuIds);
    }

    @Test
    void concurrentUserRoleAssignmentReplacementLeavesOneCompleteRoleSet() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long role1 = createRole(adminToken, "pgcc_r1", "PGCC角色一");
        long role2 = createRole(adminToken, "pgcc_r2", "PGCC角色二");
        long userId = saveUser(adminToken, "pgcc_roleuser");

        List<Outcome> outcomes = new CopyOnWriteArrayList<>();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> outcomes.add(performAssignUserRoles(adminToken, userId, role1)),
                () -> outcomes.add(performAssignUserRoles(adminToken, userId, role2)),
                () -> outcomes.add(performAssignUserRoles(adminToken, userId, role1)),
                () -> outcomes.add(performAssignUserRoles(adminToken, userId, role2))));
        assertNoErrors(errors);
        assertTrue(outcomes.stream().allMatch(outcome -> outcome.code() == 200),
                "并发角色分配均应成功: " + outcomes);

        List<Long> liveRoleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ? AND is_deleted = 0",
                Long.class, userId);
        assertEquals(1, liveRoleIds.size(),
                "并发整体替换用户角色后应只保留一个完整集合，不能并集或重复: " + liveRoleIds);
        assertTrue(Set.of(role1, role2).contains(liveRoleIds.get(0)),
                "保留的角色授予应来自某一次完整提交: " + liveRoleIds);
    }

    @Test
    void concurrentRoleMemberReplacementLeavesOneCompleteMemberSet() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleId = createRole(adminToken, "pgcc_members", "PGCC成员");
        long user1 = saveUser(adminToken, "pgcc_member1");
        long user2 = saveUser(adminToken, "pgcc_member2");

        List<Outcome> outcomes = new CopyOnWriteArrayList<>();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> outcomes.add(performAssignRoleUsers(adminToken, roleId, user1)),
                () -> outcomes.add(performAssignRoleUsers(adminToken, roleId, user2)),
                () -> outcomes.add(performAssignRoleUsers(adminToken, roleId, user1)),
                () -> outcomes.add(performAssignRoleUsers(adminToken, roleId, user2))));
        assertNoErrors(errors);
        assertTrue(outcomes.stream().allMatch(outcome -> outcome.code() == 200),
                "并发角色成员替换均应成功: " + outcomes);

        List<Long> liveUserIds = jdbcTemplate.queryForList(
                "SELECT user_id FROM sys_user_role WHERE role_id = ? AND is_deleted = 0",
                Long.class, roleId);
        assertEquals(1, liveUserIds.size(),
                "并发整体替换角色成员后应只保留一个完整集合，不能并集或重复: " + liveUserIds);
        assertTrue(Set.of(user1, user2).contains(liveUserIds.get(0)),
                "保留的成员集合应来自某一次完整提交: " + liveUserIds);
    }

    @Test
    void concurrentDepartmentMovesLeaveConsistentSubtreePaths() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        createDept(adminToken, 0, "PGCC部门A");
        long a = deptId("PGCC部门A");
        createDept(adminToken, a, "PGCC部门B");
        long b = deptId("PGCC部门B");
        createDept(adminToken, b, "PGCC部门C");
        long c = deptId("PGCC部门C");
        createDept(adminToken, 0, "PGCC部门D1");
        long d1 = deptId("PGCC部门D1");
        createDept(adminToken, 0, "PGCC部门D2");
        long d2 = deptId("PGCC部门D2");

        for (int round = 0; round < 5; round++) {
            long target1 = round % 2 == 0 ? d1 : d2;
            long target2 = round % 2 == 0 ? d2 : d1;
            List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                    () -> moveDept(adminToken, b, target1),
                    () -> moveDept(adminToken, b, target2)));
            assertNoErrors(errors);

            long parentId = jdbcTemplate.queryForObject(
                    "SELECT parent_id FROM sys_dept WHERE id = ?", Long.class, b);
            assertTrue(parentId == d1 || parentId == d2,
                    "B 的父级应落在并发目标之一: " + parentId);
            String bPath = ancestors(b);
            assertEquals(",0," + parentId + "," + b + ",", bPath,
                    "B 的 ancestors 必须与其 parent_id 一致");
            String cPath = ancestors(c);
            assertEquals(",0," + parentId + "," + b + "," + c + ",", cPath,
                    "子树 C 的 ancestors 必须随 B 的最终父级重算");
            assertEquals(b, jdbcTemplate.queryForObject(
                    "SELECT parent_id FROM sys_dept WHERE id = ?", Long.class, c));
        }
    }

    @Test
    void concurrentRevokeAndAccessConvergesToDeniedWithoutErrors() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleId = createRole(adminToken, "pgcc_revoke", "PGCC撤权");
        long pageId = menuIdByPath("/system/sysDept");
        long userId = saveUser(adminToken, "pgcc_user");
        assignMenus(adminToken, roleId, pageId);
        assignRoles(adminToken, userId, roleId);
        String userToken = login("pgcc_user", PLAIN_PASSWORD);

        mockMvc.perform(get("/admin/system/sysDept/findTree").header("token", userToken))
                .andReturn();
        assertEquals(200, readOutcome(mockMvc.perform(
                get("/admin/system/sysDept/findTree").header("token", userToken)).andReturn()).code());

        List<Outcome> accessOutcomes = new CopyOnWriteArrayList<>();
        List<Outcome> revokeOutcomes = new CopyOnWriteArrayList<>();
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> accessOutcomes.add(performFindTree(userToken)),
                () -> accessOutcomes.add(performFindTree(userToken)),
                () -> accessOutcomes.add(performFindTree(userToken)),
                () -> revokeOutcomes.add(performRevoke(adminToken, roleId))));
        assertNoErrors(errors);

        assertEquals(1, revokeOutcomes.size());
        assertEquals(200, revokeOutcomes.get(0).code());
        assertTrue(accessOutcomes.stream().allMatch(outcome -> outcome.code() == 200 || outcome.code() == 205),
                "并发撤权期间访问只允许放行或 205 拒绝: " + accessOutcomes);

        // 撤权提交后最终可见状态必须稳定拒绝。
        Outcome afterRevoke = readOutcome(mockMvc.perform(
                get("/admin/system/sysDept/findTree").header("token", userToken)).andReturn());
        assertEquals(205, afterRevoke.code());
        assertEquals(0, count("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = " + roleId
                + " AND is_deleted = 0"));
    }

    @Test
    void concurrentUserRoleAndRoleMemberReplacementOverlapKeepsConsistentGrantSets() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleA = createRole(adminToken, "pgcc_cross_a", "PGCC交叉A");
        long roleB = createRole(adminToken, "pgcc_cross_b", "PGCC交叉B");
        long user1 = saveUser(adminToken, "pgcc_cross_u1");
        long user2 = saveUser(adminToken, "pgcc_cross_u2");

        for (int round = 0; round < 4; round++) {
            boolean even = round % 2 == 0;
            long[] requestedRoles = even ? new long[] {roleA, roleB} : new long[] {roleA};
            List<Outcome> outcomes = new CopyOnWriteArrayList<>();
            List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                    () -> outcomes.add(performAssignUserRoles(adminToken, user1, requestedRoles)),
                    () -> outcomes.add(performAssignRoleUsers(adminToken, roleA, user1, user2))));
            assertNoErrors(errors);
            assertTrue(outcomes.stream().allMatch(outcome -> outcome.code() == 200),
                    "并发交叉整体替换均应成功: " + outcomes);

            Set<Long> expectedUser1Roles = even ? Set.of(roleA, roleB) : Set.of(roleA);
            assertEquals(expectedUser1Roles, activeRoleIds(user1),
                    "第 " + round + " 轮 user1 的角色集合应等于某次完整提交");
            assertEquals(Set.of(roleA), activeRoleIds(user2),
                    "第 " + round + " 轮 user2 的角色集合应等于某次完整提交");
            assertEquals(Set.of(user1, user2), activeUserIds(roleA));
            assertEquals(even ? Set.of(user1) : Set.of(), activeUserIds(roleB));
            assertEquals(0, count("SELECT COUNT(*) FROM ("
                    + "SELECT user_id, role_id FROM sys_user_role WHERE is_deleted = 0 "
                    + "GROUP BY user_id, role_id HAVING COUNT(*) > 1) duplicate_pairs"),
                    "活跃关系行不得出现重复 (user_id, role_id)");
        }
    }

    @Test
    void concurrentRoleRemovalAndUserRoleAssignmentSerializeWithoutDeadlockOrDuplicates()
            throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        for (int round = 0; round < 3; round++) {
            long roleId = createRole(adminToken, "pgcc_rm" + round, "PGCC删除" + round);
            long userId = saveUser(adminToken, "pgcc_rm_u" + round);
            assertEquals(200, performAssignUserRoles(adminToken, userId, roleId).code());

            List<Outcome> assignOutcomes = new CopyOnWriteArrayList<>();
            List<Outcome> removeOutcomes = new CopyOnWriteArrayList<>();
            List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                    () -> assignOutcomes.add(performAssignUserRoles(adminToken, userId, roleId)),
                    () -> removeOutcomes.add(performRemoveRole(adminToken, roleId))));
            assertNoErrors(errors);

            assertEquals(1, removeOutcomes.size());
            assertEquals(200, removeOutcomes.get(0).code(), "删除角色应成功: " + removeOutcomes);
            assertEquals(1, assignOutcomes.size());
            Outcome assign = assignOutcomes.get(0);
            assertTrue(assign.code() == 200
                            || (assign.code() == 201 && "只能分配已存在的角色".equals(assign.message())),
                    "并发赋角色只允许成功或命名拒绝: " + assign);
            assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE id = " + roleId
                    + " AND is_deleted = 1"));
            assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role WHERE role_id = " + roleId
                    + " AND is_deleted = 0"));
            assertEquals(0, count("SELECT COUNT(*) FROM ("
                    + "SELECT user_id, role_id FROM sys_user_role WHERE is_deleted = 0 "
                    + "GROUP BY user_id, role_id HAVING COUNT(*) > 1) duplicate_pairs"));
        }
    }

    @Test
    void removeDeptBlocksOnRowLockAsFirstQueryAndSucceedsAfterRelease() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        createDept(adminToken, 0, "PGCC待删部门");
        long id = deptId("PGCC待删部门");

        Outcome outcome = PostgresConcurrencySupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "sys_dept", id, "部门删除",
                () -> performRemoveDept(adminToken, id));

        assertEquals(200, outcome.code(), "获锁后部门删除应成功: " + outcome);
        assertEquals(1, count("SELECT COUNT(*) FROM sys_dept WHERE id = " + id + " AND is_deleted = 1"));
    }

    @Test
    void removeRoleLocksMemberUserRowsBeforeDeletingRole() throws Exception {
        String adminToken = login("admin", PLAIN_PASSWORD);
        long roleId = createRole(adminToken, "pgcc_rmlock", "PGCC删锁");
        long userId = saveUser(adminToken, "pgcc_rmlock_u");
        assertEquals(200, performAssignUserRoles(adminToken, userId, roleId).code());

        Outcome outcome = PostgresConcurrencySupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "sys_user", userId, "删除角色",
                () -> performRemoveRole(adminToken, roleId));

        assertEquals(200, outcome.code(), "获锁后删除角色应成功: " + outcome);
        assertEquals(1, count("SELECT COUNT(*) FROM sys_role WHERE id = " + roleId + " AND is_deleted = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_user_role WHERE role_id = " + roleId));
    }

    private Outcome performRemoveRole(String adminToken, long roleId) {
        try {
            return readOutcome(mockMvc.perform(delete("/admin/system/sysRole/remove/" + roleId)
                    .header("token", adminToken)).andReturn());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Outcome performRemoveDept(String adminToken, long deptId) {
        try {
            return readOutcome(mockMvc.perform(delete("/admin/system/sysDept/remove/" + deptId)
                    .header("token", adminToken)).andReturn());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Set<Long> activeRoleIds(long userId) {
        return Set.copyOf(jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ? AND is_deleted = 0",
                Long.class, userId));
    }

    private Set<Long> activeUserIds(long roleId) {
        return Set.copyOf(jdbcTemplate.queryForList(
                "SELECT user_id FROM sys_user_role WHERE role_id = ? AND is_deleted = 0",
                Long.class, roleId));
    }

    private Outcome performFindTree(String userToken) {
        try {
            return readOutcome(mockMvc.perform(get("/admin/system/sysDept/findTree")
                    .header("token", userToken)).andReturn());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Outcome performRevoke(String adminToken, long roleId) {
        try {
            return readOutcome(mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                    .header("token", adminToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"roleId\":" + roleId + ",\"menuIdList\":[]}")).andReturn());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void assignMenus(String token, long roleId, long... menuIds) {
        try {
            StringBuilder ids = new StringBuilder();
            for (long id : menuIds) {
                if (ids.length() > 0) {
                    ids.append(',');
                }
                ids.append(id);
            }
            MvcResult result = mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleId\":" + roleId + ",\"menuIdList\":[" + ids + "]}"))
                    .andReturn();
            Outcome outcome = readOutcome(result);
            assertEquals(200, outcome.code(), "菜单分配失败: " + outcome);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void assignRoles(String token, long userId, long roleId) throws Exception {
        assertEquals(200, performAssignUserRoles(token, userId, roleId).code());
    }

    private Outcome performAssignUserRoles(String token, long userId, long... roleIds) {
        try {
            StringBuilder ids = new StringBuilder();
            for (long id : roleIds) {
                if (ids.length() > 0) {
                    ids.append(',');
                }
                ids.append(id);
            }
            MvcResult result = mockMvc.perform(post("/admin/system/sysRole/doAssign")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":" + userId + ",\"roleIdList\":[" + ids + "]}"))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Outcome performAssignRoleUsers(String token, long roleId, long... userIds) {
        try {
            StringBuilder ids = new StringBuilder();
            for (long id : userIds) {
                if (ids.length() > 0) {
                    ids.append(',');
                }
                ids.append(id);
            }
            MvcResult result = mockMvc.perform(post("/admin/system/sysRole/doAssignUsers")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"roleId\":" + roleId + ",\"userIds\":[" + ids + "]}"))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void moveDept(String token, long deptId, long parentId) {
        try {
            MvcResult result = mockMvc.perform(put("/admin/system/sysDept/update")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":" + deptId + ",\"parentId\":" + parentId + "}"))
                    .andReturn();
            Outcome outcome = readOutcome(result);
            assertEquals(200, outcome.code(), "并发部门移动失败: " + outcome);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Outcome readOutcome(MvcResult result) {
        try {
            String body = result.getResponse().getContentAsString();
            Integer code = JsonPath.read(body, "$.code");
            String message = body.contains("\"message\"") ? JsonPath.read(body, "$.message") : null;
            return new Outcome(result.getResponse().getStatus(), code, message);
        } catch (Exception e) {
            throw new IllegalStateException("无法解析响应: HTTP " + result.getResponse().getStatus(), e);
        }
    }

    private void assertNoErrors(List<Throwable> errors) {
        List<Throwable> failures = errors.stream().filter(Objects::nonNull).toList();
        assertTrue(failures.isEmpty(), "并发动作出现异常: " + failures);
    }

    private long saveUser(String token, String username) throws Exception {
        mockMvc.perform(post("/admin/system/sysUser/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PLAIN_PASSWORD
                                + "\",\"name\":\"" + username + "\",\"status\":1}"))
                .andReturn();
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, username);
    }

    private void createDept(String token, long parentId, String name) throws Exception {
        mockMvc.perform(post("/admin/system/sysDept/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":" + parentId + ",\"name\":\"" + name + "\"}"))
                .andExpect(result -> assertEquals(200, readOutcome(result).code()));
    }

    private long createRole(String token, String roleCode, String roleName) throws Exception {
        mockMvc.perform(post("/admin/system/sysRole/save").header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleName\":\"" + roleName + "\",\"roleCode\":\"" + roleCode + "\"}"))
                .andExpect(result -> assertEquals(200, readOutcome(result).code()));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = ? AND is_deleted = 0", Long.class, roleCode);
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus());
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.token");
    }

    private long deptId(String name) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_dept WHERE name = ? AND is_deleted = 0", Long.class, name);
    }

    private long menuIdByPath(String path) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND is_deleted = 0", Long.class, path);
    }

    private String ancestors(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT ancestors FROM sys_dept WHERE id = ?", String.class, id);
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }

    private record Outcome(int httpStatus, int code, String message) {
    }
}
