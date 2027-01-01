package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.approval.ExpenseClaimApprovalCallback;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresConcurrencySupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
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
 * 报销域（报销单、审批回写、付款状态、台账与统计）在真实 PostgreSQL 上的 HTTP 合同与真实审批流程回归
 * （#639 T04 / #644）。
 *
 * <p>覆盖：服务端金额重算与 DECIMAL→numeric 精度、日期与金额边界、我的报销单/台账分页与 MySQL 兼容的
 * NULL 排序、月度×费用类型分组（{@code substring(cast(date as char(10)),1,7)} 实跑）、汇总卡跨年口径、
 * 五档数据范围与付款状态流转、撤回重提、重复回写幂等、审批失败回滚及并发提交/付款/撤销一致性。
 */
@PostgresDbIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresExpenseFlowDbIntegration {

    private static final long DEPT_ROOT = 4210L;
    private static final long DEPT_CHILD = 4211L;
    private static final long DEPT_GRAND = 4212L;
    private static final long DEPT_OTHER = 4213L;
    private static final long APPROVER = 42110L;
    private static final long APPLICANT = 42101L;
    private static final long OTHER_APPLICANT = 42102L;
    private static final long FINANCE = 42103L;
    private static final long PAGE_ONLY = 42104L;
    private static final long EMPTY_SCOPE = 42105L;

    private static final long ROLE_FINANCE = 4210L;
    private static final long ROLE_PAGE_ONLY = 4211L;
    private static final long ROLE_EMPTY_SCOPE = 4212L;

    private static final String TEMPLATE_NAME = "PGEXP报销审批";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_expense_flow_it");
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
    private ExpenseClaimApprovalCallback expenseCallback;

    private String adminToken;
    private final LocalDate today = LocalDate.now();
    private final LocalDate pastDay = LocalDate.now().minusDays(20);

    @BeforeAll
    void publishTemplate() throws Exception {
        adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        PostgresBusinessFixtures.publishBusinessTemplate(mockMvc, jdbcTemplate, adminToken,
                TEMPLATE_NAME, "expense.claim", "processes/expense-claim.bpmn20.xml");
    }

    @BeforeEach
    void seedFixtures() {
        PostgresBusinessFixtures.clearApprovalRuntime(jdbcTemplate, runtimeService, historyService);
        cleanFixtures();
        insertUser(APPROVER, "pgexp_approver", "PGEXP审批人", DEPT_ROOT, 1);
        insertDept(DEPT_ROOT, 0, ",0," + DEPT_ROOT + ",", "PGEXP总部", APPROVER);
        insertDept(DEPT_CHILD, DEPT_ROOT, ",0," + DEPT_ROOT + "," + DEPT_CHILD + ",", "PGEXP研发部", APPROVER);
        insertDept(DEPT_GRAND, DEPT_CHILD,
                ",0," + DEPT_ROOT + "," + DEPT_CHILD + "," + DEPT_GRAND + ",", "PGEXP前端组", null);
        insertDept(DEPT_OTHER, 0, ",0," + DEPT_OTHER + ",", "PGEXP销售部", APPROVER);
        insertUser(APPLICANT, "pgexp_applicant", "PGEXP申请人", DEPT_CHILD, 1);
        insertUser(OTHER_APPLICANT, "pgexp_other", "PGEXP他人", DEPT_OTHER, 1);
        insertUser(FINANCE, "pgexp_finance", "PGEXP财务", DEPT_OTHER, 1);
        insertUser(PAGE_ONLY, "pgexp_pageonly", "PGEXP仅页面", DEPT_CHILD, 1);
        insertUser(EMPTY_SCOPE, "pgexp_empty", "PGEXP空范围", null, 1);
        insertRole(ROLE_FINANCE, "pgexp_finance", 2);
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_FINANCE, DEPT_CHILD);
        grantMenu(ROLE_FINANCE, "path", "/business/expense/ledger");
        grantMenu(ROLE_FINANCE, "path", "/business/expense/stat");
        grantMenu(ROLE_FINANCE, "perms", "expense:claim:pay");
        assignRole(FINANCE, ROLE_FINANCE);
        insertRole(ROLE_PAGE_ONLY, "pgexp_pageonly", 2);
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_PAGE_ONLY, DEPT_CHILD);
        grantMenu(ROLE_PAGE_ONLY, "path", "/business/expense/ledger");
        assignRole(PAGE_ONLY, ROLE_PAGE_ONLY);
        insertRole(ROLE_EMPTY_SCOPE, "pgexp_empty", 3);
        grantMenu(ROLE_EMPTY_SCOPE, "path", "/business/expense/ledger");
        grantMenu(ROLE_EMPTY_SCOPE, "path", "/business/expense/stat");
        assignRole(EMPTY_SCOPE, ROLE_EMPTY_SCOPE);
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
    }

    @AfterEach
    void cleanUp() {
        cleanFixtures();
    }

    // ------------------------------------------------------------------
    // 我的报销单：服务端重算、分页排序（NULL 归后）与金额精度
    // ------------------------------------------------------------------

    @Test
    void expenseMyListOrderNullSubmitTimeLastAndDecimalPrecisionOnPostgres() throws Exception {
        String applicantToken = tokenOf(APPLICANT);

        MvcResult draftSaved = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP小数",
                                "[{\"expenseDate\":\"" + pastDay + "\",\"expenseType\":\"1\","
                                        + "\"amount\":0.10,\"description\":\"小额甲\"},"
                                        + "{\"expenseDate\":\"" + pastDay + "\",\"expenseType\":\"2\","
                                        + "\"amount\":0.20,\"description\":\"小额乙\"}]",
                                "[{\"invoiceNo\":\"INV-P1\",\"invoiceCode\":\"CODE-P1\","
                                        + "\"amount\":0.30,\"remark\":\"首张\"}]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].expenseTypeLabel").value("交通"))
                .andExpect(jsonPath("$.data.items[1].expenseTypeLabel").value("餐饮"))
                .andExpect(jsonPath("$.data.invoices[0].invoiceNo").value("INV-P1"))
                .andReturn();
        long draftId = longValue(draftSaved, "$.data.id");
        long invoiceId = longValue(draftSaved, "$.data.invoices[0].id");
        assertDecimal("0.30", JsonPath.read(draftSaved.getResponse().getContentAsString(),
                "$.data.totalAmount"));
        assertDecimal("0.30", JsonPath.read(draftSaved.getResponse().getContentAsString(),
                "$.data.invoiceTotal"));
        assertDecimal("0.30", jdbcTemplate.queryForObject(
                "SELECT total_amount FROM expense_claim WHERE id = ?", BigDecimal.class, draftId));
        assertDecimal("0.10", jdbcTemplate.queryForObject(
                "SELECT amount FROM expense_claim_item WHERE claim_id = ? ORDER BY sort_no LIMIT 1",
                BigDecimal.class, draftId));
        assertDecimal("0.20", jdbcTemplate.queryForObject(
                "SELECT amount FROM expense_claim_item WHERE claim_id = ? ORDER BY sort_no DESC LIMIT 1",
                BigDecimal.class, draftId));

        // 大额两位小数：120.50 + 300.00 = 420.50，精度不丢。
        long oldId = createClaim("PGEXP旧", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":120.50},"
                + "{\"expenseDate\":\"" + pastDay + "\",\"expenseType\":\"3\",\"amount\":300.00}]", "[]");
        long newId = createClaim("PGEXP新", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"4\",\"amount\":0.01},"
                + "{\"expenseDate\":\"" + pastDay + "\",\"expenseType\":\"5\",\"amount\":0.02}]", "[]");
        assertDecimal("420.50", JsonPath.read(mockMvc.perform(
                        get("/admin/expense/my/" + oldId).header("token", applicantToken))
                .andReturn().getResponse().getContentAsString(), "$.data.totalAmount"));
        assertDecimal("0.03", JsonPath.read(mockMvc.perform(
                        get("/admin/expense/my/" + newId).header("token", applicantToken))
                .andReturn().getResponse().getContentAsString(), "$.data.totalAmount"));

        // 提交时间不同（均为审批中）与草稿（submit_time NULL）：MySQL 口径 NULL 排最后。
        jdbcTemplate.update("UPDATE expense_claim SET status = 1, submit_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 8, 0)), oldId);
        jdbcTemplate.update("UPDATE expense_claim SET status = 1, submit_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 8, 0)), newId);
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", applicantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records[0].id").value((int) newId))
                .andExpect(jsonPath("$.data.records[1].id").value((int) oldId))
                .andExpect(jsonPath("$.data.records[2].id").value((int) draftId));
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", applicantToken)
                        .param("status", "0"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) draftId));
        mockMvc.perform(get("/admin/expense/my/1/1").header("token", applicantToken))
                .andExpect(jsonPath("$.data.records[0].id").value((int) newId));
        mockMvc.perform(get("/admin/expense/my/2/1").header("token", applicantToken))
                .andExpect(jsonPath("$.data.records[0].id").value((int) oldId));
        mockMvc.perform(get("/admin/expense/my/3/1").header("token", applicantToken))
                .andExpect(jsonPath("$.data.records[0].id").value((int) draftId));
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", applicantToken)
                        .param("status", "99"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据状态不合法"));
        mockMvc.perform(get("/admin/expense/my/" + draftId).header("token", tokenOf(OTHER_APPLICANT)))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));

        // 改草稿：发票按 id 增量更新并支持显式清空可空列；明细全量替换重算合计。
        MvcResult updated = mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + draftId + ",\"reason\":\"PGEXP改\","
                                + "\"items\":[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"3\",\"amount\":10.01,\"invoiceRef\":0}],"
                                + "\"invoices\":[{\"id\":" + invoiceId
                                + ",\"invoiceNo\":\"INV-P1-NEW\",\"amount\":10.01}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.reason").value("PGEXP改"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].expenseTypeLabel").value("住宿"))
                .andExpect(jsonPath("$.data.invoices.length()").value(1))
                .andExpect(jsonPath("$.data.invoices[0].invoiceNo").value("INV-P1-NEW"))
                .andReturn();
        assertDecimal("10.01", JsonPath.read(updated.getResponse().getContentAsString(),
                "$.data.totalAmount"));
        assertEquals("INV-P1-NEW", jdbcTemplate.queryForObject(
                "SELECT invoice_no FROM expense_invoice WHERE id = ?", String.class, invoiceId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT invoice_code FROM expense_invoice WHERE id = ?", String.class, invoiceId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT remark FROM expense_invoice WHERE id = ?", String.class, invoiceId));
        assertEquals(1, count("SELECT COUNT(*) FROM expense_claim_item WHERE claim_id = " + draftId
                + " AND is_deleted = 0"));

        // 删除草稿：软删单头/明细/发票；他人不可删（同一 201「报销单不存在」）。
        mockMvc.perform(delete("/admin/expense/my/remove/" + draftId)
                        .header("token", tokenOf(OTHER_APPLICANT)))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(delete("/admin/expense/my/remove/" + draftId)
                        .header("token", applicantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, count("SELECT COUNT(*) FROM expense_claim WHERE id = " + draftId
                + " AND is_deleted = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM expense_claim_item WHERE claim_id = " + draftId
                + " AND is_deleted = 0"));
        assertEquals(0, count("SELECT COUNT(*) FROM expense_invoice WHERE claim_id = " + draftId
                + " AND is_deleted = 0"));
    }

    @Test
    void expenseDraftValidationDateBoundariesInvoiceRulesAndStatusLocksOnPostgres()
            throws Exception {
        String applicantToken = tokenOf(APPLICANT);

        // 日期边界：今天可保存，明天 201 拒绝。
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP今天", "[{\"expenseDate\":\"" + today
                                + "\",\"expenseType\":\"1\",\"amount\":1.00}]", "[]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP明天", "[{\"expenseDate\":\"" + today.plusDays(1)
                                + "\",\"expenseType\":\"1\",\"amount\":1.00}]", "[]")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用发生日期不能晚于今天"));

        // 金额边界：0、三位小数、超上限。
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP零", "[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"1\",\"amount\":0}]", "[]")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用金额必须大于 0"));
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP三位", "[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"1\",\"amount\":1.234}]", "[]")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用金额最多两位小数"));
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP超限", "[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"1\",\"amount\":1000000000000.00}]", "[]")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用金额超出上限"));

        // 未知费用类型不可用。
        mockMvc.perform(post("/admin/expense/my/save").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP未知类型", "[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"99\",\"amount\":1.00}]", "[]")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用类型不合法"));

        // 事由缺失：提交 201 留草稿。
        long noReason = createClaim(null, "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":10.00}]", "[]");
        submit(applicantToken, noReason, "pgexp-no-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销事由不能为空"));
        assertEquals(0, statusOf(noReason));

        // 发票既无文件又无发票号：提交 201 留草稿；补发票号后可提交。
        MvcResult invoiceMissing = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("PGEXP无发票号", "[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"1\",\"amount\":10.00,\"invoiceRef\":0}]",
                                "[{\"amount\":10.00,\"remark\":\"无号\"}]")))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long invoiceMissingId = longValue(invoiceMissing, "$.data.id");
        long invoiceId = longValue(invoiceMissing, "$.data.invoices[0].id");
        submit(applicantToken, invoiceMissingId, "pgexp-invoice-missing")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每张发票至少要上传文件或填写发票号"));
        assertEquals(0, statusOf(invoiceMissingId));

        // 提交成功后锁定：不可改、不可删、不可重提。
        long submittedId = createClaim("PGEXP提交", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":10.00}]", "[]");
        MvcResult submitted = submit(applicantToken, submittedId, "pgexp-lock-submit")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.deptId").value((int) DEPT_CHILD))
                .andReturn();
        long processId = ((Number) JsonPath.read(submitted.getResponse().getContentAsString(),
                "$.data.latestApproval.processId")).longValue();
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT submit_time FROM expense_claim WHERE id = ?", Timestamp.class, submittedId));
        submit(applicantToken, submittedId, "pgexp-lock-submit-2")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已在审批中"));
        mockMvc.perform(put("/admin/expense/my/update").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + submittedId + ",\"reason\":\"PGEXP改\","
                                + "\"items\":[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"1\",\"amount\":1.00}],\"invoices\":[]}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单当前状态不能修改"));
        mockMvc.perform(delete("/admin/expense/my/remove/" + submittedId)
                        .header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅草稿状态的报销单允许删除"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id = " + submittedId));
        assertTrue(processId > 0);
        assertTrue(invoiceId > 0);
    }

    // ------------------------------------------------------------------
    // 审批全流程：撤回重提、重复回写、失败回滚与并发
    // ------------------------------------------------------------------

    @Test
    void expenseApprovalFlowWithdrawResubmitDuplicateWritebackAndRollbackOnPostgres()
            throws Exception {
        String applicantToken = tokenOf(APPLICANT);
        String approverToken = tokenOf(APPROVER);

        // 完整流程：保存草稿 → 提交 → 真实审批通过 → 终态回写与审批历史。
        long claimId = createClaim("PGEXP通过", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":100.00,\"invoiceRef\":0}]",
                "[{\"invoiceNo\":\"INV-A1\",\"amount\":100.00}]");
        long processId = submitAndGetProcessId(applicantToken, claimId, "pgexp-approve-1");
        Map<String, Object> process = jdbcTemplate.queryForMap(
                "SELECT user_id, business_type, business_id, idempotency_key, status, form_values "
                        + "FROM oa_process WHERE id = ?", processId);
        assertEquals(APPLICANT, ((Number) process.get("user_id")).longValue());
        assertEquals("expense.claim", process.get("business_type"));
        assertEquals(claimId, ((Number) process.get("business_id")).longValue());
        assertEquals("pgexp-approve-1", process.get("idempotency_key"));
        assertTrue(String.valueOf(process.get("form_values")).contains("PGEXP研发部"));

        String taskId = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, processId);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, processId, taskId, 1);
        assertEquals(2, statusOf(claimId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT finish_time FROM expense_claim WHERE id = ?", Timestamp.class, claimId));
        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.latestApproval.status").value(2))
                .andExpect(jsonPath("$.data.approvalHistory.length()").value(1))
                .andExpect(jsonPath("$.data.totalAmount").value(100.0));

        // 同值重复回写 no-op；异值终态 201「报销单终态冲突」且不回滚已通过状态。
        expenseCallback.onTerminal(claimId, BusinessApprovalOutcome.APPROVED);
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> expenseCallback.onTerminal(claimId, BusinessApprovalOutcome.REJECTED));
        assertEquals(201, conflict.getCode());
        assertEquals("报销单终态冲突", conflict.getMessage());
        assertEquals(2, statusOf(claimId));
        submit(applicantToken, claimId, "pgexp-approved-resubmit")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已通过，不能重新提交"));

        // 撤回后可改单并重提同一单据：新审批、历史保留两条。
        long withdrawClaim = createClaim("PGEXP撤回", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"2\",\"amount\":20.00}]", "[]");
        long firstProcess = submitAndGetProcessId(applicantToken, withdrawClaim, "pgexp-wd-1");
        PostgresBusinessFixtures.withdraw(mockMvc, applicantToken, firstProcess)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(-2, statusOf(withdrawClaim));
        mockMvc.perform(put("/admin/expense/my/update").header("token", applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + withdrawClaim + ",\"reason\":\"PGEXP撤回改\","
                                + "\"items\":[{\"expenseDate\":\"" + pastDay
                                + "\",\"expenseType\":\"2\",\"amount\":35.50}],\"invoices\":[]}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalAmount").value(35.5));
        long secondProcess = submitAndGetProcessId(applicantToken, withdrawClaim, "pgexp-wd-2");
        assertNotEquals(firstProcess, secondProcess);
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id = " + withdrawClaim));
        String secondTask = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, secondProcess);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, secondProcess, secondTask, 1);
        assertEquals(2, statusOf(withdrawClaim));
        mockMvc.perform(get("/admin/expense/my/" + withdrawClaim).header("token", applicantToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.latestApproval.status").value(2))
                .andExpect(jsonPath("$.data.approvalHistory.length()").value(2))
                .andExpect(jsonPath("$.data.approvalHistory[0].status").value(2))
                .andExpect(jsonPath("$.data.approvalHistory[1].status").value(-2))
                .andExpect(jsonPath("$.data.totalAmount").value(35.5));

        // 审批回写失败（单据已不存在）：通过动作整体回滚，审批与任务保留原状，可恢复重试。
        long rollbackClaim = createClaim("PGEXP回滚", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":10.00}]", "[]");
        long rollbackProcess = submitAndGetProcessId(applicantToken, rollbackClaim, "pgexp-rollback-1");
        jdbcTemplate.update("UPDATE expense_claim SET is_deleted = 1 WHERE id = ?", rollbackClaim);
        String rollbackTask = PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, rollbackProcess);
        PostgresBusinessFixtures.approve(mockMvc, approverToken, rollbackProcess, rollbackTask, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, rollbackProcess));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM expense_claim WHERE id = ?", Integer.class, rollbackClaim));
        assertEquals(rollbackTask,
                PostgresBusinessFixtures.pendingTaskId(mockMvc, approverToken, rollbackProcess));
        jdbcTemplate.update("UPDATE expense_claim SET is_deleted = 0 WHERE id = ?", rollbackClaim);
        PostgresBusinessFixtures.approveOk(mockMvc, approverToken, rollbackProcess, rollbackTask, 1);
        assertEquals(2, statusOf(rollbackClaim));

        // 并发同值终态回调：行锁串行后都成功、终态一致；异值并发恰好一个冲突。
        long raceClaim = 0;
        long raceId = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP并发回调", "10.00", 1, 0,
                null, null, null);
        raceClaim = raceId;
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        long racingClaimId = raceClaim;
        List<Throwable> sameErrors = ConcurrencyContractSupport.runConcurrent(2,
                () -> transactions.executeWithoutResult(status ->
                        expenseCallback.onTerminal(racingClaimId, BusinessApprovalOutcome.APPROVED)));
        for (Throwable error : sameErrors) {
            assertNull(error, () -> "并发同值终态回调不得失败: " + error);
        }
        assertEquals(2, statusOf(raceClaim));

        long conflictClaim = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP并发冲突", "10.00", 1, 0,
                null, null, null);
        List<BusinessApprovalOutcome> outcomes = List.of(
                BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.REJECTED);
        List<Runnable> conflictActions = outcomes.stream()
                .map(outcome -> (Runnable) () -> transactions.executeWithoutResult(status ->
                        expenseCallback.onTerminal(conflictClaim, outcome)))
                .toList();
        List<Throwable> conflictErrors = ConcurrencyContractSupport.runConcurrent(conflictActions);
        int succeeded = 0;
        int conflicted = 0;
        for (Throwable error : conflictErrors) {
            if (error == null) {
                succeeded++;
            } else if (error instanceof BusinessException business
                    && business.getCode() == 201 && "报销单终态冲突".equals(business.getMessage())) {
                conflicted++;
            } else {
                throw new AssertionError("并发异值终态出现意外异常", error);
            }
        }
        assertEquals(1, succeeded);
        assertEquals(1, conflicted);
        assertTrue(statusOf(conflictClaim) == 2 || statusOf(conflictClaim) == -1);

        // 同一报销单并发提交（不同键）：单头行锁保证只有一个成功。
        String raceSubmitToken = applicantToken;
        long submitRace = createClaim("PGEXP并发提交", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":5.00}]", "[]");
        String[] submitBodies = new String[2];
        List<Runnable> submitActions = new ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            submitActions.add(() -> {
                try {
                    submitBodies[slot] = mockMvc.perform(post("/admin/expense/my/" + submitRace + "/submit")
                                    .header("token", raceSubmitToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"pgexp-submit-race-" + slot + "\"}"))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> submitErrors = ConcurrencyContractSupport.runConcurrent(submitActions);
        for (Throwable error : submitErrors) {
            assertNull(error, () -> "并发提交不得泄漏底层异常: " + error);
        }
        int submitAccepted = 0;
        int submitRejected = 0;
        for (String body : submitBodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                submitAccepted++;
            } else {
                assertEquals(201, code, body);
                Object message = JsonPath.read(body, "$.message");
                assertTrue(String.valueOf(message).contains("单据状态已变化"), body);
                submitRejected++;
            }
        }
        assertEquals(1, submitAccepted);
        assertEquals(1, submitRejected);
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id = " + submitRace));
    }

    // ------------------------------------------------------------------
    // 付款状态流转、权限与并发
    // ------------------------------------------------------------------

    @Test
    void expensePaymentStatusPermissionAndConcurrencyOnPostgres() throws Exception {
        String financeToken = tokenOf(FINANCE);
        long childApproved = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP子部已通过", "100.00",
                2, 0, Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 8, 0)), null);
        long childSubmitted = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP子部审批中", "50.00",
                1, 0, Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 8, 0)), null, null);
        long otherApproved = insertClaimRow(OTHER_APPLICANT, DEPT_OTHER, "PGEXP他人已通过", "200.00",
                2, 0, Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 8, 0)), null);

        // 范围外先于状态：子部财务不能付/撤他人部门的单。
        pay(financeToken, otherApproved)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(post("/admin/expense/ledger/" + otherApproved + "/unpay")
                        .header("token", financeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        assertEquals(0, payStatusOf(otherApproved));

        // 状态前置：审批中不能登记付款。
        pay(financeToken, childSubmitted)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以登记付款"));

        // 只有页面无按钮：205。
        pay(tokenOf(PAGE_ONLY), childApproved)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 范围内已通过：登记成功；重复登记幂等（不重复改付款时间/付款人）。
        pay(financeToken, childApproved)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1))
                .andExpect(jsonPath("$.data.paidBy").value((int) FINANCE));
        Timestamp firstPaidTime = jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", Timestamp.class, childApproved);
        assertNotNull(firstPaidTime);
        pay(financeToken, childApproved)
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));
        assertEquals(firstPaidTime, jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", Timestamp.class, childApproved));
        assertEquals(FINANCE, jdbcTemplate.queryForObject(
                "SELECT paid_by FROM expense_claim WHERE id = ?", Long.class, childApproved));

        // 撤销付款清空字段、不改审批状态；重复撤销 201。
        mockMvc.perform(post("/admin/expense/ledger/" + childApproved + "/unpay")
                        .header("token", financeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(0))
                .andExpect(jsonPath("$.data.status").value(2));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", Timestamp.class, childApproved));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT paid_by FROM expense_claim WHERE id = ?", Long.class, childApproved));
        mockMvc.perform(post("/admin/expense/ledger/" + childApproved + "/unpay")
                        .header("token", financeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已付款的报销单可以撤销付款"));
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", childSubmitted);
        mockMvc.perform(post("/admin/expense/ledger/" + childSubmitted + "/unpay")
                        .header("token", financeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以撤销付款"));
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 0 WHERE id = ?", childSubmitted);

        // 管理员不受限：他人部门的已通过单可付可撤。
        pay(adminToken, otherApproved)
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));
        mockMvc.perform(post("/admin/expense/ledger/" + otherApproved + "/unpay")
                        .header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(0));

        // 写路径首条查询必须是单头行 FOR UPDATE（PG 阻塞语句证明）。
        String lockBody = PostgresConcurrencySupport.runUnderRowLock(jdbcTemplate, transactionManager,
                "expense_claim", childApproved, "付款登记", () -> {
                    try {
                        return mockMvc.perform(post("/admin/expense/ledger/" + childApproved + "/pay")
                                        .header("token", financeToken))
                                .andReturn().getResponse().getContentAsString();
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure);
                    }
                });
        assertEquals(200, ((Number) JsonPath.read(lockBody, "$.code")).intValue());
        assertEquals(1, payStatusOf(childApproved));

        // 并发付款：幂等都成功，最终只记一次付款。
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 0, paid_time = NULL, paid_by = NULL "
                + "WHERE id = ?", childApproved);
        List<Throwable> payErrors = ConcurrencyContractSupport.runConcurrent(2, () -> {
            try {
                String body = pay(financeToken, childApproved).andReturn().getResponse().getContentAsString();
                assertEquals(200, ((Number) JsonPath.read(body, "$.code")).intValue(), body);
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
        for (Throwable error : payErrors) {
            assertNull(error, () -> "并发付款不得出现意外异常: " + error);
        }
        assertEquals(1, payStatusOf(childApproved));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", Timestamp.class, childApproved));

        // 并发撤销：一个成功、一个 201「只有已付款的报销单可以撤销付款」。
        int[] outcomes = new int[2];
        List<Runnable> unpayActions = new ArrayList<>();
        for (int slot = 0; slot < 2; slot++) {
            int index = slot;
            unpayActions.add(() -> {
                try {
                    String body = mockMvc.perform(post("/admin/expense/ledger/" + childApproved + "/unpay")
                                    .header("token", financeToken))
                            .andReturn().getResponse().getContentAsString();
                    int code = JsonPath.read(body, "$.code");
                    outcomes[index] = code;
                    if (code == 201) {
                        assertEquals("只有已付款的报销单可以撤销付款", JsonPath.read(body, "$.message"));
                    }
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }
        List<Throwable> unpayErrors = ConcurrencyContractSupport.runConcurrent(unpayActions);
        for (Throwable error : unpayErrors) {
            assertNull(error, () -> "并发撤销不得出现意外异常: " + error);
        }
        int unpayOk = 0;
        int unpayRejected = 0;
        for (int code : outcomes) {
            if (code == 200) {
                unpayOk++;
            } else if (code == 201) {
                unpayRejected++;
            }
        }
        assertEquals(1, unpayOk);
        assertEquals(1, unpayRejected);
        assertEquals(0, payStatusOf(childApproved));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", Timestamp.class, childApproved));
    }

    // ------------------------------------------------------------------
    // 台账分页排序、过滤与五档数据范围
    // ------------------------------------------------------------------

    @Test
    void expenseLedgerPaginationNullSubmitTimeLastFiltersAndScopeOnPostgres() throws Exception {
        String financeToken = tokenOf(FINANCE);
        long first = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账甲", "300.00", 2, 0,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 3, 8, 0)), null);
        insertItemRow(first, LocalDate.of(2026, 12, 5), "1", "100.00", "甲一");
        insertItemRow(first, LocalDate.of(2026, 12, 6), "3", "200.00", "甲二");
        long second = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账乙", "50.00", 2, 1,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 8, 0)), null);
        insertItemRow(second, LocalDate.of(2026, 12, 5), "2", "50.00", "乙");
        long otherDept = insertClaimRow(OTHER_APPLICANT, DEPT_OTHER, "PGEXP台账他人", "500.00",
                2, 0, Timestamp.valueOf(LocalDateTime.of(2026, 6, 3, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 4, 8, 0)), null);
        insertItemRow(otherDept, LocalDate.of(2026, 12, 5), "1", "500.00", "他人");
        long draft = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账草稿", "11.00", 0, 0,
                null, null, null);
        insertItemRow(draft, LocalDate.of(2026, 12, 5), "1", "11.00", "草稿");

        long submittedNew = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账审批新", "20.00", 1, 0,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 2, 9, 0)), null, null);
        long submittedOld = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账审批旧", "20.00", 1, 0,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 9, 0)), null, null);
        long submittedNull = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP台账审批空", "20.00", 1, 0,
                null, null, null);
        long rangeClaim = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP日期边界", "60.00", 2, 0,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 5, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 6, 8, 0)), null);
        insertItemRow(rangeClaim, LocalDate.of(2026, 12, 1), "1", "10.00", "区间前");
        insertItemRow(rangeClaim, LocalDate.of(2026, 12, 20), "1", "50.00", "区间后");
        long inRange = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP区间内", "70.00", 2, 0,
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 5, 8, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 6, 6, 8, 0)), null);
        insertItemRow(inRange, LocalDate.of(2026, 12, 12), "1", "70.00", "区间中");

        // 台账不展示草稿；status=0 被命名拒绝。
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[*].id",
                        org.hamcrest.Matchers.not(hasItems((int) draft))));
        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", adminToken)
                        .param("status", "0"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("台账不展示草稿，状态筛选不合法"));

        // 审批中且 submit_time 为 NULL：按 submit_time DESC, id DESC 且 NULL 归后（MySQL 口径）。
        MvcResult submittedPage = mockMvc.perform(get("/admin/expense/ledger/1/10")
                        .header("token", adminToken)
                        .param("status", "1").param("applicantId", String.valueOf(APPLICANT)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(3))
                .andExpect(jsonPath("$.data.records[0].id").value((int) submittedNew))
                .andExpect(jsonPath("$.data.records[1].id").value((int) submittedOld))
                .andExpect(jsonPath("$.data.records[2].id").value((int) submittedNull))
                .andReturn();
        assertTrue(submittedPage.getResponse().getContentAsString().contains("PGEXP台账审批空"));

        // 数据范围：子部财务只看授予部门（CHILD），范围外详情/记录都不可见。
        MvcResult financePage = mockMvc.perform(get("/admin/expense/ledger/1/100")
                        .header("token", financeToken).param("status", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> financeRows = JsonPath.read(
                financePage.getResponse().getContentAsString(), "$.data.records");
        Set<Integer> financeIds = new LinkedHashSet<>();
        for (Map<String, Object> row : financeRows) {
            financeIds.add(((Number) row.get("id")).intValue());
            assertEquals(DEPT_CHILD, ((Number) row.get("deptId")).longValue());
        }
        assertTrue(financeIds.contains((int) first));
        assertTrue(financeIds.contains((int) second));
        assertTrue(financeIds.contains((int) rangeClaim));
        assertTrue(financeIds.contains((int) inRange));
        assertFalseContains(financeIds, otherDept);
        assertFalseContains(financeIds, draft);
        mockMvc.perform(get("/admin/expense/ledger/get/" + otherDept).header("token", financeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(get("/admin/expense/ledger/get/" + draft).header("token", financeToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(get("/admin/expense/ledger/get/" + first).header("token", financeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value((int) first))
                .andExpect(jsonPath("$.data.totalAmount").value(300.0));

        // 部门下拉（台账/统计各自端点）：只读启用且未删的部门，按 sort_value、id 排序。
        mockMvc.perform(get("/admin/expense/ledger/depts").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id == 4211)].name",
                        org.hamcrest.Matchers.hasItem("PGEXP研发部")));
        mockMvc.perform(get("/admin/expense/stat/depts").header("token", financeToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id == 4211)].name",
                        org.hamcrest.Matchers.hasItem("PGEXP研发部")));

        // 空范围（无部门的本部门档）得零行，不是全部。
        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", tokenOf(EMPTY_SCOPE)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(0));

        // 过滤：付款状态、部门、申请人、费用类型（EXISTS）与同一明细日期闭区间。
        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", financeToken)
                        .param("status", "2").param("payStatus", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) second));
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", financeToken)
                        .param("status", "2").param("deptId", String.valueOf(DEPT_CHILD)))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", financeToken)
                        .param("status", "2").param("applicantId", String.valueOf(APPLICANT)))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", financeToken)
                        .param("status", "2").param("expenseType", "3"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) first));
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", financeToken)
                        .param("status", "2")
                        .param("beginDate", "2026-12-12").param("endDate", "2026-12-12"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value((int) inRange));
        mockMvc.perform(get("/admin/expense/ledger/1/100").header("token", financeToken)
                        .param("status", "2")
                        .param("beginDate", "2026-12-05").param("endDate", "2026-12-06"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[*].id", hasItems((int) first, (int) second)));
        // 跨两条明细分别命中起止（12-01 与 12-20）的单据不得被 EXISTS 误选。
        MvcResult rangePage = mockMvc.perform(get("/admin/expense/ledger/1/100")
                        .header("token", financeToken).param("status", "2")
                        .param("beginDate", "2026-12-10").param("endDate", "2026-12-15"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Map<String, Object>> rangeRows = JsonPath.read(
                rangePage.getResponse().getContentAsString(), "$.data.records");
        assertTrue(rangeRows.stream().noneMatch(row -> ((Number) row.get("id")).longValue() == rangeClaim));

        // 分页并集不重不漏，排序 submit_time desc, id desc。
        Set<Integer> paged = new LinkedHashSet<>();
        for (int pageNo = 1; pageNo <= 8; pageNo++) {
            MvcResult page = mockMvc.perform(get("/admin/expense/ledger/" + pageNo + "/2")
                            .header("token", financeToken).param("status", "2"))
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            List<Map<String, Object>> rows = JsonPath.read(
                    page.getResponse().getContentAsString(), "$.data.records");
            for (Map<String, Object> row : rows) {
                assertTrue(paged.add(((Number) row.get("id")).intValue()), "台账分页出现重复行");
            }
        }
        assertEquals(4, paged.size(), "子部财务的已通过台账应恰好包含四张单据");
    }

    // ------------------------------------------------------------------
    // 统计：汇总卡跨年口径与月度×类型 GROUP BY
    // ------------------------------------------------------------------

    @Test
    void expenseStatSummaryAndMonthlyByTypeOnPostgres() throws Exception {
        String financeToken = tokenOf(FINANCE);
        YearMonth sampleMonth = YearMonth.from(LocalDate.now().minusMonths(2));
        LocalDate day5 = sampleMonth.atDay(5);
        LocalDate day6 = sampleMonth.atDay(6);
        LocalDate day7 = sampleMonth.atDay(7);
        LocalDate oldFinish = LocalDate.now().minusYears(2).withMonth(6).withDayOfMonth(1);
        Timestamp todayStamp = Timestamp.valueOf(LocalDate.now().atTime(12, 0));

        // A：子部已通过未付 300（明细 100 + 200，均在 sampleMonth）。
        long claimA = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP统计A", "300.00", 2, 0,
                todayStamp, todayStamp, null);
        insertItemRow(claimA, day5, "1", "100.00", "A-交通");
        insertItemRow(claimA, day6, "3", "200.00", "A-住宿");
        // B：子部已通过已付 12.34（只有一条 type1，金额小数求和）。
        long claimB = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP统计B", "12.34", 2, 1,
                todayStamp, todayStamp, null);
        insertItemRow(claimB, day5, "1", "12.34", "B-交通");
        // C：子部往年已通过未付 40（仅计入「已通过待付款」，不计入本年/本月）。
        long claimC = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP统计C", "40.00", 2, 0,
                Timestamp.valueOf(oldFinish.atTime(10, 0)), Timestamp.valueOf(oldFinish.atTime(11, 0)), null);
        insertItemRow(claimC, oldFinish, "1", "40.00", "C-往年");
        // D：他人部门已通过未付 500（仅管理员/全量范围可见）。
        long claimD = insertClaimRow(OTHER_APPLICANT, DEPT_OTHER, "PGEXP统计D", "500.00", 2, 0,
                todayStamp, todayStamp, null);
        insertItemRow(claimD, day5, "1", "500.00", "D-交通");
        // E：已拒绝 999、F：草稿 111，均不计入统计。
        long claimE = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP统计E", "999.00", -1, 0,
                todayStamp, null, null);
        insertItemRow(claimE, day5, "1", "999.00", "E");
        long claimF = insertClaimRow(APPLICANT, DEPT_CHILD, "PGEXP统计F", "111.00", 0, 0,
                null, null, null);
        insertItemRow(claimF, day5, "1", "111.00", "F");

        // 汇总卡：子部财务（CHILD）：本月/本年 312.34，已通过待付款 340.00（含往年未付 40）。
        mockMvc.perform(get("/admin/expense/stat/summary").header("token", financeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(312.34))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(312.34))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(340.0));
        // 管理员（全量）：本月/本年 812.34，待付款 840.00。
        mockMvc.perform(get("/admin/expense/stat/summary").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(812.34))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(812.34))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(840.0));
        // 部门筛选作用到全部三张卡：财务筛 OTHER 越出范围得全 0；管理员筛 OTHER 得 D。
        mockMvc.perform(get("/admin/expense/stat/summary").header("token", financeToken)
                        .param("deptId", String.valueOf(DEPT_OTHER)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(0))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(0))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(0));
        mockMvc.perform(get("/admin/expense/stat/summary").header("token", adminToken)
                        .param("deptId", String.valueOf(DEPT_OTHER)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(500.0))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(500.0))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(500.0));

        // 月度×费用类型：PG 上 substring(cast(date as char(10)),1,7) 分组与 numeric 求和正确。
        String monthStart = sampleMonth.atDay(1).toString();
        String monthEnd = sampleMonth.atEndOfMonth().toString();
        MvcResult financeMonthly = mockMvc.perform(get("/admin/expense/stat/monthly")
                        .header("token", financeToken)
                        .param("beginDate", monthStart).param("endDate", monthEnd))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].expenseMonth").value(sampleMonth.toString()))
                .andExpect(jsonPath("$.data[0].expenseTypeLabel").value("交通"))
                .andExpect(jsonPath("$.data[1].expenseTypeLabel").value("住宿"))
                .andReturn();
        List<Map<String, Object>> financeRows = JsonPath.read(
                financeMonthly.getResponse().getContentAsString(), "$.data");
        assertDecimal("112.34", financeRows.get(0).get("amount"));
        assertEquals(2, ((Number) financeRows.get(0).get("itemCount")).intValue());
        assertDecimal("200.00", financeRows.get(1).get("amount"));
        assertEquals(1, ((Number) financeRows.get(1).get("itemCount")).intValue());

        MvcResult adminMonthly = mockMvc.perform(get("/admin/expense/stat/monthly")
                        .header("token", adminToken)
                        .param("beginDate", monthStart).param("endDate", monthEnd))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andReturn();
        List<Map<String, Object>> adminRows = JsonPath.read(
                adminMonthly.getResponse().getContentAsString(), "$.data");
        assertDecimal("612.34", adminRows.get(0).get("amount"));
        assertEquals(3, ((Number) adminRows.get(0).get("itemCount")).intValue());
        assertDecimal("200.00", adminRows.get(1).get("amount"));

        // 日期边界：只取 day5 时只剩 type1（112.34 for finance）；只取 day6 时只有住宿。
        mockMvc.perform(get("/admin/expense/stat/monthly").header("token", financeToken)
                        .param("beginDate", day5.toString()).param("endDate", day5.toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].expenseTypeLabel").value("交通"));
        mockMvc.perform(get("/admin/expense/stat/monthly").header("token", financeToken)
                        .param("beginDate", day6.toString()).param("endDate", day6.toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].expenseTypeLabel").value("住宿"))
                .andExpect(jsonPath("$.data[0].amount").value(200.0));
        // 空范围与空数据。
        mockMvc.perform(get("/admin/expense/stat/monthly").header("token", financeToken)
                        .param("beginDate", day7.toString()).param("endDate", day7.toString()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/admin/expense/stat/monthly").header("token", tokenOf(EMPTY_SCOPE))
                        .param("beginDate", monthStart).param("endDate", monthEnd))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/admin/expense/stat/summary").header("token", tokenOf(EMPTY_SCOPE)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(0))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(0))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(0));
    }

    @Test
    void sameIdempotencyKeyAcrossClaimsIsRejectedAfterPgUniqueConflictRollback()
            throws Exception {
        String applicantToken = tokenOf(APPLICANT);
        long first = createClaim("PGEXP同键甲", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":10.00}]", "[]");
        long second = createClaim("PGEXP同键乙", "[{\"expenseDate\":\"" + pastDay
                + "\",\"expenseType\":\"1\",\"amount\":20.00}]", "[]");

        submit(applicantToken, first, "pgexp-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        // 第二张单同键：PG 唯一索引冲突事务已回滚，翻译命名 201 且单据留草稿。
        submit(applicantToken, second, "pgexp-shared-key")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("提交标识已被使用"));
        assertEquals(0, statusOf(second));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id IN (" + first + ", " + second + ")"));

        // 冲突回滚后换键重试成功。
        submit(applicantToken, second, "pgexp-shared-key-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id IN (" + first + ", " + second + ")"));
    }

    // ------------------------------------------------------------------
    // 夹具与请求
    // ------------------------------------------------------------------

    private void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 4210 AND 4219");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 4210 AND 4219");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 42100 AND 42199 "
                + "OR role_id BETWEEN 4210 AND 4219");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 42100 AND 42199 AND id <> 1");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 4210 AND 4219");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'PGEXP%'");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE title IN ('报销·付款登记', '报销·撤销付款')");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'expense.claim')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type = 'expense.claim'");
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
    }

    private void insertDept(long id, long parentId, String ancestors, String name, Long leader) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, leader_user_id, "
                        + "sort_value, status, is_deleted) VALUES (?, ?, ?, ?, ?, 0, 1, 0)",
                id, parentId, ancestors, name, leader);
    }

    private long insertUser(long id, String username, String name, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, "
                        + "status, token_version, is_deleted) VALUES (?, ?, '', ?, '13800042100', ?, ?, 0, 0)",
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

    private long insertClaimRow(long applicantId, long deptId, String reason, String total, int status,
                                int payStatus, Timestamp submitTime, Timestamp finishTime,
                                Timestamp paidTime) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status, "
                        + "pay_status, submit_time, finish_time, paid_time, paid_by, create_time, "
                        + "update_time, is_deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0) RETURNING id",
                Long.class, applicantId, deptId, reason, new BigDecimal(total), status, payStatus,
                submitTime, finishTime, paidTime, payStatus == 1 ? 1L : null);
    }

    private void insertItemRow(long claimId, LocalDate expenseDate, String expenseType,
                               String amount, String description) {
        jdbcTemplate.update("INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, "
                        + "amount, description, sort_no, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                claimId, expenseDate, expenseType, new BigDecimal(amount), description);
    }

    private long createClaim(String reason, String itemsJson, String invoicesJson) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", tokenOf(APPLICANT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody(reason, itemsJson, invoicesJson)))
                .andExpect(status().isOk())
                .andReturn();
        PostgresBusinessFixtures.assertSuccess(result, "保存报销草稿");
        return longValue(result, "$.data.id");
    }

    private static String claimBody(String reason, String itemsJson, String invoicesJson) {
        return "{\"reason\":" + (reason == null ? "null" : "\"" + reason + "\"")
                + ",\"items\":" + itemsJson + ",\"invoices\":" + invoicesJson + "}";
    }

    private org.springframework.test.web.servlet.ResultActions submit(String token, long claimId,
                                                                      String key) throws Exception {
        return mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private long submitAndGetProcessId(String token, long claimId, String key) throws Exception {
        MvcResult result = submit(token, claimId, key)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andReturn();
        return PostgresBusinessFixtures.latestProcessId(jdbcTemplate, "expense.claim", claimId);
    }

    private org.springframework.test.web.servlet.ResultActions pay(String token, long claimId)
            throws Exception {
        return mockMvc.perform(post("/admin/expense/ledger/" + claimId + "/pay")
                .header("token", token));
    }

    private int statusOf(long claimId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM expense_claim WHERE id = ?", Integer.class, claimId);
        return status == null ? -99 : status;
    }

    private int payStatusOf(long claimId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId);
        return status == null ? -99 : status;
    }

    private String tokenOf(long userId) {
        String username = jdbcTemplate.queryForObject(
                "SELECT username FROM sys_user WHERE id = ?", String.class, userId);
        return authTokens.token(userId, username);
    }

    private int count(String sql) {
        Integer result = jdbcTemplate.queryForObject(sql, Integer.class);
        return result == null ? 0 : result;
    }

    private static long longValue(MvcResult result, String path) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), path)).longValue();
    }

    private static void assertDecimal(String expected, Object actual) {
        assertNotNull(actual, "金额不应为空");
        assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(String.valueOf(actual))),
                "expected " + expected + " but was " + actual);
    }

    private static void assertFalseContains(Set<Integer> ids, long unexpected) {
        assertTrue(!ids.contains((int) unexpected), "不应出现 id=" + unexpected + "，实际=" + ids);
    }
}
