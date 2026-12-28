package com.lautung.lingshu.oa.hr;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;
import java.time.LocalDate;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #378 的劳动合同合同（ADR 0071 §劳动合同）：新增的类型/起止日期命名 201、无固定期限强制清空
 * {@code end_date}、续签同事务「旧置已续签 + 新置生效」且不写异动、非生效合同拒绝续签/终止、
 * 到期与 30 天内到期的派生筛选与员工页统计卡/行角标、五档数据范围（列表与详情一致、ID 不能绕过），
 * 以及有合同档案的删除保护。
 *
 * <p>夹具统一 T378/t378 前缀；拒绝用例先钉 {@code $.message}（ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class HrContractContractTest {

    private static final String CONTRACT_PAGE = "/business/hr/contract";
    private static final String EMPLOYEE_PAGE = "/business/hr/employee";
    private static final long ROOT_DEPT = 3780L;
    private static final long CHILD_DEPT = 3781L;
    private static final long GRAND_DEPT = 3782L;
    private static final long OTHER_DEPT = 3783L;
    private static final long POST_PRIMARY = 37801L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void seedOrganization() {
        insertDept(ROOT_DEPT, 0, ",0," + ROOT_DEPT + ",", "T378总部");
        insertDept(CHILD_DEPT, ROOT_DEPT, ",0," + ROOT_DEPT + "," + CHILD_DEPT + ",", "T378研发部");
        insertDept(GRAND_DEPT, CHILD_DEPT,
                ",0," + ROOT_DEPT + "," + CHILD_DEPT + "," + GRAND_DEPT + ",", "T378前端组");
        insertDept(OTHER_DEPT, 0, ",0," + OTHER_DEPT + ",", "T378销售部");
        insertPost(POST_PRIMARY, "T378主岗");
    }

    @AfterEach
    void cleanFixtures() {
        String fixtures = "(SELECT id FROM hr_employee WHERE employee_no LIKE 'T378%')";
        jdbcTemplate.update("DELETE FROM hr_employee_contract WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_employee_change WHERE employee_id IN " + fixtures);
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'T378%'");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't378%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't378%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 3780 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 3780 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 3780 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 't378%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'T378%'");
    }

    @Test
    void saveValidatesEmployeeTypeAndDatesAndNormalisesTheEndDate() throws Exception {
        long employeeId = insertEmployee("T3781001", null, "T378甲", ROOT_DEPT, today.minusDays(1));

        // 固定期限：起止日期必填且不早于开始日期。
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":1,"
                + "\"startDate\":\"2026-01-01\"}", "结束日期不能为空");
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":1,"
                        + "\"startDate\":\"2026-01-01\",\"endDate\":\"2025-12-31\"}",
                "结束日期不能早于开始日期");
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":1,"
                + "\"endDate\":\"2027-01-01\"}", "开始日期不能为空");
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":9,"
                + "\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\"}", "合同类型不正确");
        expectSaveReject("{\"employeeId\":99999999,\"contractType\":1,"
                + "\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\"}", "员工档案不存在");

        saveContract("{\"employeeId\":" + employeeId + ",\"contractType\":1,"
                + "\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\","
                + "\"signedDate\":\"2026-01-01\"}");

        var fixed = jdbcTemplate.queryForMap("SELECT contract_type, start_date, end_date, signed_date, "
                + "status FROM hr_employee_contract WHERE employee_id = ?", employeeId);
        assertEquals(1, ((Number) fixed.get("CONTRACT_TYPE")).intValue());
        assertEquals("2026-01-01", String.valueOf(fixed.get("START_DATE")));
        assertEquals("2027-01-01", String.valueOf(fixed.get("END_DATE")));
        assertEquals(1, ((Number) fixed.get("STATUS")).intValue());

        // 无固定期限：即使传了结束日期也强制清空。
        long otherId = insertEmployee("T3781002", null, "T378乙", ROOT_DEPT, today.minusDays(1));
        saveContract("{\"employeeId\":" + otherId + ",\"contractType\":2,"
                + "\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\"}");
        assertNull(jdbcTemplate.queryForMap(
                "SELECT end_date, status FROM hr_employee_contract WHERE employee_id = ?", otherId)
                .get("END_DATE"));

        // 实习/劳务同样要求结束日期。
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":3,"
                + "\"startDate\":\"2026-01-01\"}", "结束日期不能为空");
        expectSaveReject("{\"employeeId\":" + employeeId + ",\"contractType\":4,"
                + "\"startDate\":\"2026-01-01\"}", "结束日期不能为空");
    }

    @Test
    void renewMarksTheOldContractRenewedAndInsertsANewActiveOneWithoutWritingAChange() throws Exception {
        long employeeId = insertEmployee("T3782001", null, "T378续签", ROOT_DEPT, today.minusDays(400));
        long oldId = insertContract(employeeId, 1, today.minusYears(1), today.plusDays(10), 1);

        renewContract(oldId, "{\"contractType\":1,\"startDate\":\"" + today.plusDays(11)
                + "\",\"endDate\":\"" + today.plusYears(1) + "\"}");

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_employee_contract WHERE id = ?", Integer.class, oldId));
        var created = jdbcTemplate.queryForMap("SELECT employee_id, contract_type, start_date, end_date, "
                + "status FROM hr_employee_contract WHERE id <> ? AND employee_id = ?", oldId, employeeId);
        assertEquals(employeeId, ((Number) created.get("EMPLOYEE_ID")).longValue());
        assertEquals(1, ((Number) created.get("CONTRACT_TYPE")).intValue());
        assertEquals(today.plusDays(11).toString(), String.valueOf(created.get("START_DATE")));
        assertEquals(today.plusYears(1).toString(), String.valueOf(created.get("END_DATE")));
        assertEquals(1, ((Number) created.get("STATUS")).intValue());
        // 续签只写合同行，不写异动（ADR 0071）。
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId));

        // 旧合同已不再是生效态：再续签/终止都是命名 201。
        expectRenewReject(oldId, "{\"contractType\":1,\"startDate\":\"2027-01-01\","
                + "\"endDate\":\"2028-01-01\"}", "仅生效合同可续签");
        expectTerminateReject(oldId, "仅生效合同可终止");

        // 续签同样校验起止日期。
        long freshId = insertContract(employeeId, 2, today.minusDays(1), null, 1);
        expectRenewReject(freshId, "{\"contractType\":1,\"startDate\":\"2027-01-01\"}",
                "结束日期不能为空");
        expectRenewReject(freshId, "{\"contractType\":9,\"startDate\":\"2027-01-01\","
                + "\"endDate\":\"2028-01-01\"}", "合同类型不正确");
    }

    @Test
    void renewAndTerminateRefreshUpdateTime() throws Exception {
        long employeeId = insertEmployee("T3782101", null, "T378时间", ROOT_DEPT, today.minusDays(400));
        Timestamp old = Timestamp.valueOf("2000-01-01 00:00:00");

        long renewId = insertContract(employeeId, 1, today.minusYears(1), today.plusDays(10), 1);
        jdbcTemplate.update("UPDATE hr_employee_contract SET update_time = ? WHERE id = ?", old, renewId);
        renewContract(renewId, "{\"contractType\":1,\"startDate\":\"" + today.plusDays(11)
                + "\",\"endDate\":\"" + today.plusYears(1) + "\"}");
        Timestamp renewed = jdbcTemplate.queryForObject(
                "SELECT update_time FROM hr_employee_contract WHERE id = ?", Timestamp.class, renewId);
        assertTrue(renewed.after(old), "续签旧合同必须刷新 update_time");

        long terminateId = insertContract(employeeId, 1, today.minusDays(30), today.plusDays(300), 1);
        jdbcTemplate.update("UPDATE hr_employee_contract SET update_time = ? WHERE id = ?",
                old, terminateId);
        terminateContract(terminateId);
        Timestamp terminated = jdbcTemplate.queryForObject(
                "SELECT update_time FROM hr_employee_contract WHERE id = ?", Timestamp.class, terminateId);
        assertTrue(terminated.after(old), "终止合同必须刷新 update_time");
    }

    @Test
    void terminateOnlyAcceptsAnActiveContract() throws Exception {
        long employeeId = insertEmployee("T3782002", null, "T378终止", ROOT_DEPT, today.minusDays(60));
        long activeId = insertContract(employeeId, 1, today.minusDays(30), today.plusDays(300), 1);

        terminateContract(activeId);
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_employee_contract WHERE id = ?", Integer.class, activeId));

        expectTerminateReject(activeId, "仅生效合同可终止");
        expectRenewReject(activeId, "{\"contractType\":1,\"startDate\":\"2027-01-01\","
                + "\"endDate\":\"2028-01-01\"}", "仅生效合同可续签");
    }

    @Test
    void pageFiltersByKeywordDeptTypeAndTheDerivedExpiredAndExpiringStatuses() throws Exception {
        long alice = insertEmployee("T3783001", null, "T378爱丽丝", CHILD_DEPT, today.minusDays(300));
        long bob = insertEmployee("T3783002", null, "T378鲍勃", GRAND_DEPT, today.minusDays(300));
        long carol = insertEmployee("T3783003", null, "T378卡罗尔", OTHER_DEPT, today.minusDays(300));

        // 边界：end_date = 今天 与 = 今天+30 都算「30 天内到期」；= 今天-1 算「已到期」。
        insertContract(alice, 1, today.minusYears(1), today, 1);
        insertContract(alice, 3, today.minusDays(60), today.plusDays(30), 1);
        insertContract(bob, 1, today.minusYears(2), today.minusDays(1), 1);
        insertContract(bob, 2, today.minusDays(100), null, 1);
        insertContract(carol, 4, today.minusYears(1), today.minusYears(1), 2);
        insertContract(carol, 1, today.minusYears(1), today.plusDays(400), 3);

        // 管理员（无数据范围限制）看到 6 行。
        mockMvc.perform(contractPage(adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(6))
                .andExpect(jsonPath("$.data.records[*].employeeNo",
                        hasItems("T3783001", "T3783002", "T3783003")));

        mockMvc.perform(contractPage(adminToken()).param("status", "1"))
                .andExpect(jsonPath("$.data.total").value(4));
        mockMvc.perform(contractPage(adminToken()).param("status", "2"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3783003"));
        mockMvc.perform(contractPage(adminToken()).param("status", "3"))
                .andExpect(jsonPath("$.data.total").value(1));
        // 已到期 = 生效且 end_date < 今天（不含无固定期限）。
        mockMvc.perform(contractPage(adminToken()).param("status", "4"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3783002"));
        // 30 天内到期 = 生效且 end_date BETWEEN 今天 AND 今天+30。
        mockMvc.perform(contractPage(adminToken()).param("status", "5"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].employeeNo", hasItems("T3783001")));

        mockMvc.perform(contractPage(adminToken()).param("contractType", "1"))
                .andExpect(jsonPath("$.data.total").value(3));
        mockMvc.perform(contractPage(adminToken()).param("keyword", "卡罗尔"))
                .andExpect(jsonPath("$.data.total").value(2));
        mockMvc.perform(contractPage(adminToken()).param("deptId", String.valueOf(CHILD_DEPT)))
                .andExpect(jsonPath("$.data.total").value(4));
        // 非法状态值不放开成全表。
        mockMvc.perform(contractPage(adminToken()).param("status", "9"))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void deptFilterOnMissingOrDeletedDepartmentReturnsZeroRows() throws Exception {
        long employeeId = insertEmployee("T3783101", null, "T378空子树", ROOT_DEPT,
                today.minusDays(1));
        insertContract(employeeId, 1, today.minusDays(10), today.plusDays(300), 1);
        long deletedDept = insertDept(3789L, 0, ",0,3789,", "T378已删部门");
        jdbcTemplate.update("UPDATE sys_dept SET is_deleted = 1 WHERE id = ?", deletedDept);

        mockMvc.perform(contractPage(adminToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        // 显式 deptId 解析为空子树（部门不存在/已删除）：拼恒假条件得零行，不能退化为不过滤。
        mockMvc.perform(contractPage(adminToken()).param("deptId", "9999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(contractPage(adminToken()).param("deptId", String.valueOf(deletedDept)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void listDetailAndByEmployeeApplyTheSameFiveTierDataScope() throws Exception {
        long selfUser = insertUser(37801L, "t378-self", "本人", ROOT_DEPT, 1);
        long activeId = insertEmployee("T3784001", selfUser, "T378在职本人", ROOT_DEPT,
                today.minusDays(10));
        long childId = insertEmployee("T3784002", null, "T378子部", CHILD_DEPT, today.minusDays(5));
        long grandId = insertEmployee("T3784003", null, "T378孙部", GRAND_DEPT, today.minusDays(5));
        long otherId = insertEmployee("T3784004", null, "T378其他部", OTHER_DEPT, today.minusDays(5));

        long activeContract = insertContract(activeId, 1, today.minusDays(10), today.plusDays(300), 1);
        insertContract(childId, 1, today.minusDays(10), today.plusDays(300), 1);
        insertContract(grandId, 1, today.minusDays(10), today.plusDays(300), 1);
        insertContract(otherId, 1, today.minusDays(10), today.plusDays(300), 1);

        insertRole(3780L, 1);
        insertRole(3781L, 2, GRAND_DEPT);
        insertRole(3782L, 3);
        insertRole(3783L, 4);
        insertRole(3784L, 5);
        insertRole(3785L, 3);
        insertScopedUser(37802L, "t378-all", ROOT_DEPT, 3780L);
        insertScopedUser(37803L, "t378-custom", ROOT_DEPT, 3781L);
        insertScopedUser(37804L, "t378-own", ROOT_DEPT, 3782L);
        insertScopedUser(37805L, "t378-below", CHILD_DEPT, 3783L);
        grantRoleTo(3784L, selfUser);
        grantButtons(3784L);
        insertScopedUser(37806L, "t378-nodept", null, 3785L);

        assertTotal(37802L, "t378-all", 4);
        assertTotal(37803L, "t378-custom", 1);
        assertTotal(37804L, "t378-own", 1);
        assertTotal(37805L, "t378-below", 2);
        assertTotal(selfUser, "t378-self", 1);
        assertTotal(37806L, "t378-nodept", 0);

        // 详情同档：范围外靠 ID 也读不到。
        mockMvc.perform(get("/admin/hr/contract/get/" + activeContract)
                        .header("token", token(selfUser, "t378-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.employeeNo").value("T3784001"))
                .andExpect(jsonPath("$.data.deptName").value("T378总部"));
        long outside = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = 'T3784004'", Long.class);
        long outsideContract = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee_contract WHERE employee_id = ?", Long.class, outside);
        mockMvc.perform(get("/admin/hr/contract/get/" + outsideContract)
                        .header("token", token(selfUser, "t378-self")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("劳动合同不存在"));

        // 按员工查询同档：范围外的员工看不到任何合同行（不泄露存在性）。
        mockMvc.perform(get("/admin/hr/contract/by-employee/" + activeId)
                        .header("token", token(selfUser, "t378-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].id", hasItems((int) activeContract)));
        mockMvc.perform(get("/admin/hr/contract/by-employee/" + outside)
                        .header("token", token(selfUser, "t378-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));

        // 写动作同样不能靠 ID 绕过：范围外续签/终止按「劳动合同不存在」拒绝。
        mockMvc.perform(post("/admin/hr/contract/" + outsideContract + "/terminate")
                        .header("token", token(selfUser, "t378-self")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("劳动合同不存在"));
        mockMvc.perform(post("/admin/hr/contract/" + outsideContract + "/renew")
                        .header("token", token(selfUser, "t378-self"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contractType\":1,\"startDate\":\"2027-01-01\","
                                + "\"endDate\":\"2028-01-01\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("劳动合同不存在"));
        // 新增合同的员工也必须落在范围内。
        mockMvc.perform(post("/admin/hr/contract/save")
                        .header("token", token(selfUser, "t378-self"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + outside + ",\"contractType\":1,"
                                + "\"startDate\":\"2027-01-01\",\"endDate\":\"2028-01-01\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));
    }

    @Test
    void employeeStatsAndRowBadgeCountExpiringAndExpiredContractsWithinTheDataScope() throws Exception {
        long expiring = insertEmployee("T3785001", null, "T378将到期", ROOT_DEPT, today.minusDays(300));
        long expired = insertEmployee("T3785002", null, "T378已到期", ROOT_DEPT, today.minusDays(300));
        long safe = insertEmployee("T3785003", null, "T378远期", ROOT_DEPT, today.minusDays(300));
        insertEmployee("T3785004", null, "T378无合同", ROOT_DEPT, today.minusDays(300));

        // 同一员工的两条生效合同都算合同计数（30 天内 + 已到期各一条）。
        insertContract(expiring, 1, today.minusYears(1), today.plusDays(15), 1);
        insertContract(expiring, 3, today.minusYears(1), today.minusDays(1), 1);
        insertContract(expired, 1, today.minusYears(1), today.minusDays(3), 1);
        insertContract(safe, 1, today.minusYears(1), today.plusDays(200), 1);
        insertContract(safe, 2, today.minusYears(1), null, 1);
        // 已续签/已终止的历史行不计入任何提醒。
        insertContract(expired, 1, today.minusYears(2), today.minusDays(400), 2);
        insertContract(safe, 1, today.minusYears(2), today.minusDays(400), 3);

        mockMvc.perform(get("/admin/hr/employee/stats").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.contractExpiring").value(1))
                .andExpect(jsonPath("$.data.contractExpired").value(2));

        // 行角标：30 天内到期的档案为 true，其余为 false。
        mockMvc.perform(employeePage(adminToken()).param("keyword", "T3785"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.records[?(@.employeeNo == 'T3785001')].contractExpiring")
                        .value(hasItems(true)))
                // 角标只标 30 天内到期；只有已到期合同的档案不亮角标。
                .andExpect(jsonPath("$.data.records[?(@.employeeNo == 'T3785002')].contractExpiring")
                        .value(hasItems(false)))
                .andExpect(jsonPath("$.data.records[?(@.employeeNo == 'T3785003')].contractExpiring")
                        .value(hasItems(false)));

        // 统计卡与角标同受数据范围约束：仅本人档只看到自己的档案与合同。
        long selfUser = insertUser(37807L, "t378-stat-self", "本人", ROOT_DEPT, 1);
        long mine = insertEmployee("T3785005", selfUser, "T378我的", ROOT_DEPT, today.minusDays(300));
        insertContract(mine, 1, today.minusYears(1), today.plusDays(5), 1);
        insertRole(3786L, 5);
        grantRoleTo(3786L, selfUser);

        mockMvc.perform(get("/admin/hr/employee/stats").header("token", token(selfUser, "t378-stat-self")))
                .andExpect(jsonPath("$.data.contractExpiring").value(1))
                .andExpect(jsonPath("$.data.contractExpired").value(0));
        mockMvc.perform(employeePage(token(selfUser, "t378-stat-self")))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].contractExpiring").value(true));
    }

    @Test
    void employeesWithALiveContractCannotBeDeletedUntilTheContractIsSoftDeleted() throws Exception {
        long employeeId = insertEmployee("T3786001", null, "T378有合同", ROOT_DEPT, today.minusDays(1));
        long contractId = insertContract(employeeId, 1, today.minusDays(1), today.plusDays(300), 1);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该员工存在劳动合同，不允许删除"));

        // 合同软删后不再算「存在未删除合同」，档案可删。
        jdbcTemplate.update("UPDATE hr_employee_contract SET is_deleted = 1 WHERE id = ?", contractId);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/admin/hr/employee/remove/" + employeeId).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void employeesOptionsListUnDeletedArchivesUnderTheContractPageGate() throws Exception {
        insertEmployee("T3787001", null, "T378候选一", ROOT_DEPT, today.minusDays(1));
        insertEmployee("T3787002", null, "T378候选二", CHILD_DEPT, today.minusDays(1));

        mockMvc.perform(get("/admin/hr/contract/employees").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].employeeNo",
                        hasItems("T3787001", "T3787002")));
    }

    @Test
    void contractRoutesRequireThePageGrantAndWritesRequireTheirButtonPoint() throws Exception {
        insertRole(3787L, 1);
        insertScopedUser(37808L, "t378-page-only", ROOT_DEPT, 3787L);

        mockMvc.perform(contractPage(token(37808L, "t378-page-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/hr/contract/save")
                        .header("token", token(37808L, "t378-page-only"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":1,\"contractType\":1,"
                                + "\"startDate\":\"2027-01-01\",\"endDate\":\"2028-01-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/hr/contract/1/terminate")
                        .header("token", token(37808L, "t378-page-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void contractDeptsEndpointWorksWithOnlyTheContractPageGrant() throws Exception {
        long disabledDept = insertDept(3784L, 0, ",0,3784,", "T378停用部门");
        jdbcTemplate.update("UPDATE sys_dept SET status = 0 WHERE id = ?", disabledDept);

        long roleId = 3789L;
        long userId = insertUser(37809L, "t378-contract-only", "T378合同页", ROOT_DEPT, 1);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0)", roleId, "T378合同页", "t378_contract_only");
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                Long.class, CONTRACT_PAGE);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
        grantRoleTo(roleId, userId);

        mockMvc.perform(get("/admin/hr/contract/depts")
                        .header("token", token(userId, "t378-contract-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItems("T378总部", "T378销售部")))
                .andExpect(jsonPath("$.data[*].name", not(hasItem("T378停用部门"))));
        // 只有合同页授予：不再借用员工档案页端点（旧端点对它是 205）。
        mockMvc.perform(get("/admin/hr/employee/depts")
                        .header("token", token(userId, "t378-contract-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        // 缺权限 205。
        long noGrant = insertUser(37810L, "t378-contract-none", "T378无权", ROOT_DEPT, 1);
        mockMvc.perform(get("/admin/hr/contract/depts")
                        .header("token", token(noGrant, "t378-contract-none")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    // ---------------- 请求构造 ----------------

    private MockHttpServletRequestBuilder contractPage(String token) {
        return get("/admin/hr/contract/1/50").header("token", token);
    }

    private MockHttpServletRequestBuilder employeePage(String token) {
        return get("/admin/hr/employee/1/50").header("token", token);
    }

    private void saveContract(String body) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void renewContract(long id, String body) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/" + id + "/renew").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void terminateContract(long id) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/" + id + "/terminate").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void expectSaveReject(String body, String message) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectRenewReject(long id, String body, String message) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/" + id + "/renew").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectTerminateReject(long id, String message) throws Exception {
        mockMvc.perform(post("/admin/hr/contract/" + id + "/terminate").header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void assertTotal(long userId, String username, int expected) throws Exception {
        mockMvc.perform(contractPage(token(userId, username)))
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

    private void insertPost(long id, String name) {
        if (count("SELECT COUNT(*) FROM sys_post WHERE id = " + id) == 0) {
            jdbcTemplate.update("INSERT INTO sys_post (id, post_code, name, sort_value, status, "
                    + "is_deleted) VALUES (?, ?, ?, 1, 1, 0)", id, "t378_" + id, name);
        }
    }

    private long insertUser(long id, String username, String name, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, '13800003700', ?, ?, 0)",
                id, username, name, deptId, status);
        return id;
    }

    private void insertScopedUser(long id, String username, Long deptId, long roleId) {
        insertUser(id, username, username, deptId, 1);
        grantRoleTo(roleId, id);
    }

    /** 授予合同页三个按钮点：用于验证「有写权限但目标在范围外」仍被数据范围拒绝。 */
    private void grantButtons(long roleId) {
        for (String perms : new String[] {"hr:contract:add", "hr:contract:renew",
                "hr:contract:terminate"}) {
            Long menuId = jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                    Long.class, perms);
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, menuId);
        }
    }

    private void grantRoleTo(long roleId, long userId) {
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                userId, roleId);
    }

    private void insertRole(long id, int dataScope, long... customDepts) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", id, "t378角色" + id, "t378_role_" + id, dataScope);
        for (long deptId : customDepts) {
            jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                    id, deptId);
        }
        for (String page : new String[] {CONTRACT_PAGE, EMPLOYEE_PAGE}) {
            Long menuId = jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                    Long.class, page);
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                    id, menuId);
        }
    }

    private long insertEmployee(String employeeNo, Long userId, String name, long deptId,
                                LocalDate hireDate) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, "
                        + "dept_id, post_id, hire_date, status, is_deleted) "
                        + "VALUES (?, ?, ?, '13800003700', 0, ?, ?, ?, 1, 0)",
                employeeNo, userId, name, deptId, POST_PRIMARY, hireDate);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0",
                Long.class, employeeNo);
    }

    private long insertContract(long employeeId, int type, LocalDate start, LocalDate end, int status) {
        jdbcTemplate.update("INSERT INTO hr_employee_contract (employee_id, contract_type, start_date, "
                        + "end_date, status, is_deleted) VALUES (?, ?, ?, ?, ?, 0)",
                employeeId, type, start, end, status);
        return jdbcTemplate.queryForObject(
                "SELECT max(id) FROM hr_employee_contract WHERE employee_id = ?", Long.class, employeeId);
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
