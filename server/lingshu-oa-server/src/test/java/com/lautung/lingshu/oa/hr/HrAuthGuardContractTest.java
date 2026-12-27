package com.lautung.lingshu.oa.hr;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static com.lautung.lingshu.oa.auth.LoginAuthContractTest.InMemoryRedisConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #376 的 auth 护栏真接入合同：hr 模块的 {@code EmployeeArchivePort} 实现装配进 auth 后，
 * 有档案用户禁改部门/岗位（姓名/手机/状态仍可改）、禁删；被档案引用的部门/岗位删除受保护；
 * 组织镜像与离职停用两个写缝可用。
 *
 * <p>真迁移 + 真种子起库；夹具统一 {@code t376} 前缀，结束时物理清理。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_guards;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(InMemoryRedisConfig.class)
class HrAuthGuardContractTest {

    private static final String NAMED_ORGANIZATION_REJECT =
            "该用户已绑定人事档案，部门与岗位由人事档案维护，不允许在此修改";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private SysUserService sysUserService;

    @Autowired
    private EmployeeArchivePort employeeArchivePort;

    @Autowired
    private PasswordCodec passwordCodec;

    @Autowired
    private TokenSessionService tokenSessionService;

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'T376%'");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't376%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't376%'");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 't376%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'T376%'");
    }

    @Test
    void archivedUserCannotChangeDeptOrPostsButCanChangeNamePhoneAndStatus() throws Exception {
        long userId = insertUser("t376-org");
        long oldDept = insertDept("T376旧部门");
        long newDept = insertDept("T376新部门");
        long post = insertPost("t376_post");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = ?", oldDept, userId);
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, create_time, update_time, is_deleted) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", userId, post);
        insertArchive("T3760001", userId, oldDept, post);

        // 改部门：201 命名拒绝。
        mockMvc.perform(put("/admin/system/sysUser/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"deptId\":" + newDept + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(NAMED_ORGANIZATION_REJECT));

        // 改岗位：201 同一命名拒绝。
        long otherPost = insertPost("t376_post2");
        mockMvc.perform(put("/admin/system/sysUser/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"postIds\":[" + otherPost + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(NAMED_ORGANIZATION_REJECT));

        // 姓名/手机/状态不受影响；显式提交相同归属也放行。
        mockMvc.perform(put("/admin/system/sysUser/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"name\":\"t376改名人\",\"phone\":\"13800000376\","
                                + "\"status\":0,\"deptId\":" + oldDept + ",\"postIds\":[" + post + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        var row = jdbcTemplate.queryForMap(
                "SELECT name, phone, status, dept_id FROM sys_user WHERE id = ?", userId);
        assertEquals("t376改名人", row.get("NAME"));
        assertEquals("13800000376", row.get("PHONE"));
        assertEquals(0, ((Number) row.get("STATUS")).intValue());
        assertEquals(oldDept, ((Number) row.get("DEPT_ID")).longValue());
    }

    @Test
    void archivedUserDetailReportsTheArchiveFlagAndArchivedUserCannotBeDeleted() throws Exception {
        long userId = insertUser("t376-del");
        long dept = insertDept("T376档案部门");
        long post = insertPost("t376_post_del");
        insertArchive("T3760002", userId, dept, post);

        String detail = mockMvc.perform(get("/admin/system/sysUser/get/" + userId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertEquals(Boolean.TRUE, JsonPath.read(detail, "$.data.hasEmployeeArchive"));

        mockMvc.perform(delete("/admin/system/sysUser/remove/" + userId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该用户已绑定人事档案，不允许删除，请先办理离职"));

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_user WHERE id = ?", Integer.class, userId));
    }

    @Test
    void userWithoutArchiveKeepsTheExistingBehavior() throws Exception {
        long userId = insertUser("t376-plain");
        long dept = insertDept("T376无档案部门");

        mockMvc.perform(put("/admin/system/sysUser/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"deptId\":" + dept + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String detail = mockMvc.perform(get("/admin/system/sysUser/get/" + userId).header("token", adminToken()))
                .andReturn().getResponse().getContentAsString();
        assertEquals(Boolean.FALSE, JsonPath.read(detail, "$.data.hasEmployeeArchive"));
    }

    @Test
    void deletingADeptOrPostReferencedByAnArchiveIsRejected() throws Exception {
        long dept = insertDept("T376被引用部门");
        long post = insertPost("t376_post_ref");
        // 无账号档案（待入职/已离职）也算引用：user_id 为空。
        insertArchive("T3760003", null, dept, post);

        mockMvc.perform(delete("/admin/system/sysDept/remove/" + dept).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该部门存在人事档案，不允许删除"));

        mockMvc.perform(delete("/admin/system/sysPost/remove/" + post).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该岗位存在人事档案，不能删除"));

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_dept WHERE id = ?", Integer.class, dept));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_post WHERE id = ?", Integer.class, post));
    }

    @Test
    void organizationMirrorOverwritesDeptAndReplacesPostsWithTheSinglePrimaryPost() {
        long userId = insertUser("t376-mirror");
        long dept = insertDept("T376镜像部门");
        long firstPost = insertPost("t376_mirror_a");
        long secondPost = insertPost("t376_mirror_b");
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, create_time, update_time, is_deleted) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", userId, firstPost);
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, create_time, update_time, is_deleted) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", userId, secondPost);

        sysUserService.syncUserOrganizationFromArchive(userId, dept, secondPost);

        assertEquals(dept, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, userId));
        List<Long> posts = jdbcTemplate.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ? AND is_deleted = 0", Long.class, userId);
        assertEquals(List.of(secondPost), posts);
    }

    @Test
    void resignDeactivationDisablesTheAccountAndBumpsTheTokenVersion() {
        long userId = insertUser("t376-resign");
        int before = jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Integer.class, userId);

        sysUserService.deactivateUserOnResign(userId);

        var row = jdbcTemplate.queryForMap(
                "SELECT status, token_version, password FROM sys_user WHERE id = ?", userId);
        assertEquals(0, ((Number) row.get("STATUS")).intValue());
        assertEquals(before + 1, ((Number) row.get("TOKEN_VERSION")).intValue());
        // 不是改密：密码列不被伪造。
        assertEquals("", row.get("PASSWORD"));
    }

    @Test
    void resignedUserPreResignTokensNeverResurrectViaUnbanOrReEnable() throws Exception {
        String encoded = passwordCodec.encode("111111");
        jdbcTemplate.update("INSERT INTO sys_user (username, password, name, status, token_version, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0, 0)", "t376-resign-tok", encoded, "t376-resign-tok");
        long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, "t376-resign-tok");

        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"t376-resign-tok\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String preAccess = JsonPath.read(loginBody, "$.data.token");
        String preRefresh = JsonPath.read(loginBody, "$.data.refreshToken");

        sysUserService.deactivateUserOnResign(userId);

        mockMvc.perform(get("/admin/system/index/info").header("token", preAccess))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + preRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(209));

        // 解封与有限封禁均不能修改或覆盖离职永久停用态。
        mockMvc.perform(post("/admin/system/sysUser/{id}/unban", userId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("账号已停用，不能通过解封恢复"));
        mockMvc.perform(post("/admin/system/sysUser/{id}/ban", userId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seconds\":60}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("账号已停用，不能进行临时封禁"));
        assertTrue(tokenSessionService.isPermanentlyDisabled(userId));

        // 模拟再入职仅清掉停用态（不删 Redis 会话）：旧 Access 与旧 Refresh 仍因 token_version 失效。
        tokenSessionService.enableUser(userId);
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = ?", userId);
        mockMvc.perform(get("/admin/system/index/info").header("token", preAccess))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
        mockMvc.perform(post("/admin/system/index/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + preRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    void batchArchiveLookupAndBatchUserRemovalWorkAcrossMixedUsers() {
        long plainA = insertUser("t376-batch-a");
        long plainB = insertUser("t376-batch-b");
        long archived = insertUser("t376-batch-c");
        long dept = insertDept("T376批量部门");
        long post = insertPost("t376_batch_post");
        insertArchive("T3760004", archived, dept, post);

        assertEquals(Set.of(archived), employeeArchivePort.findArchivedUserIds(List.of(plainA, plainB, archived)));

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> sysUserService.removeByIds(List.of(plainA, plainB, archived)));
        assertEquals(201, rejected.getCode());
        assertEquals("该用户已绑定人事档案，不允许删除，请先办理离职", rejected.getMessage());

        assertTrue(sysUserService.removeByIds(List.of(plainA, plainB)));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_user WHERE id = ?", Integer.class, plainA));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_user WHERE id = ?", Integer.class, plainB));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM sys_user WHERE id = ?", Integer.class, archived));
    }

    private long insertUser(String username) {
        jdbcTemplate.update("INSERT INTO sys_user (username, password, name, status, token_version, is_deleted) "
                + "VALUES (?, '', ?, 1, 0, 0)", username, username);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ? AND is_deleted = 0", Long.class, username);
    }

    private long insertDept(String name) {
        jdbcTemplate.update("INSERT INTO sys_dept (parent_id, name, sort_value, status, create_time, "
                + "update_time, is_deleted) VALUES (0, ?, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", name);
        long id = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_dept WHERE name = ? AND is_deleted = 0", Long.class, name);
        jdbcTemplate.update("UPDATE sys_dept SET ancestors = ? WHERE id = ?", ",0," + id + ",", id);
        return id;
    }

    private long insertPost(String postCode) {
        jdbcTemplate.update("INSERT INTO sys_post (post_code, name, sort_value, status, create_time, "
                + "update_time, is_deleted) VALUES (?, ?, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                postCode, postCode);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM sys_post WHERE post_code = ? AND is_deleted = 0", Long.class, postCode);
    }

    private void insertArchive(String employeeNo, Long userId, long deptId, long postId) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, dept_id, "
                + "post_id, hire_date, status, create_time, update_time, is_deleted) "
                + "VALUES (?, ?, ?, '13800000376', 0, ?, ?, CURRENT_DATE, 1, CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, 0)", employeeNo, userId, employeeNo, deptId, postId);
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0", Long.class, employeeNo));
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }
}
