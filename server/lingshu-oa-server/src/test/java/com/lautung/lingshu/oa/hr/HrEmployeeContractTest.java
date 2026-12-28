package com.lautung.lingshu.oa.hr;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #377 的员工档案合同（ADR 0071）：工号自动递增、必填/身份证/成对联系人/账号绑定校验 201 命名拒绝、
 * 建档与再入职的入职异动与账号组织镜像、五档数据范围（列表与详情一致、ID 不能绕过）、
 * 录入错误删除的限制与身份证释放、本页只读下拉只判页面授予，以及 auth 护栏的真接入。
 *
 * <p>夹具统一 T377/t377 前缀；拒绝用例先钉 {@code $.message}（ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_employee;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class HrEmployeeContractTest {

    private static final String EMPLOYEE_PAGE = "/business/hr/employee";
    private static final long ROOT_DEPT = 3770L;
    private static final long CHILD_DEPT = 3771L;
    private static final long GRAND_DEPT = 3772L;
    private static final long OTHER_DEPT = 3773L;
    private static final long POST_PRIMARY = 37701L;
    private static final long POST_DISABLED = 37702L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void seedOrganization() {
        insertDept(ROOT_DEPT, 0, ",0," + ROOT_DEPT + ",", "T377总部");
        insertDept(CHILD_DEPT, ROOT_DEPT, ",0," + ROOT_DEPT + "," + CHILD_DEPT + ",", "T377研发部");
        insertDept(GRAND_DEPT, CHILD_DEPT,
                ",0," + ROOT_DEPT + "," + CHILD_DEPT + "," + GRAND_DEPT + ",", "T377前端组");
        insertDept(OTHER_DEPT, 0, ",0," + OTHER_DEPT + ",", "T377销售部");
        insertPost(POST_PRIMARY, "T377主岗", 1);
        insertPost(POST_DISABLED, "T377停用岗", 0);
    }

    @AfterEach
    void cleanFixtures() {
        // 夹具统一 T377 前缀；建档接口生成的 EMP 行也一并物理清理，避免跨用例互相看见。
        String fixtures = "(SELECT id FROM hr_employee WHERE employee_no LIKE 'T377%' "
                + "OR employee_no LIKE 'EMP%')";
        jdbcTemplate.update("DELETE FROM hr_employee_contract WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_transfer WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_resign WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_employee_change WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'T377%' "
                + "OR employee_no LIKE 'EMP%'");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't377%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't377%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't377%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 3770 AND 3789");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 3770 AND 3789");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 3770 AND 3789");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 't377%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'T377%'");
    }

    @Test
    void saveGeneratesEmployeeNoWritesEntryChangeAndMirrorsTheBoundAccount() throws Exception {
        long userId = insertUser(37701L, "t377-new", "", "", ROOT_DEPT, 1);

        mockMvc.perform(saveEmployee("\"userId\":" + userId + ",\"name\":\"甲一\","
                        + "\"phone\":\"13800003771\",\"hireDate\":\"" + today + "\","
                        + "\"deptId\":" + CHILD_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        var row = jdbcTemplate.queryForMap(
                "SELECT id, status, user_id, dept_id, post_id FROM hr_employee WHERE employee_no = 'EMP0001'");
        assertEquals(1, ((Number) row.get("STATUS")).intValue());
        assertEquals(userId, ((Number) row.get("USER_ID")).longValue());
        // 姓名/手机从档案一次性镜像到账号（空值互填）。
        var account = jdbcTemplate.queryForMap(
                "SELECT name, phone, dept_id FROM sys_user WHERE id = ?", userId);
        assertEquals("甲一", account.get("NAME"));
        assertEquals("13800003771", account.get("PHONE"));
        assertEquals(CHILD_DEPT, ((Number) account.get("DEPT_ID")).longValue());
        assertEquals(List.of((int) POST_PRIMARY), jdbcTemplate.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ? AND is_deleted = 0",
                Integer.class, userId));

        var change = jdbcTemplate.queryForMap(
                "SELECT change_type, dept_id, post_id, user_id, effective_date, business_type "
                        + "FROM hr_employee_change WHERE employee_id = ?", row.get("ID"));
        assertEquals(1, ((Number) change.get("CHANGE_TYPE")).intValue());
        assertEquals(CHILD_DEPT, ((Number) change.get("DEPT_ID")).longValue());
        assertEquals(POST_PRIMARY, ((Number) change.get("POST_ID")).longValue());
        assertEquals(userId, ((Number) change.get("USER_ID")).longValue());
        assertNull(change.get("BUSINESS_TYPE"));

        // 第二个工号递增。
        mockMvc.perform(saveEmployee("\"name\":\"甲二\",\"phone\":\"13800003772\","
                        + "\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                        + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0002'"));
    }

    @Test
    void saveValidatesRequiredFieldsIdCardGenderEmergencyPairAndLeader() throws Exception {
        String valid = "\"name\":\"甲\",\"phone\":\"13800003772\",\"hireDate\":\"" + today + "\","
                + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY;

        expectSaveReject("\"name\":\" \",\"phone\":\"13800003772\",\"hireDate\":\"" + today + "\","
                + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY, "姓名不能为空");
        expectSaveReject("\"name\":\"甲\",\"phone\":\"\",\"hireDate\":\"" + today + "\","
                + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY, "手机号不能为空");
        expectSaveReject("\"name\":\"甲\",\"phone\":\"13800003772\","
                + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY, "入职日期不能为空");
        expectSaveReject("\"name\":\"甲\",\"phone\":\"13800003772\",\"hireDate\":\"" + today + "\","
                + "\"postId\":" + POST_PRIMARY, "部门不能为空");
        expectSaveReject("\"name\":\"甲\",\"phone\":\"13800003772\",\"hireDate\":\"" + today + "\","
                + "\"deptId\":" + ROOT_DEPT, "主岗位不能为空");
        expectSaveReject(valid + ",\"idCard\":\"123\"", "身份证号格式不正确");
        expectSaveReject(valid + ",\"gender\":9", "性别取值不正确");
        expectSaveReject(valid + ",\"emergencyContactName\":\"乙\"", "紧急联系人姓名与电话必须同时填写");
        expectSaveReject(valid + ",\"emergencyContactPhone\":\"13800000000\"",
                "紧急联系人姓名与电话必须同时填写");
        expectSaveReject(valid + ",\"birthday\":\"" + today.plusDays(1) + "\"", "生日不能晚于今天");

        // 身份证唯一：第二条同号 201。
        mockMvc.perform(saveEmployee("\"name\":\"甲\",\"phone\":\"13800003773\",\"hireDate\":\""
                        + today + "\",\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY
                        + ",\"idCard\":\"110101199003071234\"}"))
                .andExpect(jsonPath("$.code").value(200));
        expectSaveReject("\"name\":\"乙\",\"phone\":\"13800003774\",\"hireDate\":\"" + today + "\","
                        + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY
                        + ",\"idCard\":\"110101199003071234\"",
                "身份证号已存在");

        // 直属上级必须是在职档案，且不能自指。
        long leaderId = insertEmployee("T3779001", null, "上级", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(30), 1, null);
        long resignedLeader = insertEmployee("T3779002", null, "离职上级", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(30), 0, null);
        expectSaveReject(valid + ",\"leaderId\":" + resignedLeader, "直属上级必须是在职员工");
        expectUpdateReject("{\"id\":" + leaderId + ",\"name\":\"上级\","
                        + "\"phone\":\"13800003776\",\"hireDate\":\"" + today.minusDays(30) + "\","
                        + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY
                        + ",\"leaderId\":" + leaderId + "}",
                "直属上级不能是自己");

        // 部门与岗位必须启用。
        expectSaveReject("\"name\":\"甲\",\"phone\":\"13800003775\",\"hireDate\":\"" + today + "\","
                        + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_DISABLED,
                "主岗位已停用");
    }

    @Test
    void saveRejectsAccountsThatDoNotExistAreDisabledOrAlreadyBound() throws Exception {
        String base = "\"name\":\"甲\",\"phone\":\"13800003777\",\"hireDate\":\"" + today + "\","
                + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY;
        expectSaveReject(base + ",\"userId\":99999999", "账号不存在");
        long disabled = insertUser(37702L, "t377-disabled", "停用", "138", ROOT_DEPT, 0);
        expectSaveReject(base + ",\"userId\":" + disabled, "账号已停用");
        long bound = insertUser(37703L, "t377-bound", "已绑", "138", ROOT_DEPT, 1);
        insertEmployee("T3779003", bound, "已绑员工", ROOT_DEPT, POST_PRIMARY, today, 1, null);
        expectSaveReject(base + ",\"userId\":" + bound, "该账号已绑定其他员工档案");
    }

    @Test
    void listAndDetailApplyTheSameFiveTierDataScopeAndDerivedPendingOnboard() throws Exception {
        long selfUser = insertUser(37704L, "t377-self", "本人", "138", ROOT_DEPT, 1);
        long otherUser = insertUser(37705L, "t377-other", "他人", "138", ROOT_DEPT, 1);
        long activeId = insertEmployee("T3771001", selfUser, "T377在职本人", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(10), 1, null);
        insertEmployee("T3771002", null, "T377子部", CHILD_DEPT, POST_PRIMARY, today.minusDays(5), 1, null);
        insertEmployee("T3771003", null, "T377孙部", GRAND_DEPT, POST_PRIMARY, today.minusDays(5), 1, null);
        insertEmployee("T3771004", null, "T377其他部", OTHER_DEPT, POST_PRIMARY, today.minusDays(5), 1, null);
        insertEmployee("T3771005", otherUser, "T377离职", ROOT_DEPT, POST_PRIMARY, today.minusDays(50), 0, null);
        insertEmployee("T3771006", null, "T377待入职", ROOT_DEPT, POST_PRIMARY, today.plusDays(30), 1, null);

        insertRole(3770L, 1);
        insertRole(3771L, 2, GRAND_DEPT);
        insertRole(3772L, 3);
        insertRole(3773L, 4);
        insertRole(3774L, 5);
        insertRole(3775L, 3);
        insertScopedUser(37706L, "t377-all", ROOT_DEPT, 3770L);
        insertScopedUser(37707L, "t377-custom", ROOT_DEPT, 3771L);
        insertScopedUser(37708L, "t377-own", ROOT_DEPT, 3772L);
        insertScopedUser(37709L, "t377-below", CHILD_DEPT, 3773L);
        grantRoleTo(3774L, selfUser);
        insertScopedUser(37711L, "t377-nodept", null, 3775L);

        assertTotal(37706L, "t377-all", 6);
        assertTotal(37707L, "t377-custom", 1);
        assertTotal(37708L, "t377-own", 3);
        assertTotal(37709L, "t377-below", 2);
        assertTotal(37704L, "t377-self", 1);
        assertTotal(37711L, "t377-nodept", 0);

        // 关键字（工号/姓名/手机）与状态：待入职派生 = status=1 且 hire_date > 今天。
        mockMvc.perform(employeePage(37706L, "t377-all").param("keyword", "T377待入职"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].pendingOnboard").value(true))
                .andExpect(jsonPath("$.data.records[0].status").value(1))
                .andExpect(jsonPath("$.data.records[0].accountBound").value(false))
                .andExpect(jsonPath("$.data.records[0].contractExpiring").value(false));
        mockMvc.perform(employeePage(37706L, "t377-all").param("keyword", "13800003700"))
                .andExpect(jsonPath("$.data.total").value(6));
        mockMvc.perform(employeePage(37706L, "t377-all").param("status", "2"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].name").value("T377待入职"));
        mockMvc.perform(employeePage(37706L, "t377-all").param("status", "0"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3771005"));
        mockMvc.perform(employeePage(37706L, "t377-all").param("status", "1"))
                .andExpect(jsonPath("$.data.total").value(4));

        // 部门子树筛选：本部 + 下级，不放宽数据范围。
        mockMvc.perform(employeePage(37706L, "t377-all").param("deptId", String.valueOf(CHILD_DEPT)))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].name", hasItems("T377子部", "T377孙部")));
        mockMvc.perform(employeePage(37708L, "t377-own").param("deptId", String.valueOf(GRAND_DEPT)))
                .andExpect(jsonPath("$.data.total").value(0));

        // 详情同档：范围外靠 ID 也读不到（201「员工档案不存在」）。
        mockMvc.perform(get("/admin/hr/employee/get/" + activeId)
                        .header("token", token(37708L, "t377-own")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("T377在职本人"));
        long outside = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = 'T3771004'", Long.class);
        mockMvc.perform(get("/admin/hr/employee/get/" + outside)
                        .header("token", token(37708L, "t377-own")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));
    }

    @Test
    void deptFilterOnMissingOrDeletedDepartmentReturnsZeroRows() throws Exception {
        insertRole(3770L, 1);
        insertScopedUser(37706L, "t377-all", ROOT_DEPT, 3770L);
        insertEmployee("T3773001", null, "T377空子树", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(1), 1, null);

        assertTotal(37706L, "t377-all", 1);
        // 显式 deptId 解析为空子树（部门不存在/已删除）：拼恒假条件得零行，不能退化为不过滤。
        mockMvc.perform(employeePage(37706L, "t377-all").param("deptId", "9999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
        long deletedDept = insertDept(3779L, 0, ",0,3779,", "T377已删部门");
        jdbcTemplate.update("UPDATE sys_dept SET is_deleted = 1 WHERE id = ?", deletedDept);
        mockMvc.perform(employeePage(37706L, "t377-all")
                        .param("deptId", String.valueOf(deletedDept)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void detailReturnsBoundAccountSummaryAndLeaderName() throws Exception {
        long userId = insertUser(37712L, "t377-detail", "账号名", "13900003771", ROOT_DEPT, 1);
        long leaderId = insertEmployee("T3772001", null, "T377上级", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(100), 1, null);
        long employeeId = insertEmployee("T3772002", userId, "T377详情", CHILD_DEPT, POST_PRIMARY,
                today.minusDays(1), 1, "110101199003075678");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = ?", CHILD_DEPT, userId);
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, is_deleted) VALUES (?, ?, 0)",
                userId, POST_PRIMARY);
        jdbcTemplate.update("UPDATE hr_employee SET leader_id = ? WHERE id = ?", leaderId, employeeId);

        mockMvc.perform(get("/admin/hr/employee/get/" + employeeId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.employeeNo").value("T3772002"))
                .andExpect(jsonPath("$.data.username").value("t377-detail"))
                .andExpect(jsonPath("$.data.deptName").value("T377研发部"))
                .andExpect(jsonPath("$.data.postName").value("T377主岗"))
                .andExpect(jsonPath("$.data.leaderName").value("T377上级"))
                .andExpect(jsonPath("$.data.accountBound").value(true))
                .andExpect(jsonPath("$.data.idCard").value("110101199003075678"));
    }

    @Test
    void updateKeepsEmployeeNoAndMirrorsOrganizationWithoutWritingAChange() throws Exception {
        long userId = insertUser(37713L, "t377-update", "原名", "13800003778", ROOT_DEPT, 1);
        long employeeId = insertEmployee("T3772003", userId, "原名", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(20), 1, null);
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, is_deleted) VALUES (?, ?, 0)",
                userId, POST_PRIMARY);

        mockMvc.perform(updateEmployee("{\"id\":" + employeeId + ",\"name\":\"改名\","
                        + "\"phone\":\"13800003779\",\"hireDate\":\"" + today.minusDays(20) + "\","
                        + "\"deptId\":" + CHILD_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        var archive = jdbcTemplate.queryForMap(
                "SELECT employee_no, name, dept_id FROM hr_employee WHERE id = ?", employeeId);
        assertEquals("T3772003", archive.get("EMPLOYEE_NO"));
        assertEquals("改名", archive.get("NAME"));
        assertEquals(CHILD_DEPT, ((Number) archive.get("DEPT_ID")).longValue());
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, userId));
        // 更新不写异动（仅建档/调岗单/离职单/再入职写）。
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId));

        // 工号只读：请求里带 employeeNo 也不生效。
        mockMvc.perform(updateEmployee("{\"id\":" + employeeId + ",\"employeeNo\":\"HACKED\","
                        + "\"name\":\"改名\",\"phone\":\"13800003779\",\"hireDate\":\""
                        + today.minusDays(20) + "\",\"deptId\":" + CHILD_DEPT
                        + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals("T3772003", jdbcTemplate.queryForObject(
                "SELECT employee_no FROM hr_employee WHERE id = ?", String.class, employeeId));

        // 补绑账号也走同一校验与镜像。
        long lateAccount = insertUser(37721L, "t377-late", "后绑", "13800003790", ROOT_DEPT, 1);
        mockMvc.perform(updateEmployee("{\"id\":" + employeeId + ",\"userId\":" + lateAccount + ","
                        + "\"name\":\"改名\",\"phone\":\"13800003779\",\"hireDate\":\""
                        + today.minusDays(20) + "\",\"deptId\":" + CHILD_DEPT
                        + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(lateAccount, jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, lateAccount));
    }

    @Test
    void updateKeepsOmittedBindingAndClearsExplicitNull() throws Exception {
        long userId = insertUser(37723L, "t377-unbind", "解绑", "13800003793", ROOT_DEPT, 1);
        long employeeId = insertEmployee("T3772103", userId, "解绑员工", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(20), 1, null);
        String fields = "\"id\":" + employeeId + ",\"phone\":\"13800003794\",\"hireDate\":\""
                + today.minusDays(20) + "\",\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY;

        // 省略 userId：保留原绑定，不能静默清空（#500）。
        mockMvc.perform(updateEmployee("{" + fields + ",\"name\":\"解绑改名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(userId, jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_employee WHERE id = ?", Long.class, employeeId));

        // 伪造内部标志字段同样不能触发清空。
        mockMvc.perform(updateEmployee("{" + fields
                        + ",\"name\":\"解绑改名\",\"userIdSpecified\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(userId, jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_employee WHERE id = ?", Long.class, employeeId));

        // 显式传 null 才清空绑定。
        mockMvc.perform(updateEmployee("{" + fields + ",\"name\":\"解绑改名\",\"userId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_employee WHERE id = ?", Long.class, employeeId));

        // 清空后仍可显式重新绑定。
        mockMvc.perform(updateEmployee("{" + fields + ",\"name\":\"解绑改名\",\"userId\":" + userId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(userId, jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
    }

    @Test
    void updateAndRehireRefreshUpdateTime() throws Exception {
        long userId = insertUser(37722L, "t377-time", "时间", "13800003791", ROOT_DEPT, 1);
        long employeeId = insertEmployee("T3772101", userId, "时间原名", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(20), 1, null);
        Timestamp old = Timestamp.valueOf("2000-01-01 00:00:00");
        jdbcTemplate.update("UPDATE hr_employee SET update_time = ? WHERE id = ?", old, employeeId);

        mockMvc.perform(updateEmployee("{\"id\":" + employeeId + ",\"name\":\"时间改后\","
                        + "\"phone\":\"13800003792\",\"hireDate\":\"" + today.minusDays(20) + "\","
                        + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Timestamp updated = jdbcTemplate.queryForObject(
                "SELECT update_time FROM hr_employee WHERE id = ?", Timestamp.class, employeeId);
        assertTrue(updated.after(old), "编辑档案必须刷新 update_time");

        long resignedId = insertEmployee("T3772102", null, "时间再入职", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(400), 0, null);
        jdbcTemplate.update("UPDATE hr_employee SET leave_date = ?, update_time = ? WHERE id = ?",
                today.minusDays(30), old, resignedId);
        mockMvc.perform(post("/admin/hr/employee/" + resignedId + "/rehire").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hireDate\":\"" + today + "\",\"deptId\":" + ROOT_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Timestamp rehired = jdbcTemplate.queryForObject(
                "SELECT update_time FROM hr_employee WHERE id = ?", Timestamp.class, resignedId);
        assertTrue(rehired.after(old), "再入职必须刷新 update_time");
    }

    @Test
    void rehireReusesEmployeeNoWritesANewEntryChangeAndDoesNotEnableTheAccount() throws Exception {
        long userId = insertUser(37714L, "t377-rehire", "再入职", "13800003780", ROOT_DEPT, 0);
        long employeeId = insertEmployee("T3773001", userId, "再入职", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(400), 0, null);
        jdbcTemplate.update("UPDATE hr_employee SET leave_date = ? WHERE id = ?",
                today.minusDays(30), employeeId);

        mockMvc.perform(post("/admin/hr/employee/" + employeeId + "/rehire").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        var row = jdbcTemplate.queryForMap(
                "SELECT employee_no, status, leave_date, dept_id FROM hr_employee WHERE id = ?",
                employeeId);
        assertEquals("T3773001", row.get("EMPLOYEE_NO"));
        assertEquals(1, ((Number) row.get("STATUS")).intValue());
        assertNull(row.get("LEAVE_DATE"));
        assertEquals(CHILD_DEPT, ((Number) row.get("DEPT_ID")).longValue());
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 1"));
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, userId));
        // 再入职不自动启用账号。
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM sys_user WHERE id = ?", Integer.class, userId));

        // 仅在离职档案上办理再入职。
        mockMvc.perform(post("/admin/hr/employee/" + employeeId + "/rehire").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅在离职档案上办理再入职"));
    }

    @Test
    void concurrentRehireOnSameResignedEmployeeProducesExactlyOneEntryChange() throws Exception {
        long employeeId = insertEmployee("T3773101", null, "T377并发再入职", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(400), 0, null);
        jdbcTemplate.update("UPDATE hr_employee SET leave_date = ? WHERE id = ?",
                today.minusDays(30), employeeId);

        ExecutorService executor = Executors.newFixedThreadPool(3);
        CountDownLatch lockHeld = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> blocker = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> {
                        jdbcTemplate.queryForObject(
                                "SELECT id FROM hr_employee WHERE id = ? FOR UPDATE",
                                Long.class, employeeId);
                        lockHeld.countDown();
                        awaitLatch(releaseLock);
                    }));
            assertTrue(lockHeld.await(10, TimeUnit.SECONDS));
            Future<MvcResult> first = executor.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return mockMvc.perform(rehireRequest(employeeId)).andReturn();
            });
            Future<MvcResult> second = executor.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return mockMvc.perform(rehireRequest(employeeId)).andReturn();
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            // 两个请求都被行锁挡住后才放锁：H2 READ COMMITTED 下这只证明行锁互斥；
            // InnoDB REPEATABLE READ 还要求 FOR UPDATE 是事务内第一条 DB 查询，
            // 否则获锁前建立的旧 Read View 会让后到者仍读到离职旧值。
            awaitBlockedSessions(2);
            releaseLock.countDown();
            blocker.get(10, TimeUnit.SECONDS);

            MvcResult firstResult = first.get(15, TimeUnit.SECONDS);
            MvcResult secondResult = second.get(15, TimeUnit.SECONDS);
            int successes = (responseCode(firstResult) == 200 ? 1 : 0)
                    + (responseCode(secondResult) == 200 ? 1 : 0);
            assertEquals(1, successes, "同一离职档案只能有一次再入职成功");
            MvcResult rejected = responseCode(firstResult) == 200 ? secondResult : firstResult;
            assertEquals(201, responseCode(rejected));
            assertEquals("仅在离职档案上办理再入职", responseMessage(rejected));

            var row = jdbcTemplate.queryForMap(
                    "SELECT status, leave_date FROM hr_employee WHERE id = ?", employeeId);
            assertEquals(1, ((Number) row.get("STATUS")).intValue());
            assertNull(row.get("LEAVE_DATE"));
            assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                    + employeeId + " AND change_type = 1"));
        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void concurrentRemoveOfSameEmployeeHasExactlyOneWinner() throws Exception {
        long employeeId = insertEmployee("T3774101", null, "T377并发删除", ROOT_DEPT, POST_PRIMARY,
                today, 1, "110101199003078888");

        ExecutorService executor = Executors.newFixedThreadPool(3);
        CountDownLatch lockHeld = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> blocker = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> {
                        jdbcTemplate.queryForObject(
                                "SELECT id FROM hr_employee WHERE id = ? FOR UPDATE",
                                Long.class, employeeId);
                        lockHeld.countDown();
                        awaitLatch(releaseLock);
                    }));
            assertTrue(lockHeld.await(10, TimeUnit.SECONDS));
            Future<MvcResult> first = executor.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return mockMvc.perform(delete("/admin/hr/employee/remove/" + employeeId)
                        .header("token", adminToken())).andReturn();
            });
            Future<MvcResult> second = executor.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return mockMvc.perform(delete("/admin/hr/employee/remove/" + employeeId)
                        .header("token", adminToken())).andReturn();
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            // 两个删除都阻塞在行锁上后再放锁；InnoDB REPEATABLE READ 下同样要求
            // FOR UPDATE 是事务内第一条 DB 查询，后到者获锁后才能读到已删除（current read）。
            awaitBlockedSessions(2);
            releaseLock.countDown();
            blocker.get(10, TimeUnit.SECONDS);

            MvcResult firstResult = first.get(15, TimeUnit.SECONDS);
            MvcResult secondResult = second.get(15, TimeUnit.SECONDS);
            int successes = (responseCode(firstResult) == 200 ? 1 : 0)
                    + (responseCode(secondResult) == 200 ? 1 : 0);
            assertEquals(1, successes, "同一员工只能有一次删除成功");
            MvcResult rejected = responseCode(firstResult) == 200 ? secondResult : firstResult;
            assertEquals(201, responseCode(rejected));
            assertEquals("员工档案不存在", responseMessage(rejected));

            var row = jdbcTemplate.queryForMap(
                    "SELECT is_deleted, id_card FROM hr_employee WHERE id = ?", employeeId);
            assertEquals(1, ((Number) row.get("IS_DELETED")).intValue());
            assertNull(row.get("ID_CARD"));
        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void removeWaitsForContractCreateSoNoOrphanContractRemains() throws Exception {
        long employeeId = insertEmployee("T3774201", null, "T377合同删除并发", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch removeDone = new CountDownLatch(1);
        CountDownLatch allowRemoveCommit = new CountDownLatch(1);
        AtomicReference<MvcResult> removeResponse = new AtomicReference<>();
        try {
            Future<MvcResult> remove = startRequestHoldingTransaction(executor,
                    delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()),
                    removeResponse, removeDone, allowRemoveCommit);
            assertTrue(removeDone.await(10, TimeUnit.SECONDS));
            assertEquals(200, responseCode(removeResponse.get()));

            Future<MvcResult> contract = executor.submit(() -> mockMvc.perform(
                    post("/admin/hr/contract/save").header("token", adminToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":" + employeeId + ",\"contractType\":1,"
                                    + "\"startDate\":\"" + today + "\",\"endDate\":\""
                                    + today.plusYears(1) + "\"}")).andReturn());
            awaitBlockedOrDone(contract, 1);
            allowRemoveCommit.countDown();
            remove.get(15, TimeUnit.SECONDS);
            MvcResult contractResult = contract.get(15, TimeUnit.SECONDS);

            // 删除事务先持锁：InnoDB REPEATABLE READ 下后到者必须先 FOR UPDATE 获锁再建读视图，
            // 才能看见已提交的逻辑删除（H2 READ COMMITTED 只证明行锁串行化）。
            assertEquals(201, responseCode(contractResult));
            assertEquals("员工档案不存在", responseMessage(contractResult));
            assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_contract WHERE employee_id = "
                    + employeeId));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT is_deleted FROM hr_employee WHERE id = ?", Integer.class, employeeId));
        } finally {
            allowRemoveCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void removeWaitsForTransferDraftSoNoOrphanDocumentRemains() throws Exception {
        long employeeId = insertEmployee("T3774202", null, "T377调岗删除并发", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch removeDone = new CountDownLatch(1);
        CountDownLatch allowRemoveCommit = new CountDownLatch(1);
        AtomicReference<MvcResult> removeResponse = new AtomicReference<>();
        try {
            Future<MvcResult> remove = startRequestHoldingTransaction(executor,
                    delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()),
                    removeResponse, removeDone, allowRemoveCommit);
            assertTrue(removeDone.await(10, TimeUnit.SECONDS));
            assertEquals(200, responseCode(removeResponse.get()));

            Future<MvcResult> transfer = executor.submit(() -> mockMvc.perform(
                    post("/admin/hr/transfer/save").header("token", adminToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + CHILD_DEPT
                                    + ",\"newPostId\":" + POST_PRIMARY + ",\"effectiveDate\":\""
                                    + today + "\"}")).andReturn());
            awaitBlockedOrDone(transfer, 1);
            allowRemoveCommit.countDown();
            remove.get(15, TimeUnit.SECONDS);
            MvcResult transferResult = transfer.get(15, TimeUnit.SECONDS);

            assertEquals(200, responseCode(removeResponse.get()));
            assertEquals(201, responseCode(transferResult));
            assertEquals("员工档案不存在", responseMessage(transferResult));
            assertEquals(0, count("SELECT COUNT(*) FROM hr_transfer WHERE employee_id = "
                    + employeeId));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT is_deleted FROM hr_employee WHERE id = ?", Integer.class, employeeId));
        } finally {
            allowRemoveCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void removeWaitsForResignDraftSoNoOrphanDocumentRemains() throws Exception {
        long employeeId = insertEmployee("T3774203", null, "T377离职删除并发", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch removeDone = new CountDownLatch(1);
        CountDownLatch allowRemoveCommit = new CountDownLatch(1);
        AtomicReference<MvcResult> removeResponse = new AtomicReference<>();
        try {
            Future<MvcResult> remove = startRequestHoldingTransaction(executor,
                    delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()),
                    removeResponse, removeDone, allowRemoveCommit);
            assertTrue(removeDone.await(10, TimeUnit.SECONDS));
            assertEquals(200, responseCode(removeResponse.get()));

            Future<MvcResult> resign = executor.submit(() -> mockMvc.perform(
                    post("/admin/hr/resign/save").header("token", adminToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":" + employeeId + ",\"leaveDate\":\""
                                    + today + "\",\"reasonCode\":\"1\"}")).andReturn());
            awaitBlockedOrDone(resign, 1);
            allowRemoveCommit.countDown();
            remove.get(15, TimeUnit.SECONDS);
            MvcResult resignResult = resign.get(15, TimeUnit.SECONDS);

            assertEquals(200, responseCode(removeResponse.get()));
            assertEquals(201, responseCode(resignResult));
            assertEquals("员工档案不存在", responseMessage(resignResult));
            assertEquals(0, count("SELECT COUNT(*) FROM hr_resign WHERE employee_id = "
                    + employeeId));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT is_deleted FROM hr_employee WHERE id = ?", Integer.class, employeeId));
        } finally {
            allowRemoveCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void removeWaitsForUpdateSoDeletedArchiveCannotBeEdited() throws Exception {
        long employeeId = insertEmployee("T3774204", null, "T377编辑删除并发", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch removeDone = new CountDownLatch(1);
        CountDownLatch allowRemoveCommit = new CountDownLatch(1);
        AtomicReference<MvcResult> removeResponse = new AtomicReference<>();
        try {
            Future<MvcResult> remove = startRequestHoldingTransaction(executor,
                    delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()),
                    removeResponse, removeDone, allowRemoveCommit);
            assertTrue(removeDone.await(10, TimeUnit.SECONDS));
            assertEquals(200, responseCode(removeResponse.get()));

            Future<MvcResult> update = executor.submit(() -> mockMvc.perform(
                    updateEmployee("{\"id\":" + employeeId + ",\"name\":\"T377改后\","
                            + "\"phone\":\"13800003795\",\"hireDate\":\"" + today + "\","
                            + "\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                    .andReturn());
            awaitBlockedOrDone(update, 1);
            allowRemoveCommit.countDown();
            remove.get(15, TimeUnit.SECONDS);
            MvcResult updateResult = update.get(15, TimeUnit.SECONDS);

            assertEquals(200, responseCode(removeResponse.get()));
            assertEquals(201, responseCode(updateResult));
            assertEquals("员工档案不存在", responseMessage(updateResult));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT is_deleted FROM hr_employee WHERE id = ?", Integer.class, employeeId));
        } finally {
            allowRemoveCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void removeReleasesTheIdCardButBlocksAccountsContractsDocumentsAndOtherChanges() throws Exception {
        long removable = insertEmployee("T3774001", null, "录入错误", ROOT_DEPT, POST_PRIMARY,
                today, 1, "110101199003079999");
        mockMvc.perform(delete("/admin/hr/employee/remove/" + removable).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        var deleted = jdbcTemplate.queryForMap(
                "SELECT is_deleted, id_card FROM hr_employee WHERE id = ?", removable);
        assertEquals(1, ((Number) deleted.get("IS_DELETED")).intValue());
        assertNull(deleted.get("ID_CARD"));

        // 身份证释放后可以再次建档。
        mockMvc.perform(saveEmployee("\"name\":\"重建\",\"phone\":\"13800003781\",\"hireDate\":\""
                        + today + "\",\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY
                        + ",\"idCard\":\"110101199003079999\"}"))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee WHERE id_card = "
                + "'110101199003079999' AND is_deleted = 0"));

        long bound = insertEmployee("T3774002", insertUser(37715L, "t377-del-bound", "绑定", "138",
                ROOT_DEPT, 1), "绑定了账号", ROOT_DEPT, POST_PRIMARY, today, 1, null);
        expectDeleteReject(bound, "该员工已关联账号，不允许删除");

        long contracted = insertEmployee("T3774003", null, "有合同", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        jdbcTemplate.update("INSERT INTO hr_employee_contract (employee_id, contract_type, start_date, "
                + "status, is_deleted) VALUES (?, 1, ?, 1, 0)", contracted, today);
        expectDeleteReject(contracted, "该员工存在劳动合同，不允许删除");

        long transferred = insertEmployee("T3774004", null, "有单据", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        jdbcTemplate.update("INSERT INTO hr_transfer (employee_id, dept_id, new_dept_id, new_post_id, "
                + "effective_date, status, is_deleted) VALUES (?, ?, ?, ?, ?, 0, 0)",
                transferred, ROOT_DEPT, CHILD_DEPT, POST_PRIMARY, today);
        expectDeleteReject(transferred, "该员工存在人事单据，不允许删除");

        long changed = insertEmployee("T3774005", null, "有异动", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        insertChange(changed, 3, ROOT_DEPT, POST_PRIMARY, today);
        expectDeleteReject(changed, "该员工存在入职之外的人事异动，不允许删除");

        // 仅有系统写入的入职异动时仍可删除。
        long onlyEntry = insertEmployee("T3774006", null, "只有入职", ROOT_DEPT, POST_PRIMARY,
                today, 1, null);
        insertChange(onlyEntry, 1, ROOT_DEPT, POST_PRIMARY, today);
        mockMvc.perform(delete("/admin/hr/employee/remove/" + onlyEntry).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void optionEndpointsReturnOnlyEnabledAndUnboundCandidatesUnderThePageGate() throws Exception {
        long boundUser = insertUser(37716L, "t377-opt-bound", "已绑", "138", ROOT_DEPT, 1);
        long boundEmployee = insertEmployee("T3775001", boundUser, "已绑员工", ROOT_DEPT,
                POST_PRIMARY, today, 1, null);
        insertUser(37717L, "t377-opt-free", "空闲", "138", ROOT_DEPT, 1);
        insertUser(37718L, "t377-opt-off", "停用", "138", ROOT_DEPT, 0);

        mockMvc.perform(get("/admin/hr/employee/accounts").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].username", hasItem("t377-opt-free")))
                .andExpect(jsonPath("$.data[*].username", not(hasItem("t377-opt-bound"))))
                .andExpect(jsonPath("$.data[*].username", not(hasItem("t377-opt-off"))));

        // 编辑已绑档案时，自身的账号要留在候选里。
        mockMvc.perform(get("/admin/hr/employee/accounts")
                        .param("employeeId", String.valueOf(boundEmployee))
                        .header("token", adminToken()))
                .andExpect(jsonPath("$.data[*].username", hasItem("t377-opt-bound")))
                .andExpect(jsonPath("$.data[*].username", hasItem("t377-opt-free")));

        mockMvc.perform(get("/admin/hr/employee/depts").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItem("T377总部")));

        mockMvc.perform(get("/admin/hr/employee/posts").header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItem("T377主岗")))
                .andExpect(jsonPath("$.data[*].name", not(hasItem("T377停用岗"))));

        insertEmployee("T3775002", null, "T377在职上级", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(100), 1, null);
        insertEmployee("T3775003", null, "T377离职上级", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(100), 0, null);
        mockMvc.perform(get("/admin/hr/employee/leaders").header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItem("T377在职上级")))
                .andExpect(jsonPath("$.data[*].name", not(hasItem("T377离职上级"))));
    }

    @Test
    void leaderOptionsAreScopedLikeTheListSoTheDropdownCannotEnumerateEveryone() throws Exception {
        long selfUser = insertUser(37731L, "t377-leader-self", "下拉本人", "13800003731", ROOT_DEPT, 1);
        insertEmployee("T3775101", selfUser, "T377下拉本人档案", ROOT_DEPT, POST_PRIMARY,
                today.minusDays(10), 1, null);
        insertEmployee("T3775102", null, "T377他部上级", OTHER_DEPT, POST_PRIMARY,
                today.minusDays(10), 1, null);

        insertRole(3776L, 5);
        grantRoleTo(3776L, selfUser);

        // 仅本人档：下拉里看不见其他部门的在职档案（此前这里会漏出全公司在职名单）。
        mockMvc.perform(get("/admin/hr/employee/leaders")
                        .header("token", token(37731L, "t377-leader-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItem("T377下拉本人档案")))
                .andExpect(jsonPath("$.data[*].name", not(hasItem("T377他部上级"))));
    }

    @Test
    void saveBackfillsBlankNameAndPhoneFromBoundAccount() throws Exception {
        long userId = insertUser(37732L, "t377-backfill", "账号回填名", "13900003732", ROOT_DEPT, 1);

        mockMvc.perform(saveEmployee("\"userId\":" + userId + ",\"name\":\"\",\"phone\":\"\","
                        + "\"hireDate\":\"" + today + "\",\"deptId\":" + ROOT_DEPT
                        + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        var row = jdbcTemplate.queryForMap(
                "SELECT name, phone FROM hr_employee WHERE user_id = ? AND is_deleted = 0", userId);
        assertEquals("账号回填名", row.get("NAME"));
        assertEquals("13900003732", row.get("PHONE"));
    }

    @Test
    void accountsSaveUpdateAndRehireEnforceDataScopeAgainstCrossDeptWrite() throws Exception {
        long operator = insertUser(37733L, "t377-scoped-op", "范围操作员", "13800003733", CHILD_DEPT, 1);
        long freeChild = insertUser(37734L, "t377-free-child", "子部空闲", "13800003734", CHILD_DEPT, 1);
        long freeOther = insertUser(37735L, "t377-free-other", "他部空闲", "13800003735", OTHER_DEPT, 1);
        long boundOtherUser = insertUser(37736L, "t377-bound-other", "他部已绑", "13800003736", OTHER_DEPT, 1);
        long otherEmp = insertEmployee("T3775201", boundOtherUser, "他部员工", OTHER_DEPT, POST_PRIMARY,
                today.minusDays(20), 1, null);
        long childResigned = insertEmployee("T3775202", null, "子部离职", CHILD_DEPT, POST_PRIMARY,
                today.minusDays(50), 0, null);

        insertRole(3781L, 3);
        grantButton(3781L, "hr:employee:add");
        grantButton(3781L, "hr:employee:edit");
        grantButton(3781L, "hr:employee:rehire");
        grantRoleTo(3781L, operator);

        String opToken = token(operator, "t377-scoped-op");

        // accounts 只能看到自己范围内的空闲账号，不能靠 employeeId 窥探范围外绑定账号。
        mockMvc.perform(get("/admin/hr/employee/accounts").header("token", opToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].username", hasItem("t377-free-child")))
                .andExpect(jsonPath("$.data[*].username", not(hasItem("t377-free-other"))));
        mockMvc.perform(get("/admin/hr/employee/accounts")
                        .param("employeeId", String.valueOf(otherEmp))
                        .header("token", opToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));

        // 跨部门建档或绑定范围外账号必须被拒绝。
        mockMvc.perform(post("/admin/hr/employee/save").header("token", opToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越权\",\"phone\":\"13800003799\",\"hireDate\":\"" + today
                                + "\",\"deptId\":" + OTHER_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标部门不在数据范围内"));
        mockMvc.perform(post("/admin/hr/employee/save").header("token", opToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + freeOther + ",\"name\":\"越权绑\",\"phone\":\"13800003799\","
                                + "\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("账号不存在"));

        // 范围内建档成功，再尝试 update 挪到范围外部门 / 补绑范围外账号被拒绝。
        mockMvc.perform(post("/admin/hr/employee/save").header("token", opToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + freeChild + ",\"name\":\"子部新档\",\"phone\":\"13800003798\","
                                + "\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(200));
        long createdId = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE user_id = ? AND is_deleted = 0", Long.class, freeChild);
        mockMvc.perform(put("/admin/hr/employee/update").header("token", opToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + createdId + ",\"name\":\"改部\",\"phone\":\"13800003798\","
                                + "\"hireDate\":\"" + today + "\",\"deptId\":" + OTHER_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标部门不在数据范围内"));

        // 再入职也不能将员工挪到范围外部门。
        mockMvc.perform(post("/admin/hr/employee/" + childResigned + "/rehire").header("token", opToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hireDate\":\"" + today + "\",\"deptId\":" + OTHER_DEPT
                                + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标部门不在数据范围内"));
    }

    @Test
    void statsCountOnboardAndPendingOnboardWithinTheDataScope() throws Exception {
        insertEmployee("T3776001", null, "在职一", ROOT_DEPT, POST_PRIMARY, today.minusDays(1), 1, null);
        insertEmployee("T3776002", null, "待入职一", ROOT_DEPT, POST_PRIMARY, today.plusDays(9), 1, null);
        insertEmployee("T3776003", null, "离职一", ROOT_DEPT, POST_PRIMARY, today.minusDays(9), 0, null);

        mockMvc.perform(get("/admin/hr/employee/stats").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.onboard").value(1))
                .andExpect(jsonPath("$.data.pendingOnboard").value(1))
                .andExpect(jsonPath("$.data.contractExpiring").value(0));
    }

    @Test
    void archivesCreatedThroughTheHrApiAreProtectedOnTheUserScreen() throws Exception {
        long userId = insertUser(37719L, "t377-link", "联动", "13800003782", ROOT_DEPT, 1);
        long dept = insertDept(3774L, 0, ",0," + 3774 + ",", "T377档案部门");
        long post = insertPost(37703L, "t377_link_post", 1);

        mockMvc.perform(saveEmployee("\"userId\":" + userId + ",\"name\":\"联动\","
                        + "\"phone\":\"13800003782\",\"hireDate\":\"" + today + "\","
                        + "\"deptId\":" + dept + ",\"postId\":" + post + "}"))
                .andExpect(jsonPath("$.code").value(200));

        // 无账号档案（待入职）也算部门/岗位引用；账号归属另一个部门，避免「部门存在用户」先拦。
        long archiveDept = insertDept(3775L, 0, ",0," + 3775 + ",", "T377无账号档案部门");
        long archivePost = insertPost(37704L, "t377_archive_post", 1);
        mockMvc.perform(saveEmployee("\"name\":\"待入职\",\"phone\":\"13800003783\","
                        + "\"hireDate\":\"" + today.plusDays(20) + "\","
                        + "\"deptId\":" + archiveDept + ",\"postId\":" + archivePost + "}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(put("/admin/system/sysUser/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + userId + ",\"deptId\":" + CHILD_DEPT + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "该用户已绑定人事档案，部门与岗位由人事档案维护，不允许在此修改"));
        mockMvc.perform(delete("/admin/system/sysUser/remove/" + userId).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该用户已绑定人事档案，不允许删除，请先办理离职"));
        mockMvc.perform(delete("/admin/system/sysDept/remove/" + archiveDept).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该部门存在人事档案，不允许删除"));
        mockMvc.perform(delete("/admin/system/sysPost/remove/" + archivePost).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该岗位存在人事档案，不能删除"));
    }

    @Test
    void employeeContractsEndpointUsesTheEmployeePageGrantAndScopeWithoutTheContractPage()
            throws Exception {
        long selfUser = insertUser(37740L, "t377-contracts-self", "T377合同本人", "138",
                ROOT_DEPT, 1);
        long selfEmployee = insertEmployee("T3776101", selfUser, "T377合同本人", ROOT_DEPT,
                POST_PRIMARY, today.minusDays(10), 1, null);
        long otherEmployee = insertEmployee("T3776102", null, "T377合同他部", OTHER_DEPT,
                POST_PRIMARY, today.minusDays(10), 1, null);
        insertContractRow(selfEmployee, 1, today.minusDays(10), today.plusDays(300));
        insertContractRow(otherEmployee, 1, today.minusDays(10), today.plusDays(300));

        long pageOnlyUser = insertUser(37741L, "t377-contracts-page", "T377合同页", "138",
                ROOT_DEPT, 1);
        insertRole(3777L, 1);
        grantRoleTo(3777L, pageOnlyUser);

        mockMvc.perform(get("/admin/hr/employee/" + selfEmployee + "/contracts")
                        .header("token", token(pageOnlyUser, "t377-contracts-page")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].employeeNo", hasItem("T3776101")));
        // 只授员工页、不授合同页：旧借用合同页端点 205，员工页端点 200。
        mockMvc.perform(get("/admin/hr/contract/by-employee/" + selfEmployee)
                        .header("token", token(pageOnlyUser, "t377-contracts-page")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 五档范围：仅本人档只能读自己档案的合同，范围外档案按「员工档案不存在」拒绝。
        insertRole(3778L, 5);
        grantRoleTo(3778L, selfUser);
        mockMvc.perform(get("/admin/hr/employee/" + selfEmployee + "/contracts")
                        .header("token", token(selfUser, "t377-contracts-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1));
        mockMvc.perform(get("/admin/hr/employee/" + otherEmployee + "/contracts")
                        .header("token", token(selfUser, "t377-contracts-self")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));

        long noGrant = insertUser(37742L, "t377-contracts-none", "T377无权", "138", ROOT_DEPT, 1);
        mockMvc.perform(get("/admin/hr/employee/" + selfEmployee + "/contracts")
                        .header("token", token(noGrant, "t377-contracts-none")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    private void insertContractRow(long employeeId, int type, LocalDate start, LocalDate end) {
        jdbcTemplate.update("INSERT INTO hr_employee_contract (employee_id, contract_type, "
                + "start_date, end_date, status, is_deleted) VALUES (?, ?, ?, ?, 1, 0)",
                employeeId, type, start, end);
    }

    @Test
    void employeeRoutesRequireThePageGrantAndWritesRequireTheirButtonPoint() throws Exception {
        insertRole(3780L, 1);
        insertScopedUser(37720L, "t377-page-only", ROOT_DEPT, 3780L);

        mockMvc.perform(employeePage(37720L, "t377-page-only"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/hr/employee/save").header("token", token(37720L, "t377-page-only"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"甲\",\"phone\":\"13800003783\",\"hireDate\":\"" + today
                                + "\",\"deptId\":" + ROOT_DEPT + ",\"postId\":" + POST_PRIMARY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    // ---------------- 请求构造 ----------------

    private MockHttpServletRequestBuilder rehireRequest(long employeeId) {
        return post("/admin/hr/employee/" + employeeId + "/rehire").header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"hireDate\":\"" + today + "\",\"deptId\":" + CHILD_DEPT
                        + ",\"postId\":" + POST_PRIMARY + "}");
    }

    private static int responseCode(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.code");
    }

    private static String responseMessage(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.message");
    }

    private void awaitBlockedSessions(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE SESSION_STATE = 'BLOCKED'",
                    Integer.class);
            if (blocked != null && blocked >= expected) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("并发请求未阻塞在行锁上");
    }

    private void awaitBlockedOrDone(Future<?> future, int expectedBlocked) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (future.isDone()) {
                return;
            }
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE SESSION_STATE = 'BLOCKED'",
                    Integer.class);
            if (blocked != null && blocked >= expectedBlocked) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("并发请求既未阻塞在行锁上也未完成");
    }

    private Future<MvcResult> startRequestHoldingTransaction(
            ExecutorService executor, MockHttpServletRequestBuilder request,
            AtomicReference<MvcResult> response, CountDownLatch completed,
            CountDownLatch allowCommit) {
        return executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
            try {
                MvcResult result = mockMvc.perform(request).andReturn();
                response.set(result);
                completed.countDown();
                awaitLatch(allowCommit);
                return result;
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", interrupted);
        }
    }

    private MockHttpServletRequestBuilder employeePage(long userId, String username) {
        return get("/admin/hr/employee/1/10").header("token", token(userId, username));
    }

    /** 参数是字段列表（不含外层花括号），helper 统一补成 JSON 对象。 */
    private MockHttpServletRequestBuilder saveEmployee(String fields) {
        return post("/admin/hr/employee/save").header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content("{" + trimTrailingBrace(fields) + "}");
    }

    private static String trimTrailingBrace(String fields) {
        String trimmed = fields == null ? "" : fields.trim();
        return trimmed.endsWith("}") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private MockHttpServletRequestBuilder updateEmployee(String body) {
        return put("/admin/hr/employee/update").header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content(ensureObject(body));
    }

    private static String ensureObject(String body) {
        String trimmed = body == null ? "" : body.trim();
        return trimmed.startsWith("{") && trimmed.endsWith("}") ? trimmed : "{" + trimmed + "}";
    }

    private void expectSaveReject(String body, String message) throws Exception {
        mockMvc.perform(saveEmployee(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectUpdateReject(String body, String message) throws Exception {
        mockMvc.perform(updateEmployee(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectDeleteReject(long employeeId, String message) throws Exception {
        mockMvc.perform(delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void assertTotal(long userId, String username, int expected) throws Exception {
        mockMvc.perform(employeePage(userId, username))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(expected));
    }

    // ---------------- 夹具 ----------------

    private long insertDept(long id, long parentId, String ancestors, String name) {
        if (count("SELECT COUNT(*) FROM sys_dept WHERE id = " + id) == 0) {
            jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, "
                    + "status, is_deleted) VALUES (?, ?, ?, ?, 1, 1, 0)",
                    id, parentId, ancestors, name);
        }
        return id;
    }

    private long insertPost(long id, String name, int status) {
        if (count("SELECT COUNT(*) FROM sys_post WHERE id = " + id) == 0) {
            jdbcTemplate.update("INSERT INTO sys_post (id, post_code, name, sort_value, status, is_deleted) "
                    + "VALUES (?, ?, ?, 1, ?, 0)", id, "t377_" + id, name, status);
        }
        return id;
    }

    private long insertUser(long id, String username, String name, String phone, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, ?, ?, ?, 0)", id, username, name, phone, deptId, status);
        return id;
    }

    private void insertScopedUser(long id, String username, Long deptId, long roleId) {
        insertUser(id, username, username, "138", deptId, 1);
        grantRoleTo(roleId, id);
    }

    private void grantRoleTo(long roleId, long userId) {
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                userId, roleId);
    }

    private void grantButton(long roleId, String perms) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                Long.class, perms);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void insertRole(long id, int dataScope, long... customDepts) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", id, "t377角色" + id, "t377_role_" + id, dataScope);
        for (long deptId : customDepts) {
            jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                    id, deptId);
        }
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                Long.class, EMPLOYEE_PAGE);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                id, menuId);
    }

    private long insertEmployee(String employeeNo, Long userId, String name, long deptId, long postId,
                                LocalDate hireDate, int status, String idCard) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, id_card, "
                        + "dept_id, post_id, hire_date, status, is_deleted) "
                        + "VALUES (?, ?, ?, '13800003700', 0, ?, ?, ?, ?, ?, 0)",
                employeeNo, userId, name, idCard, deptId, postId, hireDate, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0", Long.class, employeeNo);
    }

    private void insertChange(long employeeId, int changeType, long deptId, long postId,
                              LocalDate effectiveDate) {
        jdbcTemplate.update("INSERT INTO hr_employee_change (employee_id, change_type, dept_id, post_id, "
                        + "effective_date, operator_user_id, is_deleted) VALUES (?, ?, ?, ?, ?, 1, 0)",
                employeeId, changeType, deptId, postId, effectiveDate);
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }
}
