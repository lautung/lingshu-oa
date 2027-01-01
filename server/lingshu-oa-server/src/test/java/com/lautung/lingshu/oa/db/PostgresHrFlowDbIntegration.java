package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.approval.HrResignApprovalCallback;
import com.lautung.lingshu.oa.hr.approval.HrTransferApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresConcurrencySupport;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
 * 人事域（调岗、离职、员工档案）在真实 PostgreSQL 上的 HTTP 合同与真实审批流程回归（#639 T04 / #644）。
 *
 * <p>覆盖：调岗/离职从草稿到真实 Flowable 审批通过后的档案、账号组织镜像、异动台账回写；
 * 撤回后重提、重复回写幂等、审批失败整体回滚；并发提交在 PostgreSQL 行锁下只允许一张在途单；
 * 员工列表分页排序、日期边界（待入职/合同到期）、关键字大小写、五档数据范围与工号/身份证/账号唯一性。
 */
@PostgresDbIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresHrFlowDbIntegration {

    private static final long DEPT_ROOT = 4010L;
    private static final long DEPT_CHILD = 4011L;
    private static final long DEPT_GRAND = 4012L;
    private static final long DEPT_OTHER = 4013L;
    private static final long POST_PRIMARY = 40101L;
    private static final long POST_NEXT = 40102L;
    private static final long POST_DISABLED = 40103L;

    private static final long APPROVER = 40110L;
    private static final long ROLE_SCOPE_ALL = 4010L;
    private static final long ROLE_SCOPE_SUBTREE = 4011L;
    private static final long ROLE_SCOPE_SELF = 4012L;
    private static final long ROLE_SCOPE_DEPT = 4013L;

    private static final String TRANSFER_TEMPLATE = "PGHR调岗审批";
    private static final String RESIGN_TEMPLATE = "PGHR离职审批";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_hr_flow_it");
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
    private HrTransferApprovalCallback transferCallback;

    @Autowired
    private HrResignApprovalCallback resignCallback;

    private String adminToken;
    private final LocalDate today = LocalDate.now();

    @BeforeAll
    void publishTemplates() throws Exception {
        adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        PostgresBusinessFixtures.publishBusinessTemplate(mockMvc, jdbcTemplate, adminToken,
                TRANSFER_TEMPLATE, "hr.transfer", "processes/hr-transfer.bpmn20.xml");
        PostgresBusinessFixtures.publishBusinessTemplate(mockMvc, jdbcTemplate, adminToken,
                RESIGN_TEMPLATE, "hr.resign", "processes/hr-resign.bpmn20.xml");
    }

    @BeforeEach
    void seedFixtures() {
        PostgresBusinessFixtures.clearApprovalRuntime(jdbcTemplate, runtimeService, historyService);
        cleanFixtures();
        insertUser(APPROVER, "pghr_approver", "PGHR审批人", DEPT_ROOT, 1);
        insertDept(DEPT_ROOT, 0, ",0," + DEPT_ROOT + ",", "PGHR总部", APPROVER);
        insertDept(DEPT_CHILD, DEPT_ROOT, ",0," + DEPT_ROOT + "," + DEPT_CHILD + ",", "PGHR研发部", null);
        insertDept(DEPT_GRAND, DEPT_CHILD,
                ",0," + DEPT_ROOT + "," + DEPT_CHILD + "," + DEPT_GRAND + ",", "PGHR前端组", null);
        insertDept(DEPT_OTHER, 0, ",0," + DEPT_OTHER + ",", "PGHR销售部", null);
        insertPost(POST_PRIMARY, "pghr_primary", "PGHR主岗", 1);
        insertPost(POST_NEXT, "pghr_next", "PGHR新岗", 1);
        insertPost(POST_DISABLED, "pghr_disabled", "PGHR停用岗", 0);
        // 人事单据发起人是人事操作员 admin，DEPT_LEADER 按发起人部门解析到 approver。
        jdbcTemplate.update("UPDATE sys_user SET dept_id = ? WHERE id = 1", DEPT_ROOT);
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'hr_resign_reason'");
    }

    @AfterEach
    void cleanUp() {
        cleanFixtures();
    }

    @Test
    void transferApprovalFlowSettlesArchiveAccountAndChangeLedgerOnPostgres() throws Exception {
        long targetUser = insertUser(40111L, "pghr_target", "PGHR调岗目标", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR调岗目标", "13800040111", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(30), null);

        Map<String, Object> saved = jdbcTemplate.queryForMap(
                "SELECT employee_no, status, user_id, dept_id, post_id FROM hr_employee WHERE id = ?",
                employeeId);
        assertEquals("EMP0001", saved.get("employee_no"));
        assertEquals(targetUser, ((Number) saved.get("user_id")).longValue());
        assertEquals(DEPT_CHILD, ((Number) saved.get("dept_id")).longValue());
        assertEquals(List.of(POST_PRIMARY), jdbcTemplate.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ? AND is_deleted = 0",
                Long.class, targetUser));
        assertEquals(DEPT_CHILD, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, targetUser));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 1 AND user_id = " + targetUser
                + " AND business_type IS NULL"));

        long transferId = createTransfer(employeeId, DEPT_ROOT, POST_NEXT,
                today.plusDays(5), "PGHR组织调整");
        mockMvc.perform(get("/admin/hr/transfer/get/" + transferId).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.employeeNo").value("EMP0001"))
                .andExpect(jsonPath("$.data.employeeName").value("PGHR调岗目标"))
                .andExpect(jsonPath("$.data.deptId").value((int) DEPT_CHILD))
                .andExpect(jsonPath("$.data.deptName").value("PGHR研发部"))
                .andExpect(jsonPath("$.data.newDeptName").value("PGHR总部"))
                .andExpect(jsonPath("$.data.newPostName").value("PGHR新岗"))
                .andExpect(jsonPath("$.data.effectiveDate").value(today.plusDays(5).toString()))
                .andExpect(jsonPath("$.data.reason").value("PGHR组织调整"));

        mockMvc.perform(get("/admin/hr/transfer/by-employee/" + employeeId)
                        .param("status", "0").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) transferId));
        mockMvc.perform(get("/admin/hr/transfer/by-employee/" + employeeId)
                        .param("status", "99").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据状态不合法"));

        mockMvc.perform(put("/admin/hr/transfer/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + transferId + ",\"employeeId\":" + employeeId
                                + ",\"newDeptId\":" + DEPT_ROOT + ",\"newPostId\":" + POST_NEXT
                                + ",\"effectiveDate\":\"" + today.plusDays(6)
                                + "\",\"reason\":\"PGHR组织调整二\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.reason").value("PGHR组织调整二"))
                .andExpect(jsonPath("$.data.effectiveDate").value(today.plusDays(6).toString()));

        MvcResult submitted = submitTransfer(transferId, "pghr-transfer-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.approval.status").value(1))
                .andReturn();
        long processId = ((Number) JsonPath.read(submitted.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();

        Map<String, Object> process = jdbcTemplate.queryForMap(
                "SELECT user_id, business_type, business_id, idempotency_key, status, form_values "
                        + "FROM oa_process WHERE id = ?", processId);
        assertEquals(1L, ((Number) process.get("user_id")).longValue());
        assertEquals("hr.transfer", process.get("business_type"));
        assertEquals(transferId, ((Number) process.get("business_id")).longValue());
        assertEquals("pghr-transfer-1", process.get("idempotency_key"));
        assertEquals(1, ((Number) process.get("status")).intValue());
        assertTrue(String.valueOf(process.get("form_values")).contains("PGHR总部"));
        assertEquals(DEPT_CHILD, ((Number) jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_transfer WHERE id = ?", Long.class, transferId)).longValue());
        assertEquals(targetUser, ((Number) jdbcTemplate.queryForObject(
                "SELECT user_id FROM hr_transfer WHERE id = ?", Long.class, transferId)).longValue());

        submitTransfer(transferId, "pghr-transfer-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value((int) processId));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + transferId));
        submitTransfer(transferId, "pghr-transfer-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已在审批中"));

        String approverToken = authTokens.token(APPROVER, "pghr_approver");
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
        Map<String, Object> employee = jdbcTemplate.queryForMap(
                "SELECT dept_id, post_id, status FROM hr_employee WHERE id = ?", employeeId);
        assertEquals(DEPT_ROOT, ((Number) employee.get("dept_id")).longValue());
        assertEquals(POST_NEXT, ((Number) employee.get("post_id")).longValue());
        assertEquals(DEPT_ROOT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, targetUser));
        assertEquals(List.of(POST_NEXT), jdbcTemplate.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ? AND is_deleted = 0",
                Long.class, targetUser));
        Map<String, Object> change = jdbcTemplate.queryForMap(
                "SELECT change_type, old_dept_id, dept_id, old_post_id, post_id, effective_date, "
                        + "business_type, business_id, operator_user_id, user_id, reason "
                        + "FROM hr_employee_change WHERE employee_id = ? AND change_type = 2",
                employeeId);
        assertEquals(2, ((Number) change.get("change_type")).intValue());
        assertEquals(DEPT_CHILD, ((Number) change.get("old_dept_id")).longValue());
        assertEquals(DEPT_ROOT, ((Number) change.get("dept_id")).longValue());
        assertEquals(POST_PRIMARY, ((Number) change.get("old_post_id")).longValue());
        assertEquals(POST_NEXT, ((Number) change.get("post_id")).longValue());
        assertEquals(today.plusDays(6).toString(), String.valueOf(change.get("effective_date")));
        assertEquals("hr.transfer", change.get("business_type"));
        assertEquals(transferId, ((Number) change.get("business_id")).longValue());
        assertEquals(1L, ((Number) change.get("operator_user_id")).longValue());
        assertEquals(targetUser, ((Number) change.get("user_id")).longValue());
        assertEquals("PGHR组织调整二", change.get("reason"));

        // 审批通过后单据锁定：不可改、不可删。
        mockMvc.perform(put("/admin/hr/transfer/update").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + transferId + ",\"employeeId\":" + employeeId
                                + ",\"newDeptId\":" + DEPT_CHILD + ",\"newPostId\":" + POST_NEXT
                                + ",\"effectiveDate\":\"" + today.plusDays(6) + "\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调岗单当前状态不能修改"));
        mockMvc.perform(delete("/admin/hr/transfer/remove/" + transferId).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅草稿状态的调岗单允许删除"));

        // 异动台账：PG 上大小写不敏感关键字、类型/日期边界筛选、分页与审批摘要。
        mockMvc.perform(get("/admin/hr/change/1/50").header("token", adminToken)
                        .param("keyword", "pghr调岗").param("changeType", "2"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("EMP0001"))
                .andExpect(jsonPath("$.data.records[0].oldDeptName").value("PGHR研发部"))
                .andExpect(jsonPath("$.data.records[0].deptName").value("PGHR总部"))
                .andExpect(jsonPath("$.data.records[0].postName").value("PGHR新岗"))
                .andExpect(jsonPath("$.data.records[0].businessType").value("hr.transfer"))
                .andExpect(jsonPath("$.data.records[0].operatorName").value("管理员"));
        mockMvc.perform(get("/admin/hr/change/1/50").header("token", adminToken)
                        .param("keyword", "pghr调岗")
                        .param("beginDate", today.plusDays(6).toString())
                        .param("endDate", today.plusDays(6).toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/admin/hr/change/1/50").header("token", adminToken)
                        .param("keyword", "pghr调岗")
                        .param("beginDate", today.plusDays(7).toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/hr/change/1/2").header("token", adminToken)
                        .param("keyword", "pghr调岗"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(2));

        mockMvc.perform(get("/admin/hr/employee/get/" + employeeId).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.transfers[0].id").value((int) transferId))
                .andExpect(jsonPath("$.data.transfers[0].status").value(2))
                .andExpect(jsonPath("$.data.transfers[0].approval.status").value(2));
    }

    @Test
    void resignApprovalFlowSettlesArchiveDeactivatesAccountAndWritesReasonLabelOnPostgres()
            throws Exception {
        long targetUser = insertUser(40112L, "pghr_resign_target", "PGHR离职目标", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR离职目标", "13800040112", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(60), null);

        // 离职原因缺失/停用：提交校验 201 且单据留草稿。
        long missingReason = createResign(employeeId, today.plusDays(30), null, "");
        submitResign(missingReason, "pghr-resign-no-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职原因不能为空"));
        assertEquals(0, statusOfResign(missingReason));
        mockMvc.perform(delete("/admin/hr/resign/remove/" + missingReason).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200));

        jdbcTemplate.update("UPDATE sys_dict_data SET status = 0 "
                + "WHERE dict_type = 'hr_resign_reason' AND dict_value = '2'");
        long disabledReason = createResign(employeeId, today.plusDays(30), "2", "");
        submitResign(disabledReason, "pghr-resign-disabled-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职原因不存在或已停用"));
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 "
                + "WHERE dict_type = 'hr_resign_reason' AND dict_value = '2'");
        mockMvc.perform(delete("/admin/hr/resign/remove/" + disabledReason).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200));

        long resignId = createResign(employeeId, today.plusDays(30), "1", "PGHR交接说明");
        MvcResult submitted = submitResign(resignId, "pghr-resign-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.reasonLabel").value("个人原因"))
                .andReturn();
        long processId = ((Number) JsonPath.read(submitted.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();

        String approverToken = authTokens.token(APPROVER, "pghr_approver");
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, resignId));
        Map<String, Object> employee = jdbcTemplate.queryForMap(
                "SELECT status, leave_date FROM hr_employee WHERE id = ?", employeeId);
        assertEquals(0, ((Number) employee.get("status")).intValue());
        assertEquals(today.plusDays(30).toString(), String.valueOf(employee.get("leave_date")));
        Map<String, Object> change = jdbcTemplate.queryForMap(
                "SELECT change_type, dept_id, post_id, effective_date, business_type, business_id, "
                        + "operator_user_id, user_id, reason FROM hr_employee_change "
                        + "WHERE employee_id = ? AND change_type = 3", employeeId);
        assertEquals(3, ((Number) change.get("change_type")).intValue());
        assertEquals(DEPT_CHILD, ((Number) change.get("dept_id")).longValue());
        assertEquals(POST_PRIMARY, ((Number) change.get("post_id")).longValue());
        assertEquals(today.plusDays(30).toString(), String.valueOf(change.get("effective_date")));
        assertEquals("hr.resign", change.get("business_type"));
        assertEquals(resignId, ((Number) change.get("business_id")).longValue());
        assertEquals(1L, ((Number) change.get("operator_user_id")).longValue());
        assertEquals(targetUser, ((Number) change.get("user_id")).longValue());
        assertEquals("个人原因", change.get("reason"));

        Map<String, Object> account = jdbcTemplate.queryForMap(
                "SELECT status, token_version FROM sys_user WHERE id = ?", targetUser);
        assertEquals(0, ((Number) account.get("status")).intValue());
        assertEquals(1L, ((Number) account.get("token_version")).longValue());

        mockMvc.perform(get("/admin/hr/resign/get/" + resignId).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.reasonLabel").value("个人原因"))
                .andExpect(jsonPath("$.data.approval.status").value(2));
        mockMvc.perform(get("/admin/hr/employee/get/" + employeeId).header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.leaveDate").value(today.plusDays(30).toString()))
                .andExpect(jsonPath("$.data.resigns[0].id").value((int) resignId));
    }

    @Test
    void withdrawResubmitDuplicateWritebackAndConcurrentCallbacksOnPostgres() throws Exception {
        long targetUser = insertUser(40113L, "pghr_withdraw", "PGHR撤回重提", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR撤回重提", "13800040113", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(20), null);
        long transferId = createTransfer(employeeId, DEPT_ROOT, POST_NEXT,
                today.plusDays(3), "PGHR撤回重提");

        MvcResult firstSubmit = submitTransfer(transferId, "pghr-withdraw-1")
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        long firstProcess = ((Number) JsonPath.read(firstSubmit.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();
        PostgresBusinessFixtures.withdraw(mockMvc, adminToken, firstProcess)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(-2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 2"));

        // 撤回后可重提同一单据：新审批、单据号不变。
        MvcResult secondSubmit = submitTransfer(transferId, "pghr-withdraw-2")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value((int) transferId))
                .andExpect(jsonPath("$.data.status").value(1))
                .andReturn();
        long secondProcess = ((Number) JsonPath.read(secondSubmit.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();
        assertNotEquals(firstProcess, secondProcess);
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + transferId));

        String approverToken = authTokens.token(APPROVER, "pghr_approver");
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, secondProcess);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, secondProcess, taskId, 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 2"));

        // 同值重复回写 = no-op，不新增异动；异值终态 = 201「调岗单终态冲突」。
        transferCallback.onTerminal(transferId, BusinessApprovalOutcome.APPROVED);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 2"));
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> transferCallback.onTerminal(transferId, BusinessApprovalOutcome.REJECTED));
        assertEquals(201, conflict.getCode());
        assertEquals("调岗单终态冲突", conflict.getMessage());
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));

        // 并发同值终态回调：PG 行锁串行化后只结算一次、只写一条异动。
        long secondUser = insertUser(40114L, "pghr_race_cb", "PGHR并发回调", DEPT_CHILD, 1);
        long secondEmployee = saveEmployee("PGHR并发回调", "13800040114", secondUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(20), null);
        long raceTransfer = createTransfer(secondEmployee, DEPT_OTHER, POST_NEXT,
                today.plusDays(4), "PGHR并发终态");
        submitTransfer(raceTransfer, "pghr-race-cb").andExpect(jsonPath("$.code").value(200));

        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(2,
                () -> transactions.executeWithoutResult(status ->
                        transferCallback.onTerminal(raceTransfer, BusinessApprovalOutcome.APPROVED)));
        for (Throwable error : errors) {
            assertNull(error, () -> "并发同值终态回调不得失败: " + error);
        }
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, raceTransfer));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + secondEmployee + " AND change_type = 2"));
        assertEquals(DEPT_OTHER, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, secondEmployee));
    }

    @Test
    void failedTransferWritebackRollsBackWholeApprovalOnPostgres() throws Exception {
        long targetUser = insertUser(40115L, "pghr_rollback", "PGHR失败回滚", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR失败回滚", "13800040115", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(20), null);
        long transferId = createTransfer(employeeId, DEPT_ROOT, POST_NEXT,
                today.plusDays(2), "PGHR回滚");
        MvcResult submitted = submitTransfer(transferId, "pghr-rollback-1")
                .andExpect(jsonPath("$.code").value(200)).andReturn();
        long processId = ((Number) JsonPath.read(submitted.getResponse().getContentAsString(),
                "$.data.approval.processId")).longValue();

        // 员工已被置离职：通过回写校验失败，整个审批动作在 PG 上整体回滚。
        jdbcTemplate.update("UPDATE hr_employee SET status = 0 WHERE id = ?", employeeId);
        String approverToken = authTokens.token(APPROVER, "pghr_approver");
        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approve(mockMvc, approverToken, processId, taskId, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工已离职，调岗单不能再通过生效"));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 2"));
        assertEquals(DEPT_CHILD, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
        // 审批任务仍留在待办，未被错误推进。
        assertEquals(taskId, PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId));

        // 恢复在职后可重试通过，回写恰好一次。
        jdbcTemplate.update("UPDATE hr_employee SET status = 1 WHERE id = ?", employeeId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId + " AND change_type = 2"));
        assertEquals(DEPT_ROOT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, employeeId));
    }

    @Test
    void concurrentTransferSubmitsForSameEmployeeAllowOnlyOneInFlightOnPostgres() throws Exception {
        long targetUser = insertUser(40116L, "pghr_concurrent", "PGHR并发提交", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR并发提交", "13800040116", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(20), null);
        long first = createTransfer(employeeId, DEPT_ROOT, POST_NEXT, today.plusDays(10), "PGHR并发一");
        long second = createTransfer(employeeId, DEPT_OTHER, POST_NEXT, today.plusDays(12), "PGHR并发二");
        long[] ids = {first, second};
        String[] bodies = new String[2];
        List<Runnable> actions = new java.util.ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            actions.add(() -> {
                try {
                    bodies[slot] = mockMvc.perform(post("/admin/hr/transfer/" + ids[slot] + "/submit")
                                    .header("token", adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"pghr-race-" + slot + "\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        for (Throwable error : errors) {
            assertNull(error, () -> "并发提交不得泄漏底层异常: " + error);
        }
        int accepted = 0;
        int rejected = 0;
        for (String body : bodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                accepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("该员工已有在途调岗单，不能重复提交", JsonPath.read(body, "$.message"), body);
                rejected++;
            }
        }
        assertEquals(1, accepted, "同一员工并发提交只允许一张在途调岗单");
        assertEquals(1, rejected);
        assertEquals(1, count("SELECT COUNT(*) FROM hr_transfer WHERE employee_id = " + employeeId
                + " AND status = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id IN (" + first + ", " + second + ")"));
    }

    @Test
    void submitRechecksScopeAfterLockingEmployeeOnPostgres() throws Exception {
        long targetUser = insertUser(40117L, "pghr_scope_target", "PGHR范围目标", DEPT_CHILD, 1);
        long employeeId = saveEmployee("PGHR范围目标", "13800040117", targetUser,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(20), null);
        long transferId = createTransfer(employeeId, DEPT_ROOT, POST_NEXT,
                today.plusDays(8), "PGHR范围复核");

        long scopedUser = insertUser(40118L, "pghr_scope_op", "PGHR部门操作员", DEPT_CHILD, 1);
        insertRole(ROLE_SCOPE_SUBTREE, "pghr_subtree", 4);
        grantMenu(ROLE_SCOPE_SUBTREE, "path", "/business/hr/employee");
        grantMenu(ROLE_SCOPE_SUBTREE, "perms", "hr:employee:transfer");
        assignRole(scopedUser, ROLE_SCOPE_SUBTREE);
        String scopedToken = authTokens.token(scopedUser, "pghr_scope_op");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch employeeLocked = new CountDownLatch(1);
        CountDownLatch releaseMove = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> mover = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.update("UPDATE hr_employee SET dept_id = ? WHERE id = ?",
                        DEPT_OTHER, employeeId);
                employeeLocked.countDown();
                ConcurrencyContractSupport.await(releaseMove);
            }));
            assertTrue(employeeLocked.await(10, TimeUnit.SECONDS), "员工行锁未持有");

            Future<String> submitter = pool.submit(() -> mockMvc.perform(
                            post("/admin/hr/transfer/" + transferId + "/submit").header("token", scopedToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"pghr-scope-recheck\"}"))
                    .andReturn().getResponse().getContentAsString());
            String waiting = PostgresConcurrencySupport.awaitBlockedStatement(
                    jdbcTemplate, "hr_employee", "调岗提交");
            assertTrue(waiting.toLowerCase(java.util.Locale.ROOT).contains("for update"), waiting);

            releaseMove.countDown();
            mover.get(10, TimeUnit.SECONDS);
            String body = submitter.get(20, TimeUnit.SECONDS);
            int code = JsonPath.read(body, "$.code");
            assertEquals(201, code, body);
            assertEquals("调岗单不存在", JsonPath.read(body, "$.message"), body);
        } finally {
            releaseMove.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(0, statusOfTransfer(transferId));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + transferId));
    }

    @Test
    void employeeListPaginationDateBoundariesKeywordAndScopeOnPostgres() throws Exception {
        long selfUser = insertUser(40121L, "pghr_self", "PGHR本人", DEPT_ROOT, 1);
        long otherUser = insertUser(40122L, "pghr_other", "PGHR他人", DEPT_ROOT, 1);
        long activeId = insertEmployee("PGHR1001", selfUser, "PGHR在职本人", DEPT_CHILD,
                POST_PRIMARY, today.minusDays(10), 1);
        long childId = insertEmployee("PGHR1002", null, "PGHR子部", DEPT_CHILD,
                POST_PRIMARY, today.minusDays(5), 1);
        insertEmployee("PGHR1003", null, "PGHR孙部", DEPT_GRAND, POST_PRIMARY,
                today.minusDays(5), 1);
        insertEmployee("PGHR1004", otherUser, "PGHR其他部", DEPT_OTHER, POST_PRIMARY,
                today.minusDays(5), 1);
        insertEmployee("PGHR1005", null, "PGHR离职", DEPT_CHILD, POST_PRIMARY,
                today.minusDays(50), 0);
        long pendingId = insertEmployee("PGHR1006", null, "PGHR待入职", DEPT_ROOT,
                POST_PRIMARY, today.plusDays(30), 1);

        // 合同日期边界：昨天到期 / 今天到期 / 今天+30 / 今天+31。
        insertContract(activeId, 1, today.minusDays(365), today.minusDays(1));
        insertContract(childId, 1, today.minusDays(365), today);
        insertContract(pendingId, 1, today.minusDays(365), today.plusDays(30));
        long otherEmployee = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = 'PGHR1004'", Long.class);
        insertContract(otherEmployee, 1, today.minusDays(365), today.plusDays(31));

        // 合同列表：关键字大小写不敏感、按到期日升序（NULL 归后）与派生状态 5（30 天内到期）。
        mockMvc.perform(get("/admin/hr/contract/1/50").header("token", adminToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1001"))
                .andExpect(jsonPath("$.data.records[1].employeeNo").value("PGHR1002"))
                .andExpect(jsonPath("$.data.records[2].employeeNo").value("PGHR1006"))
                .andExpect(jsonPath("$.data.records[3].employeeNo").value("PGHR1004"));
        mockMvc.perform(get("/admin/hr/contract/1/50").header("token", adminToken)
                        .param("keyword", "pghr").param("status", "5"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].employeeNo",
                        hasItems("PGHR1002", "PGHR1006")));

        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(6));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("keyword", "PGHR待入职").param("status", "2"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].pendingOnboard").value(true))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1006"));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("keyword", "PGHR待入职").param("status", "1"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("status", "0").param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1005"));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("contractExpiring", "true").param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].employeeNo", hasItems("PGHR1002", "PGHR1006")));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("contractExpired", "true").param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1001"));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("deptId", String.valueOf(DEPT_CHILD)).param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.records[*].employeeNo",
                        hasItems("PGHR1001", "PGHR1002", "PGHR1003", "PGHR1005")));
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", adminToken)
                        .param("deptId", "999999999").param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(0));

        // 分页排序：id 倒序，1/2 与 2/2 并集不重不漏。
        MvcResult page1 = mockMvc.perform(get("/admin/hr/employee/1/2").header("token", adminToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.total").value(6))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1006"))
                .andReturn();
        List<Integer> ids = new java.util.ArrayList<>(JsonPath.read(
                page1.getResponse().getContentAsString(), "$.data.records[*].id"));
        MvcResult page2 = mockMvc.perform(get("/admin/hr/employee/2/2").header("token", adminToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andReturn();
        ids.addAll(JsonPath.read(page2.getResponse().getContentAsString(), "$.data.records[*].id"));
        assertEquals(4, ids.size());
        assertTrue(ids.get(0) > ids.get(1));

        // 统计卡：在职 4、待入职 1、30 天内到期 2、已到期 1。
        mockMvc.perform(get("/admin/hr/employee/stats").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.onboard").value(4))
                .andExpect(jsonPath("$.data.pendingOnboard").value(1))
                .andExpect(jsonPath("$.data.contractExpiring").value(2))
                .andExpect(jsonPath("$.data.contractExpired").value(1));

        // 数据范围：本部门及以下、仅本人、本部门（无部门时 0 行），列表与详情同口径。
        long subtreeUser = insertUser(40123L, "pghr_scope_sub", "PGHR子部范围", DEPT_CHILD, 1);
        insertRole(ROLE_SCOPE_SUBTREE, "pghr_subtree", 4);
        grantMenu(ROLE_SCOPE_SUBTREE, "path", "/business/hr/employee");
        assignRole(subtreeUser, ROLE_SCOPE_SUBTREE);
        insertRole(ROLE_SCOPE_SELF, "pghr_self", 5);
        grantMenu(ROLE_SCOPE_SELF, "path", "/business/hr/employee");
        assignRole(selfUser, ROLE_SCOPE_SELF);

        String subtreeToken = authTokens.token(subtreeUser, "pghr_scope_sub");
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", subtreeToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.records[*].employeeNo",
                        hasItems("PGHR1001", "PGHR1002", "PGHR1003", "PGHR1005")));
        mockMvc.perform(get("/admin/hr/employee/get/"
                        + jdbcTemplate.queryForObject("SELECT id FROM hr_employee WHERE employee_no = 'PGHR1004'",
                        Long.class)).header("token", subtreeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));
        mockMvc.perform(get("/admin/hr/employee/get/" + childId).header("token", subtreeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.employeeNo").value("PGHR1002"));

        // 仅本人：按 hr_employee.user_id 命中自己绑定的一条，其余详情按不存在拒绝。
        String selfToken = authTokens.token(selfUser, "pghr_self");
        mockMvc.perform(get("/admin/hr/employee/1/50").header("token", selfToken)
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("PGHR1001"));
        mockMvc.perform(get("/admin/hr/employee/get/" + childId).header("token", selfToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("员工档案不存在"));

        // 本部门档但本人无部门：空集 0 行，不是全部。
        long nodept = insertUser(40125L, "pghr_scope_nodept", "PGHR无部门", null, 1);
        insertRole(ROLE_SCOPE_DEPT, "pghr_dept", 3);
        grantMenu(ROLE_SCOPE_DEPT, "path", "/business/hr/employee");
        assignRole(nodept, ROLE_SCOPE_DEPT);
        mockMvc.perform(get("/admin/hr/employee/1/50")
                        .header("token", authTokens.token(nodept, "pghr_scope_nodept"))
                        .param("keyword", "pghr"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        // 单据范围：子树操作员能读本范围员工的调岗单，范围外按不存在拒绝。
        long insideTransfer = createTransfer(activeId, DEPT_ROOT, POST_NEXT,
                today.plusDays(4), "PGHR范围内");
        long outsideEmployee = jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = 'PGHR1004'", Long.class);
        long outsideTransfer = createTransfer(outsideEmployee, DEPT_ROOT, POST_NEXT,
                today.plusDays(4), "PGHR范围外");
        mockMvc.perform(get("/admin/hr/transfer/get/" + insideTransfer).header("token", subtreeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value((int) insideTransfer));
        mockMvc.perform(get("/admin/hr/transfer/get/" + outsideTransfer).header("token", subtreeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调岗单不存在"));
        mockMvc.perform(get("/admin/hr/transfer/by-employee/" + outsideEmployee)
                        .header("token", subtreeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void employeeSaveGeneratesNextNoFromLongestAndEnforcesUniquesOnPostgres() throws Exception {
        // 先放两条历史工号：EMP9999 与 EMP10000 —— 按位数降序应取 EMP10000，下一个是 EMP10001。
        insertEmployee("EMP9999", null, "PGHR历史一", DEPT_ROOT, POST_PRIMARY,
                today.minusDays(100), 1);
        insertEmployee("EMP10000", null, "PGHR历史二", DEPT_ROOT, POST_PRIMARY,
                today.minusDays(100), 1);
        long generated = saveEmployee("PGHR新员工", "13800040131", null,
                DEPT_CHILD, POST_PRIMARY, today, null);
        assertEquals("EMP10001", jdbcTemplate.queryForObject(
                "SELECT employee_no FROM hr_employee WHERE id = ?", String.class, generated));

        // 身份证唯一在 PG 上按命名 201 拒绝，不泄漏底层异常。
        saveEmployee("PGHR身份证一", "13800040132", null, DEPT_CHILD, POST_PRIMARY, today,
                "110101199003071234");
        mockMvc.perform(saveEmployeeRequest("PGHR身份证二", "13800040133", null,
                        DEPT_CHILD, POST_PRIMARY, today, "110101199003071234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("身份证号已存在"));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee WHERE name = 'PGHR身份证二'"));

        // 绑定账号唯一：已被占用的账号再绑 201「该账号已绑定其他员工档案」。
        long boundUser = insertUser(40132L, "pghr_bound", "PGHR已绑账号", DEPT_CHILD, 1);
        saveEmployee("PGHR绑定一", "13800040134", boundUser, DEPT_CHILD, POST_PRIMARY, today, null);
        mockMvc.perform(saveEmployeeRequest("PGHR绑定二", "13800040135", boundUser,
                        DEPT_CHILD, POST_PRIMARY, today, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该账号已绑定其他员工档案"));

        // 删除录入错误档案后工号不回收（含软删行）；新工号继续递增。
        mockMvc.perform(delete("/admin/hr/employee/remove/" + generated).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee WHERE id = " + generated
                + " AND is_deleted = 1"));
        long removable = saveEmployee("PGHR待删工号", "13800040136", null,
                DEPT_CHILD, POST_PRIMARY, today, null);
        assertEquals("EMP10004", jdbcTemplate.queryForObject(
                "SELECT employee_no FROM hr_employee WHERE id = ?", String.class, removable));
        mockMvc.perform(delete("/admin/hr/employee/remove/" + removable).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long next = saveEmployee("PGHR新员工二", "13800040139", null,
                DEPT_CHILD, POST_PRIMARY, today, null);
        assertEquals("EMP10005", jdbcTemplate.queryForObject(
                "SELECT employee_no FROM hr_employee WHERE id = ?", String.class, next));

        // 停用岗位校验（字段/状态边界）与必填校验。
        mockMvc.perform(saveEmployeeRequest("PGHR停用岗", "13800040137", null,
                        DEPT_CHILD, POST_DISABLED, today, null))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("主岗位已停用"));
        mockMvc.perform(saveEmployeeRequest("PGHR坏生日", "13800040138", null,
                        DEPT_CHILD, POST_PRIMARY, today, null, null, today.plusDays(1)))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("生日不能晚于今天"));
    }

    @Test
    void concurrentDuplicateIdCardUpdateReturnsNamedRejectionOnPostgres() throws Exception {
        long first = saveEmployee("PGHR并发身份证一", "13800040141", null,
                DEPT_CHILD, POST_PRIMARY, today, null);
        long second = saveEmployee("PGHR并发身份证二", "13800040142", null,
                DEPT_CHILD, POST_PRIMARY, today, null);
        long[] ids = {first, second};
        String[] names = {"PGHR并发身份证一", "PGHR并发身份证二"};
        String[] phones = {"13800040141", "13800040142"};
        String[] bodies = new String[2];
        List<Runnable> actions = new java.util.ArrayList<>();
        for (int slot = 0; slot < 2; slot++) {
            int index = slot;
            actions.add(() -> {
                try {
                    bodies[index] = mockMvc.perform(put("/admin/hr/employee/update")
                                    .header("token", adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"id\":" + ids[index] + ",\"name\":\"" + names[index]
                                            + "\",\"phone\":\"" + phones[index] + "\",\"hireDate\":\""
                                            + today + "\",\"deptId\":" + DEPT_CHILD
                                            + ",\"postId\":" + POST_PRIMARY
                                            + ",\"idCard\":\"110101199003079999\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        for (Throwable error : errors) {
            assertNull(error, () -> "并发改档不得泄漏底层异常: " + error);
        }
        int accepted = 0;
        int rejected = 0;
        for (String body : bodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                accepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("身份证号已存在", JsonPath.read(body, "$.message"), body);
                rejected++;
            }
        }
        assertEquals(1, accepted, "唯一索引只允许一条改档成功");
        assertEquals(1, rejected, "冲突方必须得到命名 201 而不是 PG 事务中止异常");
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee WHERE id_card = '110101199003079999' "
                + "AND is_deleted = 0"));
    }

    @Test
    void sameIdempotencyKeyAcrossDocumentsIsRejectedAfterPgUniqueConflictRollback()
            throws Exception {
        long firstEmployee = saveEmployee("PGHR同键甲", "13800040151", null,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(10), null);
        long secondEmployee = saveEmployee("PGHR同键乙", "13800040152", null,
                DEPT_CHILD, POST_PRIMARY, today.minusDays(10), null);
        long firstTransfer = createTransfer(firstEmployee, DEPT_ROOT, POST_NEXT,
                today.plusDays(5), "PGHR同键甲");
        long secondTransfer = createTransfer(secondEmployee, DEPT_ROOT, POST_NEXT,
                today.plusDays(6), "PGHR同键乙");

        submitTransfer(firstTransfer, "pghr-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        // 第二张单沿用同一提交标识：PG 唯一索引冲突事务已整笔回滚，翻译成命名 201 且单据留草稿。
        submitTransfer(secondTransfer, "pghr-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("提交标识已被使用"));
        assertEquals(0, statusOfTransfer(secondTransfer));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id IN (" + firstTransfer + ", " + secondTransfer + ")"));

        // 冲突回滚后连接仍健康：换提交标识可正常提交第二张单。
        submitTransfer(secondTransfer, "pghr-shared-key-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id IN (" + firstTransfer + ", " + secondTransfer + ")"));
    }

    // ------------------------------------------------------------------
    // 夹具与请求
    // ------------------------------------------------------------------

    private void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM hr_employee_change WHERE employee_id IN "
                + "(SELECT id FROM hr_employee WHERE employee_no LIKE 'PGHR%' OR employee_no LIKE 'EMP%')");
        jdbcTemplate.update("DELETE FROM hr_employee_contract WHERE employee_id IN "
                + "(SELECT id FROM hr_employee WHERE employee_no LIKE 'PGHR%' OR employee_no LIKE 'EMP%')");
        jdbcTemplate.update("DELETE FROM hr_transfer WHERE employee_id IN "
                + "(SELECT id FROM hr_employee WHERE employee_no LIKE 'PGHR%' OR employee_no LIKE 'EMP%')");
        jdbcTemplate.update("DELETE FROM hr_resign WHERE employee_id IN "
                + "(SELECT id FROM hr_employee WHERE employee_no LIKE 'PGHR%' OR employee_no LIKE 'EMP%')");
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'PGHR%' "
                + "OR employee_no LIKE 'EMP%'");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'pghr_%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 'pghr_%') "
                + "OR role_id BETWEEN 4010 AND 4019");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 4010 AND 4019");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 4010 AND 4019");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 4010 AND 4019");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'pghr_%' AND id <> 1");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 'pghr_%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'PGHR%'");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer', 'hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type IN "
                + "('hr.transfer', 'hr.resign')");
    }

    private long insertDept(long id, long parentId, String ancestors, String name, Long leader) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, leader_user_id, "
                        + "sort_value, status, is_deleted) VALUES (?, ?, ?, ?, ?, 0, 1, 0)",
                id, parentId, ancestors, name, leader);
        return id;
    }

    private void insertPost(long id, String code, String name, int status) {
        jdbcTemplate.update("INSERT INTO sys_post (id, post_code, name, sort_value, status, is_deleted) "
                + "VALUES (?, ?, ?, 0, ?, 0)", id, code, name, status);
    }

    private long insertUser(long id, String username, String name, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, "
                        + "status, token_version, is_deleted) VALUES (?, ?, '', ?, '13800040100', ?, ?, 0, 0)",
                id, username, name, deptId, status);
        return id;
    }

    private long insertEmployee(String employeeNo, Long userId, String name, long deptId,
                                long postId, LocalDate hireDate, int status) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, "
                        + "dept_id, post_id, hire_date, status, is_deleted) "
                        + "VALUES (?, ?, ?, '13800040101', 0, ?, ?, ?, ?, 0)",
                employeeNo, userId, name, deptId, postId, hireDate, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0",
                Long.class, employeeNo);
    }

    private void insertContract(long employeeId, int status, LocalDate start, LocalDate end) {
        jdbcTemplate.update("INSERT INTO hr_employee_contract (employee_id, contract_type, "
                        + "start_date, end_date, signed_date, status, is_deleted) "
                        + "VALUES (?, 1, ?, ?, ?, ?, 0)",
                employeeId, start, end, start, status);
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

    private long saveEmployee(String name, String phone, Long userId, long deptId, long postId,
                              LocalDate hireDate, String idCard) throws Exception {
        MvcResult result = mockMvc.perform(saveEmployeeRequest(name, phone, userId, deptId, postId,
                        hireDate, idCard))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存员工 " + name);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE name = ? AND phone = ? AND is_deleted = 0 "
                        + "ORDER BY id DESC LIMIT 1", Long.class, name, phone);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            saveEmployeeRequest(String name, String phone, Long userId, long deptId, long postId,
                                LocalDate hireDate, String idCard) {
        return saveEmployeeRequest(name, phone, userId, deptId, postId, hireDate, idCard, null, null);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            saveEmployeeRequest(String name, String phone, Long userId, long deptId, long postId,
                                LocalDate hireDate, String idCard, Long leaderId, LocalDate birthday) {
        StringBuilder body = new StringBuilder("{\"name\":\"").append(name)
                .append("\",\"phone\":\"").append(phone).append("\",")
                .append("\"hireDate\":\"").append(hireDate).append("\",")
                .append("\"deptId\":").append(deptId).append(",\"postId\":").append(postId);
        if (userId != null) {
            body.append(",\"userId\":").append(userId);
        }
        if (idCard != null) {
            body.append(",\"idCard\":\"").append(idCard).append("\"");
        }
        if (leaderId != null) {
            body.append(",\"leaderId\":").append(leaderId);
        }
        if (birthday != null) {
            body.append(",\"birthday\":\"").append(birthday).append("\"");
        }
        body.append('}');
        return post("/admin/hr/employee/save").header("token", adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString());
    }

    private long createTransfer(long employeeId, long newDeptId, long newPostId,
                                LocalDate effectiveDate, String reason) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/hr/transfer/save").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + newDeptId
                                + ",\"newPostId\":" + newPostId + ",\"effectiveDate\":\""
                                + effectiveDate + "\",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存调岗单");
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private ResultActions submitTransfer(long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/hr/transfer/" + id + "/submit").header("token", adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private long createResign(long employeeId, LocalDate leaveDate, String reasonCode,
                              String handoverNote) throws Exception {
        StringBuilder body = new StringBuilder("{\"employeeId\":").append(employeeId)
                .append(",\"leaveDate\":\"").append(leaveDate).append("\",")
                .append("\"reasonCode\":").append(reasonCode == null ? "null" : "\"" + reasonCode + "\"")
                .append(",\"handoverNote\":\"").append(handoverNote).append("\"}");
        MvcResult result = mockMvc.perform(post("/admin/hr/resign/save").header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存离职单");
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private ResultActions submitResign(long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/hr/resign/" + id + "/submit").header("token", adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private int statusOfTransfer(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id);
        return status == null ? -99 : status;
    }

    private int statusOfResign(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, id);
        return status == null ? -99 : status;
    }

    private int count(String sql) {
        return PostgresTestFixtures.count(jdbcTemplate, sql);
    }
}
