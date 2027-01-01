package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.attendance.approval.AttendanceLeaveApprovalCallback;
import com.lautung.lingshu.oa.attendance.service.AttendanceClock;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayStatus;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayType;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * 考勤域（请假、加班、余额发放与月度统计）在真实 PostgreSQL 上的 HTTP 合同与真实审批流程回归
 * （#639 T04 / #644）。
 *
 * <p>覆盖：请假/加班提交定稿、余额发放与扣减/入账、假期类型唯一入账槽位并发、月度统计的
 * PG 分组/日期边界/时区与五档数据范围、流水分页排序与日期闭区间、撤回重提、重复回写幂等、
 * 审批失败整笔回滚与并发余额扣减/重叠提交串行化。
 */
@PostgresDbIntegrationTest
@Import(PostgresAttendanceFlowDbIntegration.FixedAttendanceClockConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresAttendanceFlowDbIntegration {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 12, 7);
    private static final LocalDate WEEK_END = LocalDate.of(2026, 12, 13);
    private static final LocalDate OLD_DAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate RECENT_DAY = LocalDate.of(2026, 12, 20);

    private static final long DEPT_ROOT = 4110L;
    private static final long DEPT_CHILD = 4111L;
    private static final long DEPT_GRAND = 4112L;
    private static final long DEPT_OTHER = 4113L;
    private static final long SHIFT_ID = 4110L;
    private static final long GROUP_ID = 4110L;

    private static final long APPROVER = 41110L;
    private static final long APPLICANT = 41101L;
    private static final long OTHER_APPLICANT = 41102L;
    private static final long POOR_APPLICANT = 41103L;

    private static final long ROLE_ALL = 4110L;
    private static final long ROLE_CUSTOM = 4111L;
    private static final long ROLE_DEPT = 4112L;
    private static final long ROLE_SUBTREE = 4113L;
    private static final long ROLE_SELF = 4114L;
    private static final long ROLE_PAGE_ONLY = 4115L;

    private static final String LEAVE_TEMPLATE = "PGATT请假审批";
    private static final String OVERTIME_TEMPLATE = "PGATT加班审批";
    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2027, 3, 9, 10, 0);

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedAttendanceClockConfig {

        @Bean
        @Primary
        AttendanceClock attendanceTestClock() {
            return () -> FIXED_NOW;
        }
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_attendance_flow_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private AttendanceLeaveApprovalCallback leaveCallback;

    private String adminToken;

    @BeforeAll
    void publishTemplates() throws Exception {
        adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        PostgresBusinessFixtures.publishBusinessTemplate(mockMvc, jdbcTemplate, adminToken,
                LEAVE_TEMPLATE, "attendance.leave", "processes/attendance-leave.bpmn20.xml");
        PostgresBusinessFixtures.publishBusinessTemplate(mockMvc, jdbcTemplate, adminToken,
                OVERTIME_TEMPLATE, "attendance.overtime", "processes/attendance-overtime.bpmn20.xml");
    }

    @BeforeEach
    void seedFixtures() {
        PostgresBusinessFixtures.clearApprovalRuntime(jdbcTemplate, runtimeService, historyService);
        cleanFixtures();
        insertUser(APPROVER, "pgatt_approver", "PGATT审批人", DEPT_ROOT, 1);
        insertDept(DEPT_ROOT, 0, ",0," + DEPT_ROOT + ",", "PGATT总部", APPROVER);
        insertDept(DEPT_CHILD, DEPT_ROOT, ",0," + DEPT_ROOT + "," + DEPT_CHILD + ",", "PGATT研发部", null);
        insertDept(DEPT_GRAND, DEPT_CHILD,
                ",0," + DEPT_ROOT + "," + DEPT_CHILD + "," + DEPT_GRAND + ",", "PGATT前端组", null);
        insertDept(DEPT_OTHER, 0, ",0," + DEPT_OTHER + ",", "PGATT销售部", null);
        insertUser(APPLICANT, "pgatt_applicant", "PGATT申请人", DEPT_ROOT, 1);
        insertUser(OTHER_APPLICANT, "pgatt_other", "PGATT他人", DEPT_ROOT, 1);
        insertUser(POOR_APPLICANT, "pgatt_poor", "PGATT余额不足", DEPT_ROOT, 1);

        jdbcTemplate.update("INSERT INTO attendance_shift (id, name, start_time, end_time, lunch_start, "
                        + "lunch_end, grace_minutes, remark, create_time, update_time, is_deleted) "
                        + "VALUES (?, 'PGATT标准班', '09:00:00', '18:00:00', '12:00:00', '13:00:00', 0, '', "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)", SHIFT_ID);
        jdbcTemplate.update("INSERT INTO attendance_group (id, name, shift_id, workdays, remark, "
                        + "create_time, update_time, is_deleted) "
                        + "VALUES (?, 'PGATT考勤组', ?, '1,2,3,4,5', '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                GROUP_ID, SHIFT_ID);
        insertMember(APPLICANT);
        insertMember(OTHER_APPLICANT);
        insertMember(POOR_APPLICANT);

        insertHoliday(LocalDate.of(2026, 12, 9), "PGATT休假日", 1);
        insertHoliday(LocalDate.of(2026, 12, 12), "PGATT补班日", 2);
        insertHoliday(LocalDate.of(2027, 2, 12), "PGATT二月休假日", 1);
        insertHoliday(LocalDate.of(2027, 2, 14), "PGATT二月补班日", 2);
        restoreLeaveTypes();
    }

    @AfterEach
    void cleanUp() {
        cleanFixtures();
    }

    // ------------------------------------------------------------------
    // 请假：定稿、提交、通过扣减与余额
    // ------------------------------------------------------------------

    @Test
    void leaveSubmitApproveSettlesDeductionAndBalanceOnPostgres() throws Exception {
        long annualId = leaveTypeId("年假");
        String applicantToken = tokenOf(APPLICANT);

        grant(adminToken, annualId, List.of(APPLICANT), "100.00", "PGATT年假发放")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(1));
        Map<String, Object> grantedRow = jdbcTemplate.queryForMap(
                "SELECT entry_type, change_hours, operator_user_id, remark FROM attendance_leave_ledger "
                        + "WHERE user_id = ? AND leave_type_id = ? AND remark = 'PGATT年假发放'",
                APPLICANT, annualId);
        assertEquals(1, ((Number) grantedRow.get("entry_type")).intValue());
        assertDecimal("100.00", grantedRow.get("change_hours"));
        assertEquals(1L, ((Number) grantedRow.get("operator_user_id")).longValue());

        MvcResult saved = mockMvc.perform(post("/admin/attendance/my/leave/save")
                        .header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + annualId + ",\"startDate\":\"2026-12-07\","
                                + "\"endDate\":\"2026-12-13\",\"reason\":\"PGATT年假\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.days").value(0))
                .andExpect(jsonPath("$.data.hours").value(0))
                .andExpect(jsonPath("$.data.leaveTypeName").value("年假"))
                .andReturn();
        long leaveId = longValue(saved, "$.data.id");
        PostgresBusinessFixtures.assertSuccess(saved, "保存请假草稿");

        mockMvc.perform(get("/admin/attendance/my/leave/" + leaveId).header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.startDate").value("2026-12-07"))
                .andExpect(jsonPath("$.data.endDate").value("2026-12-13"));
        mockMvc.perform(get("/admin/attendance/my/leave/" + leaveId)
                        .header("token", tokenOf(OTHER_APPLICANT)))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假单不存在"));
        mockMvc.perform(get("/admin/attendance/my/leave/1/10").header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) leaveId));

        MvcResult submitted = submitLeave(applicantToken, leaveId, "pgatt-leave-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                // 12-07/08/10/11 + 12-12 补班 = 5 天；12-09 休假日、12-13 休息日剔除。
                .andExpect(jsonPath("$.data.days").value(5))
                .andExpect(jsonPath("$.data.hours").value(40.0))
                .andExpect(jsonPath("$.data.approval.status").value(1))
                .andReturn();
        long processId = ((Number) JsonPath.read(
                submitted.getResponse().getContentAsString(), "$.data.approval.processId")).longValue();
        Map<String, Object> leaveRow = jdbcTemplate.queryForMap(
                "SELECT days, hours, status, submit_time FROM attendance_leave WHERE id = ?", leaveId);
        assertEquals(5, ((Number) leaveRow.get("days")).intValue());
        assertDecimal("40.00", leaveRow.get("hours"));
        assertNotNull(leaveRow.get("submit_time"));
        Map<String, Object> process = jdbcTemplate.queryForMap(
                "SELECT user_id, business_type, business_id, idempotency_key, status FROM oa_process "
                        + "WHERE id = ?", processId);
        assertEquals(APPLICANT, ((Number) process.get("user_id")).longValue());
        assertEquals("attendance.leave", process.get("business_type"));
        assertEquals(leaveId, ((Number) process.get("business_id")).longValue());
        assertEquals("pgatt-leave-1", process.get("idempotency_key"));
        assertEquals(1, ((Number) process.get("status")).intValue());

        // 同键重放同一审批；不同键被单据状态拒绝。
        submitLeave(applicantToken, leaveId, "pgatt-leave-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value((int) processId));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'attendance.leave' "
                + "AND business_id = " + leaveId));
        submitLeave(applicantToken, leaveId, "pgatt-leave-2")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已在审批中"));

        // 在途 40 计入余额：发放 100 − 在途 40 = 可用 60。
        Map<String, Object> pendingBalance = balanceOf(applicantToken, annualId);
        assertDecimal("100.00", pendingBalance.get("grantedHours"));
        assertDecimal("40.00", pendingBalance.get("pendingHours"));
        assertDecimal("0.00", pendingBalance.get("deductedHours"));
        assertDecimal("60.00", pendingBalance.get("availableHours"));
        mockMvc.perform(get("/admin/attendance/my/leave/types").header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id == " + annualId + ")].availableHours")
                        .value(org.hamcrest.Matchers.contains(60.0)));

        String approverToken = tokenOf(APPROVER);
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, leaveId));
        Map<String, Object> deduction = jdbcTemplate.queryForMap(
                "SELECT user_id, leave_type_id, entry_type, change_hours, business_type, business_id "
                        + "FROM attendance_leave_ledger WHERE business_type = 'attendance.leave' "
                        + "AND business_id = ?", leaveId);
        assertEquals(APPLICANT, ((Number) deduction.get("user_id")).longValue());
        assertEquals(annualId, ((Number) deduction.get("leave_type_id")).longValue());
        assertEquals(2, ((Number) deduction.get("entry_type")).intValue());
        assertDecimal("-40.00", deduction.get("change_hours"));

        Map<String, Object> balance = balanceOf(applicantToken, annualId);
        assertDecimal("0.00", balance.get("pendingHours"));
        assertDecimal("40.00", balance.get("deductedHours"));
        assertDecimal("60.00", balance.get("availableHours"));
        mockMvc.perform(get("/admin/attendance/my/leave/" + leaveId).header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.approval.status").value(2));

        // 同值重复回写 no-op；异值终态 201 冲突且不回滚已通过状态。
        leaveCallback.onTerminal(leaveId, BusinessApprovalOutcome.APPROVED);
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.leave' AND business_id = " + leaveId));
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> leaveCallback.onTerminal(leaveId, BusinessApprovalOutcome.REJECTED));
        assertEquals(201, conflict.getCode());
        assertEquals("请假单终态冲突", conflict.getMessage());
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, leaveId));

        // 通过后不可改、不可删。
        mockMvc.perform(put("/admin/attendance/my/leave/update").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + leaveId + ",\"leaveTypeId\":" + annualId
                                + ",\"startDate\":\"2026-12-07\",\"endDate\":\"2026-12-07\","
                                + "\"reason\":\"PGATT改\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假单当前状态不能修改或删除"));
        mockMvc.perform(delete("/admin/attendance/my/leave/remove/" + leaveId)
                        .header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假单当前状态不能修改或删除"));
    }

    @Test
    void leaveValidationDateBoundariesOverlapBalanceAndOwnIsolationOnPostgres() throws Exception {
        long annualId = leaveTypeId("年假");
        long personalId = leaveTypeId("事假");
        String applicantToken = tokenOf(APPLICANT);

        // 日期边界：倒挂与超 365 天 201；365 天边界可保存。
        mockMvc.perform(post("/admin/attendance/my/leave/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + personalId + ",\"startDate\":\"2026-12-08\","
                                + "\"endDate\":\"2026-12-07\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("开始日期不能晚于结束日期"));
        mockMvc.perform(post("/admin/attendance/my/leave/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + personalId + ",\"startDate\":\"2026-12-07\","
                                + "\"endDate\":\"2027-12-07\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假日期跨度不能超过 365 天"));
        long boundary = createLeaveDraft(applicantToken, personalId, WEEK_START,
                WEEK_START.plusDays(364), "PGATT边界");
        assertEquals(0, statusOfLeave(boundary));
        mockMvc.perform(delete("/admin/attendance/my/leave/remove/" + boundary)
                        .header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave WHERE id = " + boundary
                + " AND is_deleted = 1"));

        // 全休息日区间无工作日。
        long restOnly = createLeaveDraft(applicantToken, personalId, WEEK_END, WEEK_END, "PGATT休息日");
        submitLeave(applicantToken, restOnly, "pgatt-rest-only")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假区间没有工作日"));
        assertEquals(0, statusOfLeave(restOnly));

        // 事由缺失。
        long noReason = createLeaveDraft(applicantToken, personalId, WEEK_START, WEEK_START, "");
        submitLeave(applicantToken, noReason, "pgatt-no-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请假事由不能为空"));
        assertEquals(0, statusOfLeave(noReason));

        // 与本人已通过/在途请假重叠。
        insertLeaveRow(APPLICANT, personalId, LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 11), 2, "16.00", 2, "PGATT已通过");
        long overlap = createLeaveDraft(applicantToken, personalId, LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 10), "PGATT重叠");
        submitLeave(applicantToken, overlap, "pgatt-overlap")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("与本人已通过或在途的请假日期重叠"));
        assertEquals(0, statusOfLeave(overlap));

        // 余额不足（含在途）→ 补发后可提交。
        grant(adminToken, annualId, List.of(POOR_APPLICANT), "4.00", "PGATT首次发放")
                .andExpect(jsonPath("$.code").value(200));
        String poorToken = tokenOf(POOR_APPLICANT);
        long poorLeave = createLeaveDraft(poorToken, annualId, WEEK_START, WEEK_START, "PGATT余额");
        submitLeave(poorToken, poorLeave, "pgatt-poor-1")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("可用余额不足"));
        grant(adminToken, annualId, List.of(POOR_APPLICANT), "4.00", "PGATT补发")
                .andExpect(jsonPath("$.code").value(200));
        submitLeave(poorToken, poorLeave, "pgatt-poor-2")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days").value(1))
                .andExpect(jsonPath("$.data.hours").value(8.0));
        Map<String, Object> poorBalance = balanceOf(poorToken, annualId);
        assertDecimal("8.00", poorBalance.get("pendingHours"));
        assertDecimal("0.00", poorBalance.get("availableHours"));

        // 未加入考勤组。
        long noGroupUser = insertUser(41104L, "pgatt_nogroup", "PGATT未入组", DEPT_ROOT, 1);
        long noGroupLeave = createLeaveDraft(tokenOf(noGroupUser), personalId, WEEK_START, WEEK_START,
                "PGATT未入组");
        submitLeave(tokenOf(noGroupUser), noGroupLeave, "pgatt-no-group")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("未加入考勤组，不能提交请假"));

        // 停用假期类型：新建即拒；恢复后可用。
        long sickId = leaveTypeId("病假");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 0 WHERE id = ?", sickId);
        mockMvc.perform(post("/admin/attendance/my/leave/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + sickId + ",\"startDate\":\"2026-12-07\","
                                + "\"endDate\":\"2026-12-07\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("假期类型已停用"));
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1 WHERE id = ?", sickId);

        // 非法状态筛选项 201；我的列表只读本人、分页按 id 倒序。
        mockMvc.perform(get("/admin/attendance/my/leave/1/10").header("token", applicantToken)
                        .param("status", "99"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据状态不合法"));
        for (int day = 1; day <= 3; day++) {
            createLeaveDraft(applicantToken, personalId, LocalDate.of(2026, 12, 20 + day),
                    LocalDate.of(2026, 12, 20 + day), "PGATT分页" + day);
        }
        MvcResult page = mockMvc.perform(get("/admin/attendance/my/leave/1/2")
                        .header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andReturn();
        List<Integer> ids = JsonPath.read(page.getResponse().getContentAsString(), "$.data.records[*].id");
        assertTrue(ids.get(0) > ids.get(1), "我的请假单按 id 倒序");
        mockMvc.perform(get("/admin/attendance/my/leave/1/10")
                        .header("token", tokenOf(OTHER_APPLICANT)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    // ------------------------------------------------------------------
    // 加班：时长、入账与 credit slot
    // ------------------------------------------------------------------

    @Test
    void overtimeSubmitApproveCreditsBalanceAndEnforcesCreditSlotOnPostgres() throws Exception {
        long restId = leaveTypeId("调休");
        String applicantToken = tokenOf(APPLICANT);

        long overtimeId = createOvertimeDraft(applicantToken, LocalDate.of(2026, 12, 12),
                "18:00:00", "20:30:00", "PGATT加班");
        mockMvc.perform(get("/admin/attendance/my/overtime/" + overtimeId).header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(0))
                .andExpect(jsonPath("$.data.status").value(0));
        MvcResult submitted = submitOvertime(applicantToken, overtimeId, "pgatt-ot-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.hours").value(2.5))
                .andExpect(jsonPath("$.data.approval.status").value(1))
                .andReturn();
        long processId = ((Number) JsonPath.read(
                submitted.getResponse().getContentAsString(), "$.data.approval.processId")).longValue();
        submitOvertime(applicantToken, overtimeId, "pgatt-ot-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value((int) processId));
        submitOvertime(applicantToken, overtimeId, "pgatt-ot-2")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已在审批中"));

        // 起止边界与最小 1 分钟：新建/修改/提交均 201。
        mockMvc.perform(post("/admin/attendance/my/overtime/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overtimeDate\":\"2026-12-12\",\"startTime\":\"18:00:00\","
                                + "\"endTime\":\"18:00:00\",\"reason\":\"PGATT等时\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("结束时刻必须晚于开始时刻"));
        mockMvc.perform(post("/admin/attendance/my/overtime/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overtimeDate\":\"2026-12-12\",\"startTime\":\"18:00:00\","
                                + "\"endTime\":\"18:00:59\",\"reason\":\"PGATT不足一分钟\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加班时长至少 1 分钟"));
        long shortDraft = createOvertimeDraft(applicantToken, WEEK_END, "18:00:00", "18:01:00", "PGATT一分钟");
        mockMvc.perform(put("/admin/attendance/my/overtime/update").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + shortDraft + ",\"overtimeDate\":\"2026-12-13\","
                                + "\"startTime\":\"18:00:00\",\"endTime\":\"18:00:30\","
                                + "\"reason\":\"PGATT改短\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加班时长至少 1 分钟"));
        submitOvertime(applicantToken, shortDraft, "pgatt-ot-1m")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(0.02));

        jdbcTemplate.update("INSERT INTO attendance_overtime (applicant_id, overtime_date, start_time, "
                        + "end_time, hours, reason, status, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, '18:00:00', '18:00:59', 0, 'PGATT历史短单', 0, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                OTHER_APPLICANT, WEEK_START);
        long shortHistory = jdbcTemplate.queryForObject(
                "SELECT max(id) FROM attendance_overtime WHERE applicant_id = ?", Long.class, OTHER_APPLICANT);
        submitOvertime(tokenOf(OTHER_APPLICANT), shortHistory, "pgatt-ot-short")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加班时长至少 1 分钟"));

        // 分钟时长四舍五入两位：70 分钟 → 1.17。
        long rounding = createOvertimeDraft(applicantToken, LocalDate.of(2026, 12, 14),
                "18:00:00", "19:10:00", "PGATT四舍五入");
        submitOvertime(applicantToken, rounding, "pgatt-ot-round")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.hours").value(1.17));

        // 真实审批通过：调休入账 +2.50，余额可用 2.50。
        String approverToken = tokenOf(APPROVER);
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_overtime WHERE id = ?", Integer.class, overtimeId));
        Map<String, Object> credit = jdbcTemplate.queryForMap(
                "SELECT user_id, leave_type_id, entry_type, change_hours, business_type, business_id "
                        + "FROM attendance_leave_ledger WHERE business_type = 'attendance.overtime' "
                        + "AND business_id = ?", overtimeId);
        assertEquals(APPLICANT, ((Number) credit.get("user_id")).longValue());
        assertEquals(restId, ((Number) credit.get("leave_type_id")).longValue());
        assertEquals(3, ((Number) credit.get("entry_type")).intValue());
        assertDecimal("2.50", credit.get("change_hours"));
        Map<String, Object> balance = balanceOf(applicantToken, restId);
        assertDecimal("2.50", balance.get("creditedHours"));
        assertDecimal("2.50", balance.get("availableHours"));

        // 未配置入账目标：提交 201 留草稿。
        releaseOvertimeCreditSlot(restId);
        long noTarget = createOvertimeDraft(applicantToken, WEEK_START, "18:00:00", "19:00:00",
                "PGATT无入账目标");
        submitOvertime(applicantToken, noTarget, "pgatt-ot-no-target")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("未配置加班入账的调休类型"));
        assertEquals(0, statusOfOvertime(noTarget));

        // 唯一入账槽位：先建新目标；再建第二个 201；并发的两个更新只有一个成功（PG 唯一冲突翻译命名 201）。
        saveLeaveType("PGATT调休二", 1, 1, 1, 6)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        saveLeaveType("PGATT调休三", 1, 1, 1, 7)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加班入账目标已存在"));
        long newTargetId = leaveTypeId("PGATT调休二");
        updateLeaveType(newTargetId, "PGATT调休二", 1, 0, 1, 6)
                .andExpect(jsonPath("$.code").value(200));

        long annualId = leaveTypeId("年假");
        long personalId = leaveTypeId("事假");
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        long[] ids = {annualId, personalId};
        String[] names = {"年假", "事假"};
        int[] balanceRequired = {1, 0};
        int[] sorts = {1, 2};
        for (int slot = 0; slot < 2; slot++) {
            int index = slot;
            actions.add(() -> {
                try {
                    bodies[index] = mockMvc.perform(put("/admin/attendance/leave-type/update")
                                    .header("token", adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"id\":" + ids[index] + ",\"name\":\"" + names[index]
                                            + "\",\"balanceRequired\":" + balanceRequired[index]
                                            + ",\"overtimeCredit\":1,\"status\":1,\"sortNo\":"
                                            + sorts[index] + ",\"remark\":\"\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        for (Throwable error : errors) {
            assertNull(error, () -> "并发抢占入账槽位不得泄漏底层异常: " + error);
        }
        int accepted = 0;
        int rejected = 0;
        for (String body : bodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                accepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("加班入账目标已存在", JsonPath.read(body, "$.message"), body);
                rejected++;
            }
        }
        assertEquals(1, accepted, "唯一入账槽位并发更新只允许一个成功");
        assertEquals(1, rejected);
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_type WHERE overtime_credit = 1 "
                + "AND is_deleted = 0 AND status = 1"));
    }

    // ------------------------------------------------------------------
    // 月度统计
    // ------------------------------------------------------------------

    @Test
    void attendanceMonthStatAggregatesDaysLeaveOvertimeAndScopeOnPostgres() throws Exception {
        String month = "2027-02";
        long annualId = leaveTypeId("年假");
        long personalId = leaveTypeId("事假");
        // 本用例的行集合只断言本用例创建的账号：先移走 @BeforeEach 的默认组员。
        jdbcTemplate.update("DELETE FROM attendance_group_member WHERE user_id IN (?, ?, ?, ?)",
                APPROVER, APPLICANT, OTHER_APPLICANT, POOR_APPLICANT);

        long normal = 41161L;
        long leaveUser = 41162L;
        long disabledPunch = 41163L;
        long memberNoPunch = 41164L;
        long nonMemberPunch = 41165L;
        long disabledNoPunch = 41166L;
        long softDeletedPunch = 41167L;
        long grandTarget = 41168L;
        long marchOnly = 41169L;
        long allOp = 41151L;
        long customOp = 41152L;
        long deptOp = 41153L;
        long subtreeOp = 41154L;
        long selfOp = 41155L;
        long noDeptOp = 41156L;

        insertUser(normal, "pgatt_stat_normal", "统计正常", DEPT_ROOT, 1);
        insertUser(leaveUser, "pgatt_stat_leave", "统计请假", DEPT_CHILD, 1);
        insertUser(disabledPunch, "pgatt_stat_offp", "统计停用有卡", DEPT_ROOT, 0);
        insertUser(memberNoPunch, "pgatt_stat_member", "统计在组无卡", DEPT_ROOT, 1);
        insertUser(nonMemberPunch, "pgatt_stat_punch", "统计非组有卡", DEPT_ROOT, 1);
        insertUser(disabledNoPunch, "pgatt_stat_offn", "统计停用无卡", DEPT_ROOT, 0);
        insertUser(softDeletedPunch, "pgatt_stat_soft", "统计软删", DEPT_ROOT, 0);
        insertUser(grandTarget, "pgatt_stat_grand", "统计孙部", DEPT_GRAND, 1);
        insertUser(marchOnly, "pgatt_stat_march", "统计三月", DEPT_ROOT, 1);
        insertUser(allOp, "pgatt_stat_all", "统计范围全部", DEPT_ROOT, 1);
        insertUser(customOp, "pgatt_stat_custom", "统计范围自定", DEPT_ROOT, 1);
        insertUser(deptOp, "pgatt_stat_dept", "统计范围本部门", DEPT_CHILD, 1);
        insertUser(subtreeOp, "pgatt_stat_subtree", "统计范围子部门", DEPT_CHILD, 1);
        insertUser(selfOp, "pgatt_stat_self", "统计范围本人", DEPT_ROOT, 1);
        insertUser(noDeptOp, "pgatt_stat_nodept", "统计无部门", null, 1);

        insertRole(ROLE_ALL, "pgatt_all", 1);
        insertRole(ROLE_CUSTOM, "pgatt_custom", 2);
        insertRole(ROLE_DEPT, "pgatt_dept", 3);
        insertRole(ROLE_SUBTREE, "pgatt_subtree", 4);
        insertRole(ROLE_SELF, "pgatt_self", 5);
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_CUSTOM, DEPT_GRAND);
        grantMenu(ROLE_ALL, "path", "/business/attendance/stat");
        grantMenu(ROLE_CUSTOM, "path", "/business/attendance/stat");
        grantMenu(ROLE_DEPT, "path", "/business/attendance/stat");
        grantMenu(ROLE_SUBTREE, "path", "/business/attendance/stat");
        grantMenu(ROLE_SELF, "path", "/business/attendance/stat");
        assignRole(allOp, ROLE_ALL);
        assignRole(customOp, ROLE_CUSTOM);
        assignRole(deptOp, ROLE_DEPT);
        assignRole(subtreeOp, ROLE_SUBTREE);
        assignRole(selfOp, ROLE_SELF);
        assignRole(noDeptOp, ROLE_DEPT);

        for (long member : List.of(normal, leaveUser, disabledPunch, memberNoPunch, disabledNoPunch,
                softDeletedPunch, grandTarget, selfOp)) {
            insertMember(member);
        }

        // 统计时钟固定 2027-03-09：整个 2027-02 已过下班时刻，得到确定的应出勤/缺卡口径。
        List<LocalDate> workdays = febWorkdays();
        assertEquals(20, workdays.size());
        for (LocalDate date : workdays) {
            if (date.equals(LocalDate.of(2027, 2, 3))) {
                insertPunch(normal, date, 1, LocalTime.of(9, 15), 1, null);
                insertPunch(normal, date, 2, LocalTime.of(18, 0), 1, null);
            } else if (date.equals(LocalDate.of(2027, 2, 4))) {
                insertPunch(normal, date, 1, LocalTime.of(9, 0), 1, null);
                insertPunch(normal, date, 2, LocalTime.of(17, 40), 1, null);
            } else if (date.equals(LocalDate.of(2027, 2, 5))) {
                insertPunch(normal, date, 1, LocalTime.of(9, 15), 1, null);
                insertPunch(normal, date, 2, LocalTime.of(17, 40), 1, null);
            } else if (date.equals(LocalDate.of(2027, 2, 8))) {
                insertPunch(normal, date, 1, LocalTime.of(9, 15), 1, null);
            } else {
                insertPunch(normal, date, 1, LocalTime.of(9, 0), 1, null);
                insertPunch(normal, date, 2, LocalTime.of(18, 0), 1, null);
            }
            if (date.equals(LocalDate.of(2027, 2, 10)) || date.equals(LocalDate.of(2027, 2, 11))
                    || date.equals(LocalDate.of(2027, 2, 17))) {
                continue;
            }
            insertPunch(leaveUser, date, 1, LocalTime.of(9, 0), 1, null);
            insertPunch(leaveUser, date, 2, LocalTime.of(18, 0), 1, null);
        }
        insertPunch(normal, LocalDate.of(2027, 2, 7), 1, LocalTime.of(19, 0), 1, null);
        insertPunch(normal, LocalDate.of(2027, 2, 7), 2, LocalTime.of(20, 0), 1, null);
        insertPunch(normal, LocalDate.of(2027, 2, 12), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(normal, LocalDate.of(2027, 2, 12), 2, LocalTime.of(18, 0), 1, null);
        insertLeaveRow(leaveUser, annualId, LocalDate.of(2027, 2, 10), LocalDate.of(2027, 2, 11),
                2, "16.00", 2, "PGATT统计年假");
        insertLeaveRow(leaveUser, personalId, LocalDate.of(2027, 2, 17), LocalDate.of(2027, 2, 17),
                1, "8.00", 2, "PGATT统计事假");

        insertPunch(disabledPunch, LocalDate.of(2027, 2, 3), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(disabledPunch, LocalDate.of(2027, 2, 3), 2, LocalTime.of(18, 0), 1, null);
        insertPunch(nonMemberPunch, LocalDate.of(2027, 2, 4), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(nonMemberPunch, LocalDate.of(2027, 2, 4), 2, LocalTime.of(18, 0), 1, null);
        insertPunch(grandTarget, LocalDate.of(2027, 2, 4), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(grandTarget, LocalDate.of(2027, 2, 4), 2, LocalTime.of(18, 0), 1, null);
        insertPunch(selfOp, LocalDate.of(2027, 2, 4), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(selfOp, LocalDate.of(2027, 2, 4), 2, LocalTime.of(18, 0), 1, null);
        jdbcTemplate.update("INSERT INTO attendance_punch (user_id, punch_date, slot, punch_time, source, "
                        + "create_time, update_time, is_deleted) VALUES (?, ?, 1, ?, 1, CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, 1)",
                softDeletedPunch, LocalDate.of(2027, 2, 4), LocalDate.of(2027, 2, 4).atTime(9, 0));
        insertPunch(marchOnly, LocalDate.of(2027, 3, 1), 1, LocalTime.of(9, 0), 1, null);
        insertPunch(marchOnly, LocalDate.of(2027, 3, 1), 2, LocalTime.of(18, 0), 1, null);

        insertOvertimeRow(normal, LocalDate.of(2027, 2, 7), LocalTime.of(19, 0), LocalTime.of(21, 0),
                "2.00", 2);
        insertOvertimeRow(normal, LocalDate.of(2027, 2, 14), LocalTime.of(10, 0), LocalTime.of(12, 30),
                "2.50", 2);
        insertOvertimeRow(normal, LocalDate.of(2027, 2, 9), LocalTime.of(19, 0), LocalTime.of(21, 0),
                "2.00", 1);
        insertOvertimeRow(normal, LocalDate.of(2027, 2, 16), LocalTime.of(19, 0), LocalTime.of(21, 0),
                "2.00", -1);
        insertOvertimeRow(normal, LocalDate.of(2027, 3, 1), LocalTime.of(19, 0), LocalTime.of(21, 0),
                "2.00", 2);

        String allToken = tokenOf(allOp);
        MvcResult allPage = mockMvc.perform(get("/admin/attendance/stat/1/100")
                        .param("month", month).header("token", allToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(7))
                .andReturn();
        Map<Long, Map<String, Object>> rows = statRows(allPage);

        Map<String, Object> normalRow = rows.get(normal);
        assertNotNull(normalRow, "正常账号应在统计行集合内");
        assertEquals(20, intValue(normalRow.get("requiredDays")));
        assertEquals(19, intValue(normalRow.get("actualDays")));
        assertEquals(3, intValue(normalRow.get("lateCount")));
        assertEquals(2, intValue(normalRow.get("earlyCount")));
        assertEquals(1, intValue(normalRow.get("missingDays")));
        assertTrue(((List<?>) normalRow.get("leaveDays")).isEmpty());
        assertDecimal("4.50", normalRow.get("overtimeHours"));

        Map<String, Object> leaveRow = rows.get(leaveUser);
        assertNotNull(leaveRow, "请假账号应在统计行集合内");
        assertEquals(20, intValue(leaveRow.get("requiredDays")));
        assertEquals(17, intValue(leaveRow.get("actualDays")));
        assertEquals(0, intValue(leaveRow.get("missingDays")));
        assertEquals(0, intValue(leaveRow.get("lateCount")));
        assertEquals(0, intValue(leaveRow.get("earlyCount")));
        Map<String, Integer> leaveDays = new LinkedHashMap<>();
        for (Map<String, Object> leave : (List<Map<String, Object>>) leaveRow.get("leaveDays")) {
            leaveDays.put((String) leave.get("leaveTypeName"), intValue(leave.get("days")));
        }
        assertEquals(Map.of("年假", 2, "事假", 1), leaveDays);
        assertDecimal("0.00", leaveRow.get("overtimeHours"));

        assertNotNull(rows.get(disabledPunch), "停用但有当月流水的账号应出现");
        assertNotNull(rows.get(memberNoPunch), "在组无流水的启用账号应出现");
        assertNotNull(rows.get(nonMemberPunch), "不在组但有当月流水的账号应出现");
        assertNull(rows.get(disabledNoPunch), "停用且无流水的账号不出现");
        assertNull(rows.get(softDeletedPunch), "只有软删流水的账号不出现");
        assertNull(rows.get(marchOnly), "三月流水不属于二月统计");

        // 逐日推导与统计同源：休假日/补班日/缺卡/请假日/日期首尾都在 PG 上按同一口径。
        MvcResult records = mockMvc.perform(get("/admin/attendance/my/records")
                        .param("month", month).header("token", tokenOf(normal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days.length()").value(28))
                .andReturn();
        Map<String, Map<String, Object>> days = daysByDate(records);
        assertEquals(AttendanceDayType.HOLIDAY, intValue(days.get("2027-02-12").get("dayType")));
        assertEquals(Boolean.FALSE, days.get("2027-02-12").get("workday"));
        assertEquals(AttendanceDayType.MAKEUP, intValue(days.get("2027-02-14").get("dayType")));
        assertEquals(Boolean.TRUE, days.get("2027-02-14").get("workday"));
        assertEquals(Boolean.TRUE, days.get("2027-02-01").get("workday"));
        assertEquals(AttendanceDayStatus.MISSING, intValue(days.get("2027-02-08").get("status")));
        assertEquals(Boolean.TRUE, days.get("2027-02-08").get("late"));
        assertEquals(AttendanceDayStatus.REST, intValue(days.get("2027-02-07").get("status")));
        MvcResult leaveRecords = mockMvc.perform(get("/admin/attendance/my/records")
                        .param("month", month).header("token", tokenOf(leaveUser)))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Map<String, Object> leaveDay = daysByDate(leaveRecords).get("2027-02-10");
        assertEquals(AttendanceDayStatus.LEAVE, intValue(leaveDay.get("status")));
        assertEquals("年假", leaveDay.get("leaveTypeName"));

        // 五档数据范围：全部 / 自定部门 / 本部门 / 本部门及以下 / 本人 / 无部门。
        mockMvc.perform(get("/admin/attendance/stat/1/100").param("month", month)
                        .header("token", tokenOf(customOp)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].userId").value((int) grandTarget));
        mockMvc.perform(get("/admin/attendance/stat/1/100").param("month", month)
                        .header("token", tokenOf(deptOp)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].userId").value((int) leaveUser));
        mockMvc.perform(get("/admin/attendance/stat/1/100").param("month", month)
                        .header("token", tokenOf(subtreeOp)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].userId",
                        hasItems((int) leaveUser, (int) grandTarget)));
        mockMvc.perform(get("/admin/attendance/stat/1/100").param("month", month)
                        .header("token", tokenOf(selfOp)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].userId").value((int) selfOp));
        mockMvc.perform(get("/admin/attendance/stat/1/100").param("month", month)
                        .header("token", tokenOf(noDeptOp)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        // 打卡记录分页：PG 上姓名/用户名 LOWER(LIKE) 大小写不敏感，日期闭区间边界正确。
        mockMvc.perform(get("/admin/attendance/punch/1/10").header("token", adminToken)
                        .param("name", "PGATT_STAT_NORMAL")
                        .param("beginDate", "2027-02-01").param("endDate", "2027-02-01"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].username",
                        hasItems("pgatt_stat_normal")));

        // 下钻：范围内可读、范围外与不存在同文案；月末边界在三月统计中可见。
        mockMvc.perform(get("/admin/attendance/stat/daily").param("userId", String.valueOf(leaveUser))
                        .param("month", month).header("token", allToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.days.length()").value(28));
        mockMvc.perform(get("/admin/attendance/stat/daily").param("userId", String.valueOf(grandTarget))
                        .param("month", month).header("token", tokenOf(deptOp)))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("成员不在数据范围内"));
        mockMvc.perform(get("/admin/attendance/stat/daily").param("userId", "99999999")
                        .param("month", month).header("token", allToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("成员不在数据范围内"));

        // 分页排序：按用户名 + id 升序，翻页并集不重不漏。
        Set<Integer> pagedIds = new LinkedHashSet<>();
        for (int pageNo = 1; pageNo <= 4; pageNo++) {
            MvcResult page = mockMvc.perform(get("/admin/attendance/stat/" + pageNo + "/2")
                            .param("month", month).header("token", allToken))
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            List<Map<String, Object>> pageRows = JsonPath.read(
                    page.getResponse().getContentAsString(), "$.data.records");
            if (pageRows.size() == 2) {
                String first = String.valueOf(pageRows.get(0).get("username"));
                String second = String.valueOf(pageRows.get(1).get("username"));
                assertTrue(first.compareTo(second) <= 0, "统计分页应按用户名升序");
            }
            for (Map<String, Object> row : pageRows) {
                assertTrue(pagedIds.add(intValue(row.get("userId"))), "分页出现重复行");
            }
        }
        assertEquals(7, pagedIds.size());

        MvcResult march = mockMvc.perform(get("/admin/attendance/stat/1/100")
                        .param("month", "2027-03").header("token", allToken))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        Map<Long, Map<String, Object>> marchRows = statRows(march);
        assertNotNull(marchRows.get(marchOnly), "三月流水应出现在三月统计");
        assertNotNull(marchRows.get(normal), "在组启用账号仍出现在三月统计");
        assertDecimal("2.00", marchRows.get(normal).get("overtimeHours"));
    }

    // ------------------------------------------------------------------
    // 发放流水与余额
    // ------------------------------------------------------------------

    @Test
    void attendanceLedgerGrantValidationScopeAndPageOnPostgres() throws Exception {
        long annualId = leaveTypeId("年假");
        long personalId = leaveTypeId("事假");
        long disabledTypeId = leaveTypeId("病假");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 0, balance_required = 1 "
                + "WHERE id = ?", disabledTypeId);

        long rootTarget = 41171L;
        long childTarget = 41172L;
        long grandTarget = 41173L;
        long disabledTarget = 41174L;
        long selfTarget = 41175L;
        long allOp = 41151L;
        long deptOp = 41152L;
        long pageOnlyOp = 41154L;

        insertUser(rootTarget, "pgatt_led_root", "流水本部", DEPT_ROOT, 1);
        insertUser(childTarget, "pgatt_led_child", "流水子部", DEPT_CHILD, 1);
        insertUser(grandTarget, "pgatt_led_grand", "流水孙部", DEPT_GRAND, 1);
        insertUser(disabledTarget, "pgatt_led_off", "流水停用", DEPT_ROOT, 0);
        insertUser(selfTarget, "pgatt_led_self", "流水本人", DEPT_GRAND, 1);
        insertUser(allOp, "pgatt_led_all", "流水范围全部", DEPT_ROOT, 1);
        insertUser(deptOp, "pgatt_led_dept", "流水范围本部门", DEPT_CHILD, 1);
        insertUser(pageOnlyOp, "pgatt_led_page", "流水仅页面", DEPT_ROOT, 1);

        insertRole(ROLE_ALL, "pgatt_led_all", 1);
        insertRole(ROLE_DEPT, "pgatt_led_dept", 3);
        insertRole(ROLE_SELF, "pgatt_led_self", 5);
        insertRole(ROLE_PAGE_ONLY, "pgatt_led_page", 3);
        for (long role : List.of(ROLE_ALL, ROLE_DEPT, ROLE_SELF, ROLE_PAGE_ONLY)) {
            grantMenu(role, "path", "/business/attendance/leave");
        }
        for (long role : List.of(ROLE_ALL, ROLE_DEPT, ROLE_SELF)) {
            grantMenu(role, "perms", "attendance:ledger:grant");
        }
        assignRole(allOp, ROLE_ALL);
        assignRole(deptOp, ROLE_DEPT);
        assignRole(selfTarget, ROLE_SELF);
        assignRole(pageOnlyOp, ROLE_PAGE_ONLY);

        long l1 = insertLedgerRow(rootTarget, annualId, 1, "8.00", null, null, 1L, "初始发放", OLD_DAY);
        long l2 = insertLedgerRow(rootTarget, annualId, 1, "-2.00", null, null, 1L, "负调整", OLD_DAY);
        insertLedgerRow(rootTarget, annualId, 2, "-1.50", "attendance.leave", 9001L, null,
                "审批扣减", OLD_DAY);
        insertLedgerRow(rootTarget, annualId, 3, "3.00", "attendance.overtime", 9002L, null,
                "加班入账", OLD_DAY);
        insertLedgerRow(childTarget, annualId, 1, "4.00", null, null, 1L, "子部发放", OLD_DAY);
        long recentChild = insertLedgerRow(childTarget, annualId, 1, "1.00", null, null, 1L,
                "子部补发", RECENT_DAY);
        insertLedgerRow(childTarget, disabledTypeId, 1, "1.00", null, null, 1L, "停用类型发放", OLD_DAY);
        insertLedgerRow(grandTarget, annualId, 1, "6.00", null, null, 1L, "孙部发放", OLD_DAY);
        insertLedgerRow(selfTarget, annualId, 1, "5.00", null, null, 1L, "本人发放", OLD_DAY);
        insertLedgerRow(disabledTarget, annualId, 1, "3.00", null, null, 1L, "停用历史发放", OLD_DAY);

        insertLeaveRow(rootTarget, annualId, LocalDate.of(2026, 12, 21),
                LocalDate.of(2026, 12, 21), 1, "2.00", 1, "PGATT在途");
        insertLeaveRow(rootTarget, annualId, LocalDate.of(2026, 12, 22),
                LocalDate.of(2026, 12, 22), 1, "4.00", 2, "PGATT已通过");

        // 余额口径：可用 = 发放(8-2) + 入账 3 − 扣减 1.5 − 在途 2 = 5.5。
        String rootToken = tokenOf(rootTarget);
        Map<String, Object> balance = balanceOf(rootToken, annualId);
        assertDecimal("6.00", balance.get("grantedHours"));
        assertDecimal("3.00", balance.get("creditedHours"));
        assertDecimal("1.50", balance.get("deductedHours"));
        assertDecimal("2.00", balance.get("pendingHours"));
        assertDecimal("5.50", balance.get("availableHours"));
        Map<String, Object> childBalance = balanceOf(tokenOf(childTarget), annualId);
        assertDecimal("5.00", childBalance.get("grantedHours"));
        assertDecimal("0.00", childBalance.get("pendingHours"));
        assertDecimal("5.00", childBalance.get("availableHours"));

        // 发放：一次多人每人一行，负数冲抵，重复成员去重，边界 ±1000.00。
        grant(adminToken, annualId, List.of(rootTarget, childTarget), "12.50", "PGATT多人发放")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(2));
        assertEquals(2, count("SELECT COUNT(*) FROM attendance_leave_ledger WHERE remark = 'PGATT多人发放' "
                + "AND change_hours = 12.50 AND entry_type = 1 AND operator_user_id = 1 AND is_deleted = 0"));
        grant(adminToken, annualId, List.of(rootTarget), "-2.25", "PGATT错发冲抵")
                .andExpect(jsonPath("$.code").value(200));
        grant(adminToken, annualId, List.of(rootTarget, rootTarget), "1000.00", "PGATT上限发放")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(1));
        grant(adminToken, annualId, List.of(rootTarget), "-1000.00", "PGATT下限冲抵")
                .andExpect(jsonPath("$.code").value(200));

        grant(adminToken, annualId, List.of(rootTarget), "0", "零调整")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调整小时数不能为 0"));
        mockMvc.perform(post("/admin/attendance/ledger/grant").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + annualId + ",\"userIds\":[],\"changeHours\":1}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("发放成员不能为空"));
        mockMvc.perform(post("/admin/attendance/ledger/grant").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[" + rootTarget + "],\"changeHours\":1}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("假期类型不能为空"));
        grant(adminToken, annualId, List.of(rootTarget), "1000.01", "越界发放")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调整小时数必须在 -1000 到 1000 之间"));
        grant(adminToken, annualId, List.of(99999999L), "1.00", "不存在成员")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户不存在"));
        grant(adminToken, disabledTypeId, List.of(rootTarget), "1.00", "停用类型")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("假期类型已停用"));
        grant(adminToken, personalId, List.of(rootTarget), "1.00", "无需余额")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该假期类型不需要余额"));
        grant(adminToken, 99999999L, List.of(rootTarget), "1.00", "不存在类型")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("假期类型不存在"));

        // 范围与停用校验分离：本部门档不能给孙部发放、能给子部发放；停用账号禁写。
        String deptToken = tokenOf(deptOp);
        grant(deptToken, annualId, List.of(grandTarget), "1.00", "越权发放")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("成员不在数据范围内"));
        grant(deptToken, annualId, List.of(childTarget), "1.00", "本部门发放")
                .andExpect(jsonPath("$.code").value(200));
        grant(adminToken, annualId, List.of(disabledTarget), "1.00", "停用账号发放")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("成员账号已停用，禁止操作"));

        // 页面授予与按钮点分离。
        String pageOnlyToken = tokenOf(pageOnlyOp);
        mockMvc.perform(get("/admin/attendance/ledger/1/50").header("token", pageOnlyToken))
                .andExpect(jsonPath("$.code").value(200));
        // 发放成员候选：PG 上 LOWER(LIKE) 大小写不敏感且按范围过滤。
        mockMvc.perform(get("/admin/attendance/ledger/users").header("token", adminToken)
                        .param("name", "PGATT_LED_ROOT"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].username").value("pgatt_led_root"));
        grant(pageOnlyToken, annualId, List.of(rootTarget), "1.00", "无权发放")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 流水页：全部范围含停用历史；日期闭区间；类型/停用类型历史；排序与分页。
        MvcResult allLedger = mockMvc.perform(get("/admin/attendance/ledger/1/100").header("token", adminToken)
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> ledgerRows = JsonPath.read(
                allLedger.getResponse().getContentAsString(), "$.data.records");
        List<String> ledgerUsernames = ledgerRows.stream().map(row -> String.valueOf(row.get("username"))).toList();
        assertTrue(ledgerUsernames.containsAll(List.of("pgatt_led_root", "pgatt_led_child",
                "pgatt_led_grand", "pgatt_led_self", "pgatt_led_off")));
        for (int i = 1; i < ledgerRows.size(); i++) {
            String previousTime = String.valueOf(ledgerRows.get(i - 1).get("createTime"));
            String currentTime = String.valueOf(ledgerRows.get(i).get("createTime"));
            int comparison = previousTime.compareTo(currentTime);
            assertTrue(comparison >= 0, "流水应按发放时间倒序");
            if (comparison == 0) {
                assertTrue(intValue(ledgerRows.get(i - 1).get("id")) > intValue(ledgerRows.get(i).get("id")),
                        "同一发放时间按 id 倒序");
            }
        }
        mockMvc.perform(get("/admin/attendance/ledger/1/50").header("token", adminToken)
                        .param("leaveTypeId", String.valueOf(annualId))
                        .param("beginDate", RECENT_DAY.toString())
                        .param("endDate", RECENT_DAY.toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) recentChild))
                .andExpect(jsonPath("$.data.records[0].username").value("pgatt_led_child"))
                .andExpect(jsonPath("$.data.records[0].remark").value("子部补发"));
        mockMvc.perform(get("/admin/attendance/ledger/1/50").header("token", adminToken)
                        .param("beginDate", RECENT_DAY.toString())
                        .param("endDate", OLD_DAY.toString()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("开始日期不能晚于结束日期"));

        mockMvc.perform(get("/admin/attendance/ledger/1/50").header("token", adminToken)
                        .param("leaveTypeId", String.valueOf(disabledTypeId)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].leaveTypeName").value("病假"));

        // 范围：本部门档只看自己部门（不过滤本人行）；仅本人只看自己。
        mockMvc.perform(get("/admin/attendance/ledger/1/100").header("token", deptToken)
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[*].username",
                        hasItems("pgatt_led_child")));
        MvcResult deptPage = mockMvc.perform(get("/admin/attendance/ledger/1/100").header("token", deptToken)
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andReturn();
        List<Map<String, Object>> deptRows = JsonPath.read(
                deptPage.getResponse().getContentAsString(), "$.data.records");
        assertTrue(deptRows.stream().allMatch(row -> "pgatt_led_child".equals(row.get("username"))));
        mockMvc.perform(get("/admin/attendance/ledger/1/100").header("token", tokenOf(selfTarget))
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].username").value("pgatt_led_self"));

        // 分页并集不重不漏。
        Set<Integer> paged = new LinkedHashSet<>();
        for (int pageNo = 1; pageNo <= 10; pageNo++) {
            MvcResult page = mockMvc.perform(get("/admin/attendance/ledger/" + pageNo + "/2")
                            .header("token", adminToken)
                            .param("leaveTypeId", String.valueOf(annualId)))
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            List<Map<String, Object>> rows = JsonPath.read(
                    page.getResponse().getContentAsString(), "$.data.records");
            for (Map<String, Object> row : rows) {
                assertTrue(paged.add(intValue(row.get("id"))), "流水分页出现重复行");
            }
        }
        int expectedAnnualRows = count("SELECT COUNT(*) FROM attendance_leave_ledger l "
                + "JOIN sys_user u ON u.id = l.user_id WHERE l.is_deleted = 0 "
                + "AND l.leave_type_id = " + annualId + " AND u.username LIKE 'pgatt_led_%'");
        assertEquals(expectedAnnualRows, paged.size());
        // 清理时保持可读的参照：l1/l2 只是确保初始行参与排序。
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT id FROM attendance_leave_ledger WHERE id = ?", Long.class, l1));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT id FROM attendance_leave_ledger WHERE id = ?", Long.class, l2));
    }

    // ------------------------------------------------------------------
    // 真实流程：撤回重提、失败回滚、重复回写与并发一致性
    // ------------------------------------------------------------------

    @Test
    void attendanceLedgerOrdersNullCreateTimesLastOnPostgres() throws Exception {
        long annualId = leaveTypeId("年假");
        long target = 41190L;
        insertUser(target, "pgatt_null_ledger", "PGATT空时间", DEPT_ROOT, 1);
        long timed = insertLedgerRow(target, annualId, 1, "1.00", null, null, 1L,
                "有时间流水", RECENT_DAY);
        long undated = insertLedgerRow(target, annualId, 1, "2.00", null, null, 1L,
                "无时间流水", RECENT_DAY);
        jdbcTemplate.update("UPDATE attendance_leave_ledger SET create_time = NULL WHERE id = ?", undated);

        mockMvc.perform(get("/admin/attendance/ledger/1/50").header("token", adminToken)
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].id").value((int) timed))
                .andExpect(jsonPath("$.data.records[1].id").value((int) undated));
        mockMvc.perform(get("/admin/attendance/ledger/1/1").header("token", adminToken)
                        .param("leaveTypeId", String.valueOf(annualId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].id").value((int) timed));
    }

    @Test
    void attendanceWithdrawResubmitRollbackAndConcurrencyOnPostgres() throws Exception {
        long annualId = leaveTypeId("年假");
        long personalId = leaveTypeId("事假");
        long restId = leaveTypeId("调休");
        String applicantToken = tokenOf(APPLICANT);
        String approverToken = tokenOf(APPROVER);

        // 请假撤回后重提：同一单据、新审批，通过只扣减一次。
        grant(adminToken, annualId, List.of(APPLICANT), "100.00", "PGATT撤回用发放")
                .andExpect(jsonPath("$.code").value(200));
        long leaveId = createLeaveDraft(applicantToken, annualId, WEEK_START, WEEK_START, "PGATT撤回重提");
        MvcResult firstSubmit = submitLeave(applicantToken, leaveId, "pgatt-wd-1")
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long firstProcess = ((Number) JsonPath.read(firstSubmit.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();
        PostgresBusinessFixtures.withdraw(mockMvc, applicantToken, firstProcess)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(-2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, leaveId));
        assertEquals(0, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.leave' AND business_id = " + leaveId));

        MvcResult secondSubmit = submitLeave(applicantToken, leaveId, "pgatt-wd-2")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value((int) leaveId))
                .andExpect(jsonPath("$.data.status").value(1))
                .andReturn();
        long secondProcess = ((Number) JsonPath.read(secondSubmit.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();
        assertNotEquals(firstProcess, secondProcess);
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'attendance.leave' "
                + "AND business_id = " + leaveId));
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, secondProcess);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, secondProcess, taskId, 1);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, leaveId));
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.leave' AND business_id = " + leaveId
                + " AND entry_type = 2 AND change_hours = -8.00"));
        leaveCallback.onTerminal(leaveId, BusinessApprovalOutcome.APPROVED);
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.leave' AND business_id = " + leaveId));

        // 加班审批回写失败：调休入账目标被移除 → 通过动作整体回滚，任务与单据都留在审批中。
        long overtimeId = createOvertimeDraft(applicantToken, LocalDate.of(2026, 12, 12),
                "18:00:00", "20:00:00", "PGATT失败回滚");
        MvcResult overtimeSubmit = submitOvertime(applicantToken, overtimeId, "pgatt-ot-rollback")
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long overtimeProcess = ((Number) JsonPath.read(overtimeSubmit.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();
        releaseOvertimeCreditSlot(restId);
        String overtimeTask = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, overtimeProcess);
        PostgresBusinessFixtures.approve(mockMvc, approverToken, overtimeProcess, overtimeTask, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("未配置加班入账的调休类型"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, overtimeProcess));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_overtime WHERE id = ?", Integer.class, overtimeId));
        assertEquals(0, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.overtime' AND business_id = " + overtimeId));
        assertEquals(overtimeTask,
                PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, overtimeProcess));

        restoreLeaveTypes();
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, overtimeProcess, overtimeTask, 1);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_overtime WHERE id = ?", Integer.class, overtimeId));
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.overtime' AND business_id = " + overtimeId
                + " AND entry_type = 3 AND change_hours = 2.00"));

        // 并发同值终态回调：PG 行锁串行后只写一次扣减。
        String otherToken = tokenOf(OTHER_APPLICANT);
        long raceLeave = createLeaveDraft(otherToken, personalId, LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 8), "PGATT并发回调");
        submitLeave(otherToken, raceLeave, "pgatt-race-callback")
                .andExpect(jsonPath("$.code").value(200));
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        List<Throwable> callbackErrors = ConcurrencyContractSupport.runConcurrent(2,
                () -> transactions.executeWithoutResult(status ->
                        leaveCallback.onTerminal(raceLeave, BusinessApprovalOutcome.APPROVED)));
        for (Throwable error : callbackErrors) {
            assertNull(error, () -> "并发同值终态回调不得失败: " + error);
        }
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, raceLeave));
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave_ledger "
                + "WHERE business_type = 'attendance.leave' AND business_id = " + raceLeave
                + " AND entry_type = 2 AND change_hours = -8.00"));

        // 并发余额扣减：同一用户两张不重叠的请假草稿，只允许一张通过余额校验提交。
        grant(adminToken, annualId, List.of(POOR_APPLICANT), "8.00", "PGATT并发余额")
                .andExpect(jsonPath("$.code").value(200));
        String poorToken = tokenOf(POOR_APPLICANT);
        long poorFirst = createLeaveDraft(poorToken, annualId, LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 7), "PGATT并发余额一");
        long poorSecond = createLeaveDraft(poorToken, annualId, LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 8), "PGATT并发余额二");
        long[] poorIds = {poorFirst, poorSecond};
        String[] poorBodies = new String[2];
        List<Runnable> balanceActions = new ArrayList<>();
        for (int slot = 0; slot < 2; slot++) {
            int index = slot;
            balanceActions.add(() -> {
                try {
                    poorBodies[index] = mockMvc.perform(post("/admin/attendance/my/leave/"
                                    + poorIds[index] + "/submit")
                                    .header("token", poorToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"pgatt-balance-" + index + "\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> balanceErrors = ConcurrencyContractSupport.runConcurrent(balanceActions);
        for (Throwable error : balanceErrors) {
            assertNull(error, () -> "并发余额扣减不得泄漏底层异常: " + error);
        }
        int balanceAccepted = 0;
        int balanceRejected = 0;
        for (String body : poorBodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                balanceAccepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("可用余额不足", JsonPath.read(body, "$.message"), body);
                balanceRejected++;
            }
        }
        assertEquals(1, balanceAccepted, "并发余额提交只能有一张成功");
        assertEquals(1, balanceRejected);
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave WHERE applicant_id = "
                + POOR_APPLICANT + " AND status = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'attendance.leave' "
                + "AND business_id IN (" + poorFirst + ", " + poorSecond + ")"));
        Map<String, Object> poorBalance = balanceOf(poorToken, annualId);
        assertDecimal("8.00", poorBalance.get("pendingHours"));
        assertDecimal("0.00", poorBalance.get("availableHours"));

        // 并发重叠请假提交：同一用户重叠日期只允许一张在途，后到者命名 201。
        long overlapFirst = createLeaveDraft(otherToken, personalId, LocalDate.of(2026, 12, 15),
                LocalDate.of(2026, 12, 16), "PGATT并发重叠一");
        long overlapSecond = createLeaveDraft(otherToken, personalId, LocalDate.of(2026, 12, 16),
                LocalDate.of(2026, 12, 17), "PGATT并发重叠二");
        long[] overlapIds = {overlapFirst, overlapSecond};
        String[] overlapBodies = new String[2];
        List<Runnable> overlapActions = new ArrayList<>();
        for (int slot = 0; slot < 2; slot++) {
            int index = slot;
            overlapActions.add(() -> {
                try {
                    overlapBodies[index] = mockMvc.perform(post("/admin/attendance/my/leave/"
                                    + overlapIds[index] + "/submit")
                                    .header("token", otherToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"pgatt-overlap-" + index + "\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> overlapErrors = ConcurrencyContractSupport.runConcurrent(overlapActions);
        for (Throwable error : overlapErrors) {
            assertNull(error, () -> "并发重叠提交不得泄漏底层异常: " + error);
        }
        int overlapAccepted = 0;
        int overlapRejected = 0;
        for (String body : overlapBodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                overlapAccepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("与本人已通过或在途的请假日期重叠", JsonPath.read(body, "$.message"), body);
                overlapRejected++;
            }
        }
        assertEquals(1, overlapAccepted);
        assertEquals(1, overlapRejected);
        assertEquals(1, count("SELECT COUNT(*) FROM attendance_leave WHERE id IN ("
                + overlapFirst + ", " + overlapSecond + ") AND status = 1"));
    }

    @Test
    void sameIdempotencyKeyAcrossDocumentsIsRejectedAfterPgUniqueConflictRollback()
            throws Exception {
        long personalId = leaveTypeId("事假");
        String applicantToken = tokenOf(APPLICANT);
        long first = createLeaveDraft(applicantToken, personalId, LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 7), "PGATT同键甲");
        long second = createLeaveDraft(applicantToken, personalId, LocalDate.of(2026, 12, 8),
                LocalDate.of(2026, 12, 8), "PGATT同键乙");

        submitLeave(applicantToken, first, "pgatt-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        // 第二张单同键：PG 唯一索引冲突事务已回滚，同键重放识别只认同单同单号，故命名 201。
        submitLeave(applicantToken, second, "pgatt-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("提交标识已被使用"));
        assertEquals(0, statusOfLeave(second));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'attendance.leave' "
                + "AND business_id IN (" + first + ", " + second + ")"));

        // 冲突回滚后换键重试成功。
        submitLeave(applicantToken, second, "pgatt-shared-key-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'attendance.leave' "
                + "AND business_id IN (" + first + ", " + second + ")"));
    }

    // ------------------------------------------------------------------
    // 夹具与请求
    // ------------------------------------------------------------------

    private void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM attendance_leave_ledger WHERE user_id BETWEEN 41100 AND 41199 "
                + "OR operator_user_id BETWEEN 41100 AND 41199");
        jdbcTemplate.update("DELETE FROM attendance_leave WHERE applicant_id BETWEEN 41100 AND 41199");
        jdbcTemplate.update("DELETE FROM attendance_overtime WHERE applicant_id BETWEEN 41100 AND 41199");
        jdbcTemplate.update("DELETE FROM attendance_punch WHERE user_id BETWEEN 41100 AND 41199");
        jdbcTemplate.update("DELETE FROM attendance_group_member WHERE group_id = ? "
                + "OR user_id BETWEEN 41100 AND 41199", GROUP_ID);
        jdbcTemplate.update("DELETE FROM attendance_group WHERE id = ?", GROUP_ID);
        jdbcTemplate.update("DELETE FROM attendance_shift WHERE id = ?", SHIFT_ID);
        jdbcTemplate.update("DELETE FROM attendance_holiday WHERE name LIKE 'PGATT%'");
        jdbcTemplate.update("DELETE FROM attendance_leave_type WHERE name LIKE 'PGATT%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 4110 AND 4119");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 4110 AND 4119");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 41100 AND 41199 "
                + "OR role_id BETWEEN 4110 AND 4119");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 41100 AND 41199 AND id <> 1");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 4110 AND 4119");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'PGATT%'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE title IN "
                + "('考勤·新增假期类型','考勤·修改假期类型','考勤·删除假期类型','考勤·假期发放')");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN "
                + "('attendance.leave', 'attendance.overtime'))");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type IN "
                + "('attendance.leave', 'attendance.overtime')");
    }

    private void restoreLeaveTypes() {
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1, overtime_credit = 0, "
                + "overtime_credit_slot = NULL WHERE is_deleted = 0 AND name NOT LIKE 'PGATT%'");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1, balance_required = 1, "
                + "overtime_credit = 1, overtime_credit_slot = 1 WHERE name = '调休' AND is_deleted = 0");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1, balance_required = 1, "
                + "overtime_credit = 0, overtime_credit_slot = NULL WHERE name = '年假' AND is_deleted = 0");
        jdbcTemplate.update("UPDATE attendance_leave_type SET status = 1, balance_required = 0, "
                + "overtime_credit = 0, overtime_credit_slot = NULL WHERE name IN ('事假', '病假', '婚丧产假') "
                + "AND is_deleted = 0");
    }

    private void insertDept(long id, long parentId, String ancestors, String name, Long leader) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, leader_user_id, "
                        + "sort_value, status, is_deleted) VALUES (?, ?, ?, ?, ?, 0, 1, 0)",
                id, parentId, ancestors, name, leader);
    }

    private long insertUser(long id, String username, String name, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, "
                        + "status, token_version, is_deleted) VALUES (?, ?, '', ?, '13800041100', ?, ?, 0, 0)",
                id, username, name, deptId, status);
        return id;
    }

    private void insertRole(long id, String code, int dataScope) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", id, code, code, dataScope);
    }

    private void grantMenu(long roleId, String column, String value) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE " + column + " = ? AND is_deleted = 0 LIMIT 1",
                Long.class, value);
        assertNotNull(menuId, "菜单不存在: " + value);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void assignRole(long userId, long roleId) {
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                userId, roleId);
    }

    private void insertMember(long userId) {
        jdbcTemplate.update("INSERT INTO attendance_group_member (group_id, user_id, create_time, "
                + "update_time) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", GROUP_ID, userId);
    }

    private void insertHoliday(LocalDate date, String name, int dayType) {
        jdbcTemplate.update("INSERT INTO attendance_holiday (holiday_date, name, day_type, create_time, "
                + "update_time) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                date, name, dayType);
    }

    private void insertPunch(long userId, LocalDate date, int slot, LocalTime time, int source,
                             Long operatorId) {
        jdbcTemplate.update("INSERT INTO attendance_punch (user_id, punch_date, slot, punch_time, source, "
                        + "operator_user_id, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                userId, date, slot, date.atTime(time), source, operatorId);
    }

    private void insertLeaveRow(long applicantId, long leaveTypeId, LocalDate start, LocalDate end,
                                int days, String hours, int status, String reason) {
        jdbcTemplate.update("INSERT INTO attendance_leave (applicant_id, leave_type_id, start_date, "
                        + "end_date, days, hours, reason, status, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                applicantId, leaveTypeId, start, end, days, new BigDecimal(hours), reason, status);
    }

    private void insertOvertimeRow(long applicantId, LocalDate date, LocalTime start, LocalTime end,
                                   String hours, int status) {
        jdbcTemplate.update("INSERT INTO attendance_overtime (applicant_id, overtime_date, start_time, "
                        + "end_time, hours, reason, status, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, 'PGATT统计加班', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                applicantId, date, start, end, new BigDecimal(hours), status);
    }

    private long insertLedgerRow(long userId, long leaveTypeId, int entryType, String changeHours,
                                 String businessType, Long businessId, Long operatorUserId,
                                 String remark, LocalDate createDate) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO attendance_leave_ledger (user_id, leave_type_id, entry_type, change_hours, "
                        + "business_type, business_id, operator_user_id, remark, create_time, update_time, "
                        + "is_deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0) RETURNING id",
                Long.class, userId, leaveTypeId, entryType, new BigDecimal(changeHours), businessType,
                businessId, operatorUserId, remark, createDate.atTime(10, 0), createDate.atTime(10, 0));
    }

    private long createLeaveDraft(String token, long leaveTypeId, LocalDate start, LocalDate end,
                                  String reason) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/attendance/my/leave/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":" + leaveTypeId + ",\"startDate\":\"" + start
                                + "\",\"endDate\":\"" + end + "\",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存请假草稿");
        return longValue(result, "$.data.id");
    }

    private ResultActions submitLeave(String token, long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/attendance/my/leave/" + id + "/submit")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private long createOvertimeDraft(String token, LocalDate date, String start, String end,
                                     String reason) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/attendance/my/overtime/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overtimeDate\":\"" + date + "\",\"startTime\":\"" + start
                                + "\",\"endTime\":\"" + end + "\",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存加班草稿");
        return longValue(result, "$.data.id");
    }

    private ResultActions submitOvertime(String token, long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/attendance/my/overtime/" + id + "/submit")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private ResultActions grant(String token, long leaveTypeId, List<Long> userIds, String hours,
                                String remark) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (Long userId : userIds) {
            if (ids.length() > 0) {
                ids.append(',');
            }
            ids.append(userId);
        }
        return mockMvc.perform(post("/admin/attendance/ledger/grant")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"leaveTypeId\":" + leaveTypeId + ",\"userIds\":[" + ids
                        + "],\"changeHours\":" + hours + ",\"remark\":\"" + remark + "\"}"));
    }

    private ResultActions saveLeaveType(String name, int balanceRequired, int overtimeCredit,
                                        int status, int sortNo) throws Exception {
        return mockMvc.perform(post("/admin/attendance/leave-type/save")
                .header("token", adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"balanceRequired\":" + balanceRequired
                        + ",\"overtimeCredit\":" + overtimeCredit + ",\"status\":" + status
                        + ",\"sortNo\":" + sortNo + ",\"remark\":\"\"}"));
    }

    private ResultActions updateLeaveType(long id, String name, int balanceRequired,
                                          int overtimeCredit, int status, int sortNo)
            throws Exception {
        return mockMvc.perform(put("/admin/attendance/leave-type/update")
                .header("token", adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":" + id + ",\"name\":\"" + name + "\",\"balanceRequired\":"
                        + balanceRequired + ",\"overtimeCredit\":" + overtimeCredit
                        + ",\"status\":" + status + ",\"sortNo\":" + sortNo + ",\"remark\":\"\"}"));
    }

    private void releaseOvertimeCreditSlot(long typeId) {
        jdbcTemplate.update("UPDATE attendance_leave_type SET overtime_credit = 0, "
                + "overtime_credit_slot = NULL WHERE id = ?", typeId);
    }

    private Map<String, Object> balanceOf(String token, long leaveTypeId) throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/attendance/my/balances").header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> rows = JsonPath.read(
                result.getResponse().getContentAsString(), "$.data");
        for (Map<String, Object> row : rows) {
            if (intValue(row.get("leaveTypeId")) == leaveTypeId) {
                return row;
            }
        }
        throw new AssertionError("余额中找不到假期类型 " + leaveTypeId);
    }

    private Map<Long, Map<String, Object>> statRows(MvcResult result) throws Exception {
        List<Map<String, Object>> rows = JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.records");
        Map<Long, Map<String, Object>> byUser = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            byUser.put((long) intValue(row.get("userId")), row);
        }
        return byUser;
    }

    private Map<String, Map<String, Object>> daysByDate(MvcResult result) throws Exception {
        List<Map<String, Object>> days = JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.days");
        Map<String, Map<String, Object>> byDate = new LinkedHashMap<>();
        for (Map<String, Object> day : days) {
            byDate.put(String.valueOf(day.get("date")), day);
        }
        return byDate;
    }

    private List<LocalDate> febWorkdays() {
        LocalDate begin = LocalDate.of(2027, 2, 1);
        LocalDate end = YearMonth.of(2027, 2).atEndOfMonth();
        List<LocalDate> workdays = new ArrayList<>();
        for (LocalDate date = begin; !date.isAfter(end); date = date.plusDays(1)) {
            boolean workday = date.getDayOfWeek().getValue() <= 5;
            if (date.equals(LocalDate.of(2027, 2, 12))) {
                workday = false;
            }
            if (date.equals(LocalDate.of(2027, 2, 14))) {
                workday = true;
            }
            if (workday) {
                workdays.add(date);
            }
        }
        return workdays;
    }

    private long leaveTypeId(String name) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM attendance_leave_type WHERE name = ? AND is_deleted = 0 LIMIT 1",
                Long.class, name);
        assertNotNull(id, "假期类型不存在: " + name);
        return id;
    }

    private String tokenOf(long userId) {
        String username = jdbcTemplate.queryForObject(
                "SELECT username FROM sys_user WHERE id = ?", String.class, userId);
        return authTokens.token(userId, username);
    }

    private int statusOfLeave(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_leave WHERE id = ?", Integer.class, id);
        return status == null ? -99 : status;
    }

    private int statusOfOvertime(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM attendance_overtime WHERE id = ?", Integer.class, id);
        return status == null ? -99 : status;
    }

    private int count(String sql) {
        return PostgresTestFixtures.count(jdbcTemplate, sql);
    }

    private static long longValue(MvcResult result, String path) throws Exception {
        return PostgresTestFixtures.longValue(result, path);
    }

    private static int intValue(Object value) {
        return value == null ? -999 : ((Number) value).intValue();
    }

    private static void assertDecimal(String expected, Object actual) {
        PostgresTestFixtures.assertDecimal(expected, actual);
    }
}
