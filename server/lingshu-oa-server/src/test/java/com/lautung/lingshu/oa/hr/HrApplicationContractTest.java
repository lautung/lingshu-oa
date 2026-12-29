package com.lautung.lingshu.oa.hr;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.application.HrDocumentSnapshot;
import com.lautung.lingshu.oa.hr.application.HrResignDocumentAdapter;
import com.lautung.lingshu.oa.hr.application.HrTransferDocumentAdapter;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.hr.HrTransfer;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.HistoryService;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import static org.junit.jupiter.api.Assertions.assertNull;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #379 的调岗单/离职单生命周期与异动台账合同（ADR 0071/0067/0075）。
 *
 * <p>覆盖：草稿保存/编辑/删除（仅草稿可删）、提交同键重放与不同键拒绝、模板映射缺失 →
 * 201 且单据留草稿、提交校验（仅在职员工、新部门/岗位启用、离职原因字典启用、同员工同类型
 * 在途防重）、拒绝/撤回后同单重提刷新部门快照、审批三态回调（通过回写档案 + 镜像账号 +
 * 异动行；离职通过置离职 + 停用账号 + 推进 token_version）、终态异值冲突、异动台账筛选与
 * 五档数据范围、员工详情带单据与审批摘要、档案删除保护、路由页面授予与按钮点。
 *
 * <p>夹具统一 T379/t379 前缀；拒绝用例先钉 {@code $.message}（ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_hr_application;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class HrApplicationContractTest {

    private static final String EMPLOYEE_PAGE = "/business/hr/employee";
    private static final String CHANGE_PAGE = "/business/hr/change";

    private static final long ROOT_DEPT = 3790L;
    private static final long CHILD_DEPT = 3791L;
    private static final long OTHER_DEPT = 3792L;
    private static final long POST_PRIMARY = 37901L;
    private static final long POST_NEXT = 37902L;

    private static final long APPROVER = 37910L;
    private static final long RESIGN_TEMPLATE_ID = 3790L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private Approval approval;

    @Autowired
    private HrTransferDocumentAdapter transferAdapter;

    @Autowired
    private HrResignDocumentAdapter resignAdapter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void seedFixtures() throws Exception {
        resetFixtures();
        insertDept(ROOT_DEPT, 0, ",0," + ROOT_DEPT + ",", "T379总部");
        insertDept(CHILD_DEPT, ROOT_DEPT, ",0," + ROOT_DEPT + "," + CHILD_DEPT + ",", "T379研发部");
        insertDept(OTHER_DEPT, 0, ",0," + OTHER_DEPT + ",", "T379销售部");
        insertPost(POST_PRIMARY, "T379主岗");
        insertPost(POST_NEXT, "T379新岗");
        insertUser(APPROVER, "t379-approver", "审批人", ROOT_DEPT, 1);

        ensureResignTemplate();
        publishTemplate(1L, "hr.transfer");
        publishTemplate(RESIGN_TEMPLATE_ID, "hr.resign");
        seedMapping("hr.transfer", 1L);
        seedMapping("hr.resign", RESIGN_TEMPLATE_ID);
    }

    @AfterEach
    void cleanFixtures() {
                FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
resetFixtures();
    }

    // ------------------------------------------------------------ 调岗单生命周期

    @Test
    void transferDraftSubmitReplaysSameKeyAndBlocksASecondInFlightDocument() throws Exception {
        long employeeId = insertEmployee("T3791001", null, "T379甲", CHILD_DEPT, POST_PRIMARY);

        long id = createTransfer(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(30), "t379-组织调整");
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id));

        submitTransfer(id, "t379-transfer-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.approval.status").value(1))
                .andExpect(jsonPath("$.data.approval.processId").isNumber())
                // 提交快照：员工当时部门与账号。
                .andExpect(jsonPath("$.data.deptId").value((int) CHILD_DEPT));

        Map<String, Object> process = jdbcTemplate.queryForMap(
                "SELECT id, user_id, idempotency_key, status, form_values FROM oa_process "
                        + "WHERE business_type = 'hr.transfer' AND business_id = ?", id);
        assertEquals("t379-transfer-1", process.get("IDEMPOTENCY_KEY"));
        assertEquals(1, ((Number) process.get("STATUS")).intValue());
        // 发起人是人事操作员（admin），不是员工本人。
        assertEquals(1L, ((Number) process.get("USER_ID")).longValue());

        // 同键重放：返回同一条审批，不新增 process 行。
        long processId = ((Number) process.get("ID")).longValue();
        // 业务发起与通用发起同一快照口径：模板与类型标识来自已解析发布模板。
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, processId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT process_type_id FROM oa_process WHERE id = ?", Long.class, processId));
        submitTransfer(id, "t379-transfer-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.approval.processId").value(processId));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + id));

        // 不同键的二次提交由单据状态拒绝。
        submitTransfer(id, "t379-transfer-2")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已在审批中"));

        // 同员工再造第二张在途调岗单：201（同员工同类型在途防重）。
        expectSaveTransferReject(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(40),
                "该员工已有在途调岗单，不能再建新的调岗单");
    }

    @Test
    void concurrentSubmitsOfTwoDraftsForSameEmployeeAllowOnlyOneInFlight() throws Exception {
        long employeeId = insertEmployee("T3791002", null, "T379并发提交", CHILD_DEPT, POST_PRIMARY);
        long firstId = createTransfer(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(10), "t379并发提交一");
        long secondId = createTransfer(employeeId, OTHER_DEPT, POST_NEXT, today.plusDays(12), "t379并发提交二");
        long[] ids = {firstId, secondId};
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            String key = "t379-race-" + attempt;
            actions.add(() -> {
                try {
                    bodies[slot] = mockMvc.perform(post("/admin/hr/transfer/" + ids[slot] + "/submit")
                                    .header("token", adminToken())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"" + key + "\"}"))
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
        int submitted = 0;
        int rejected = 0;
        for (String body : bodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                submitted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("该员工已有在途调岗单，不能重复提交", JsonPath.read(body, "$.message"));
                rejected++;
            }
        }
        assertEquals(1, submitted, "同一员工同一时刻只能有一张在途调岗单");
        assertEquals(1, rejected, "并发后到者必须收到命名 201");
        assertEquals(1, count("SELECT COUNT(*) FROM hr_transfer WHERE employee_id = " + employeeId
                + " AND status = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_transfer WHERE employee_id = " + employeeId
                + " AND status = 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id IN (" + firstId + ", " + secondId + ")"));
    }

    @Test
    void missingTemplateMappingIsANamedRejectionThatLeavesTheDocumentDraft() throws Exception {
        long employeeId = insertEmployee("T3791101", null, "T379无模板", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(10), "t379-模板缺失");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'hr.transfer'");

        submitTransfer(id, "t379-no-template")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该业务类型未配置审批模板，不能发起"));

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id), "拒绝后单据留草稿");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + id));

        // 映射指向未发布模板（夹具 id=3 是 status=0 的「未发布病假」）：同样 201 且留草稿。
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES ('hr.transfer', 3)");
        submitTransfer(id, "t379-unpublished")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("未发布的审批模板不能发起"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id));

        // 发布证据失效（sha256 与存档内容不符）：仍 201 且留草稿。
        seedMapping("hr.transfer");
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = 1", "0".repeat(64));
        submitTransfer(id, "t379-broken-evidence")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("暂不可发起，需核实原审批内容"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + id));
    }

    @Test
    void submitValidatesInServiceEmployeeNewDeptAndPostAndInFlightConflicts() throws Exception {
        long active = insertEmployee("T3791201", null, "T379在职", ROOT_DEPT, POST_PRIMARY);
        long resigned = insertEmployee("T3791202", null, "T379已离职", ROOT_DEPT, POST_PRIMARY);
        jdbcTemplate.update("UPDATE hr_employee SET status = 0 WHERE id = ?", resigned);

        long resignedDraft = createTransfer(resigned, CHILD_DEPT, POST_NEXT, today.plusDays(10), "");
        submitTransfer(resignedDraft, "t379-resigned")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅在在职员工上发起调岗单"));

        // 新部门停用 / 新岗位停用。
        jdbcTemplate.update("UPDATE sys_dept SET status = 0 WHERE id = ?", OTHER_DEPT);
        long disabledDept = createTransfer(active, OTHER_DEPT, POST_NEXT, today.plusDays(10), "");
        submitTransfer(disabledDept, "t379-disabled-dept")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("新部门已停用"));
        jdbcTemplate.update("UPDATE sys_dept SET status = 1 WHERE id = ?", OTHER_DEPT);

        jdbcTemplate.update("UPDATE sys_post SET status = 0 WHERE id = ?", POST_NEXT);
        long disabledPost = createTransfer(active, CHILD_DEPT, POST_NEXT, today.plusDays(10), "");
        submitTransfer(disabledPost, "t379-disabled-post")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("新岗位已停用"));
        jdbcTemplate.update("UPDATE sys_post SET status = 1 WHERE id = ?", POST_NEXT);

        // 不存在的部门/岗位。
        long missingDept = createTransfer(active, 99999999L, POST_NEXT, today.plusDays(10), "");
        submitTransfer(missingDept, "t379-missing-dept")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("新部门不存在"));
        long missingPost = createTransfer(active, CHILD_DEPT, 99999999L, today.plusDays(10), "");
        submitTransfer(missingPost, "t379-missing-post")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("新岗位不存在"));

        // 空原因可提交（选填）。
        long ok = createTransfer(active, CHILD_DEPT, POST_NEXT, today.plusDays(10), "");
        submitTransfer(ok, "t379-ok").andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void draftsCanBeEditedAndDeletedButApprovedDocumentsAreLocked() throws Exception {
        long employeeId = insertEmployee("T3791301", null, "T379草稿", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(10), "t379-初稿");

        mockMvc.perform(put("/admin/hr/transfer/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + id + ",\"employeeId\":" + employeeId + ",\"newDeptId\":"
                                + OTHER_DEPT + ",\"newPostId\":" + POST_NEXT
                                + ",\"effectiveDate\":\"" + today.plusDays(20) + "\","
                                + "\"reason\":\"t379-改稿\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.newDeptId").value((int) OTHER_DEPT))
                .andExpect(jsonPath("$.data.reason").value("t379-改稿"));

        // 提交后不可改、不可删。
        submitTransfer(id, "t379-locked").andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(put("/admin/hr/transfer/update").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + id + ",\"employeeId\":" + employeeId + ",\"newDeptId\":"
                                + CHILD_DEPT + ",\"newPostId\":" + POST_NEXT
                                + ",\"effectiveDate\":\"" + today.plusDays(20) + "\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调岗单当前状态不能修改"));
        mockMvc.perform(delete("/admin/hr/transfer/remove/" + id).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅草稿状态的调岗单允许删除"));

        // 拒绝后可改后重提，但不可删除（#379 仅草稿可删）。
        decide(processIdOf("hr.transfer", id), -1);
        mockMvc.perform(delete("/admin/hr/transfer/remove/" + id).header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅草稿状态的调岗单允许删除"));

        // 新建一张草稿可删（换一个员工：原员工的在途单挡着同类型新单）。
        long otherEmployee = insertEmployee("T3791302", null, "T379草稿二", ROOT_DEPT, POST_PRIMARY);
        long removable = createTransfer(otherEmployee, CHILD_DEPT, POST_NEXT, today.plusDays(10), "");
        mockMvc.perform(delete("/admin/hr/transfer/remove/" + removable).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_transfer WHERE id = " + removable
                + " AND is_deleted = 0"));
    }

    @Test
    void rejectedResubmitRefreshesTheEmployeeDeptSnapshot() throws Exception {
        long employeeId = insertEmployee("T3791401", null, "T379重提", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(10), "t379-重提");
        submitTransfer(id, "t379-reject-1").andExpect(jsonPath("$.code").value(200));
        decide(processIdOf("hr.transfer", id), -1);
        assertEquals(-1, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id));

        // 拒绝期间员工换了部门（例如另一张单通过）：重提刷新快照。
        jdbcTemplate.update("UPDATE hr_employee SET dept_id = ? WHERE id = ?", OTHER_DEPT, employeeId);
        submitTransfer(id, "t379-reject-2")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.deptId").value((int) OTHER_DEPT));
    }

    @Test
    void transferApprovedAfterEmployeeResignedIsRejected() throws Exception {
        long employeeId = insertEmployee("T3791402", null, "T379先离职", ROOT_DEPT, POST_PRIMARY);
        long transferId = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(10), "");
        long resignId = createResign(employeeId, today.plusDays(1), "9", "");
        submitTransfer(transferId, "t379-race-tr").andExpect(jsonPath("$.code").value(200));
        submitResign(resignId, "t379-race-rs").andExpect(jsonPath("$.code").value(200));

        // 先通过离职单，再通过调岗单：离职后不能再写调岗回写。
        decide(processIdOf("hr.resign", resignId), 1);
        var rejected = assertThrows(
                com.lautung.lingshu.oa.framework.config.exception.BusinessException.class,
                () -> hrTransferCallback().onTerminal(transferId,
                        com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome.APPROVED));
        assertEquals("员工已离职，调岗单不能再通过生效", rejected.getMessage());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_employee WHERE id = ?", Integer.class, employeeId));
    }

    @Test
    void concurrentDraftEditCannotBypassSubmitValidation() throws Exception {
        long employeeId = insertEmployee("T3797101", null, "T379并发定稿", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(10),
                "t379并发草稿");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch draftLocked = new CountDownLatch(1);
        CountDownLatch releaseEdit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> editor = pool.submit(() -> transaction.executeWithoutResult(status -> {
                // 并发改草稿先改到不存在的部门并持有 hr_transfer 行锁，提交未完成前不提交事务。
                jdbcTemplate.update("UPDATE hr_transfer SET new_dept_id = ? WHERE id = ?",
                        99999999L, id);
                draftLocked.countDown();
                await(releaseEdit);
            }));
            assertTrue(draftLocked.await(10, TimeUnit.SECONDS));

            Future<String> submitter = pool.submit(() -> mockMvc.perform(
                            post("/admin/hr/transfer/" + id + "/submit").header("token", adminToken())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"t379-concurrent-draft\"}"))
                    .andReturn().getResponse().getContentAsString());
            String waiting = awaitBlockedStatement("HR_TRANSFER");
            // 事务内首条 DB 语句必须是单据行 FOR UPDATE。H2 是 READ COMMITTED，只证明行锁互斥；
            // InnoDB REPEATABLE READ 下先做普通读会提前定格旧 Read View，锁后仍读到改稿前的
            // 旧内容（#398 HIGH-3 同族规则），这里用阻塞语句形态钉住「先锁再读」。
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);

            releaseEdit.countDown();
            editor.get(10, TimeUnit.SECONDS);
            String body = submitter.get(20, TimeUnit.SECONDS);
            assertTrue(body.contains("\"code\":201"), body);
            assertTrue(body.contains("新部门不存在"), body);
        } finally {
            releaseEdit.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id),
                "并发改稿后提交必须被校验拒绝且单据留草稿");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + id));
    }

    @Test
    void submitRechecksCurrentDataScopeAfterLockingTargetEmployee() throws Exception {
        long employeeId = insertEmployee("T3797201", null, "T379范围复核", CHILD_DEPT,
                POST_PRIMARY);
        long id = createTransfer(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(10),
                "t379范围复核");
        long scopedUser = insertUser(37952L, "t379-scope-transfer", "T379部门操作员",
                CHILD_DEPT, 1);
        insertRole(3794L, 2, CHILD_DEPT);
        grantButton(3794L, "hr:employee:transfer");
        grantRoleTo(3794L, scopedUser);
        String scopedToken = token(scopedUser, "t379-scope-transfer");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch employeeLocked = new CountDownLatch(1);
        CountDownLatch releaseMove = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> mover = pool.submit(() -> transaction.executeWithoutResult(status -> {
                // 员工并发调离 CHILD_DEPT，持有 hr_employee 行锁；单据上的部门快照仍是 CHILD_DEPT。
                jdbcTemplate.update("UPDATE hr_employee SET dept_id = ? WHERE id = ?",
                        OTHER_DEPT, employeeId);
                employeeLocked.countDown();
                await(releaseMove);
            }));
            assertTrue(employeeLocked.await(10, TimeUnit.SECONDS));

            Future<String> submitter = pool.submit(() -> mockMvc.perform(
                            post("/admin/hr/transfer/" + id + "/submit").header("token", scopedToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"t379-concurrent-scope\"}"))
                    .andReturn().getResponse().getContentAsString());
            String waiting = awaitBlockedStatement("HR_EMPLOYEE");
            // 锁序：先锁单据行（hr_transfer）再锁员工行（hr_employee），与 settle 一致。
            // 按住员工行锁时提交必须等到员工锁后才能继续，随后按锁定档案的当前部门复核范围。
            // H2 是 READ COMMITTED（只能证明行锁互斥）；InnoDB REPEATABLE READ 下迁就「锁员工
            // 读的是当前读」：单据行锁是事务首条查询，锁视图建立在并发调岗提交之后。
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);

            releaseMove.countDown();
            mover.get(10, TimeUnit.SECONDS);
            String body = submitter.get(20, TimeUnit.SECONDS);
            assertTrue(body.contains("\"code\":201"), body);
            assertTrue(body.contains("调岗单不存在"), body);
        } finally {
            releaseMove.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id),
                "锁员工后复核范围不通过必须拒绝提交");
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_transfer WHERE id = ?", Long.class, id),
                "被拒绝后单据部门快照保持原值");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.transfer' "
                + "AND business_id = " + id));
    }

    // ------------------------------------------------------------ 离职单生命周期

    @Test
    void resignSubmitValidatesTheReasonDictionaryAndBlocksAConflictingDocument() throws Exception {
        long employeeId = insertEmployee("T3792101", null, "T379离职", ROOT_DEPT, POST_PRIMARY);
        long id = createResign(employeeId, today.plusDays(30), "9", "t379-交接");

        // 原因缺失/停用/不存在都 201。
        long noReason = createResign(employeeId, today.plusDays(30), null, "");
        submitResign(noReason, "t379-no-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职原因不能为空"));

        long unknown = createResign(employeeId, today.plusDays(30), "zzz", "");
        submitResign(unknown, "t379-unknown-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职原因不存在或已停用"));

        jdbcTemplate.update("UPDATE sys_dict_data SET status = 0 "
                + "WHERE dict_type = 'hr_resign_reason' AND dict_value = '2'");
        long disabled = createResign(employeeId, today.plusDays(30), "2", "");
        submitResign(disabled, "t379-disabled-reason")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职原因不存在或已停用"));
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 "
                + "WHERE dict_type = 'hr_resign_reason' AND dict_value = '2'");

        submitResign(id, "t379-resign-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.reasonLabel").value("其他"));

        // 同员工第二张在途离职单 201。
        expectSaveResignReject(employeeId, today.plusDays(40), "9",
                "该员工已有在途离职单，不能再建新的离职单");
    }

    @Test
    void resignSubmitRechecksCurrentDataScopeAfterEmployeeLeavesTheScope() throws Exception {
        long employeeId = insertEmployee("T3797202", null, "T379离职范围", CHILD_DEPT,
                POST_PRIMARY);
        long id = createResign(employeeId, today.plusDays(30), "1", "t379-范围复核");
        long scopedUser = insertUser(37953L, "t379-scope-resign", "T379离职操作员",
                CHILD_DEPT, 1);
        insertRole(3793L, 2, CHILD_DEPT);
        grantButton(3793L, "hr:employee:resign");
        grantRoleTo(3793L, scopedUser);
        String scopedToken = token(scopedUser, "t379-scope-resign");
        // 草稿快照是 CHILD_DEPT；员工随后调入 OTHER_DEPT，只有 CHILD_DEPT 范围的操作员不能提交。
        jdbcTemplate.update("UPDATE hr_employee SET dept_id = ? WHERE id = ?",
                OTHER_DEPT, employeeId);

        mockMvc.perform(post("/admin/hr/resign/" + id + "/submit").header("token", scopedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"t379-scope-resign\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("离职单不存在"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, id));
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'hr.resign' "
                + "AND business_id = " + id));
    }

    // ------------------------------------------------------------ 审批回调三态

    @Test
    void transferApprovedSettlesArchiveAccountMirrorAndChangeLedger() throws Exception {
        long userId = insertUser(37921L, "t379-transfer-target", "T379账号", CHILD_DEPT, 1);
        jdbcTemplate.update("INSERT INTO sys_user_post (user_id, post_id, create_time, update_time, "
                + "is_deleted) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                userId, POST_PRIMARY);
        long employeeId = insertEmployee("T3792201", userId, "T379调岗通过", CHILD_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(5), "t379-组织调整");
        submitTransfer(id, "t379-approve").andExpect(jsonPath("$.code").value(200));

        decide(processIdOf("hr.transfer", id), 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id));
        Map<String, Object> employee = jdbcTemplate.queryForMap(
                "SELECT dept_id, post_id FROM hr_employee WHERE id = ?", employeeId);
        assertEquals(ROOT_DEPT, ((Number) employee.get("DEPT_ID")).longValue());
        assertEquals(POST_NEXT, ((Number) employee.get("POST_ID")).longValue());

        // 账号镜像：部门覆盖、岗位整体替换为单值。
        assertEquals(ROOT_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM sys_user WHERE id = ?", Long.class, userId));
        assertEquals(List.of(POST_NEXT), jdbcTemplate.queryForList(
                "SELECT post_id FROM sys_user_post WHERE user_id = ? AND is_deleted = 0",
                Long.class, userId));

        // 调岗异动行：前后快照、来源单据、操作人（admin=1）、原因。
        Map<String, Object> change = jdbcTemplate.queryForMap(
                "SELECT change_type, old_dept_id, dept_id, old_post_id, post_id, business_type, "
                        + "business_id, operator_user_id, reason FROM hr_employee_change "
                        + "WHERE employee_id = ?", employeeId);
        assertEquals(2, ((Number) change.get("CHANGE_TYPE")).intValue());
        assertEquals(CHILD_DEPT, ((Number) change.get("OLD_DEPT_ID")).longValue());
        assertEquals(ROOT_DEPT, ((Number) change.get("DEPT_ID")).longValue());
        assertEquals(POST_PRIMARY, ((Number) change.get("OLD_POST_ID")).longValue());
        assertEquals(POST_NEXT, ((Number) change.get("POST_ID")).longValue());
        assertEquals("hr.transfer", change.get("BUSINESS_TYPE"));
        assertEquals(id, ((Number) change.get("BUSINESS_ID")).longValue());
        assertEquals(1L, ((Number) change.get("OPERATOR_USER_ID")).longValue());
        assertEquals("t379-组织调整", change.get("REASON"));
    }

    @Test
    void resignApprovedSettlesArchiveLedgerAndDeactivatesTheAccount() throws Exception {
        long userId = insertUser(37922L, "t379-resign-target", "T379离职账号", CHILD_DEPT, 1);
        int tokenVersionBefore = jdbcTemplate.queryForObject(
                "SELECT token_version FROM sys_user WHERE id = ?", Integer.class, userId);
        long employeeId = insertEmployee("T3792301", userId, "T379离职通过", CHILD_DEPT, POST_PRIMARY);
        long id = createResign(employeeId, today.plusDays(30), "1", "t379-交接说明");
        submitResign(id, "t379-resign-approve").andExpect(jsonPath("$.code").value(200));

        decide(processIdOf("hr.resign", id), 1);

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, id));
        Map<String, Object> employee = jdbcTemplate.queryForMap(
                "SELECT status, leave_date FROM hr_employee WHERE id = ?", employeeId);
        assertEquals(0, ((Number) employee.get("STATUS")).intValue());
        assertEquals(today.plusDays(30).toString(), String.valueOf(employee.get("LEAVE_DATE")));

        Map<String, Object> change = jdbcTemplate.queryForMap(
                "SELECT change_type, dept_id, post_id, effective_date, business_type, business_id, "
                        + "operator_user_id, user_id, reason FROM hr_employee_change "
                        + "WHERE employee_id = ?",
                employeeId);
        assertEquals(3, ((Number) change.get("CHANGE_TYPE")).intValue());
        assertEquals(CHILD_DEPT, ((Number) change.get("DEPT_ID")).longValue());
        assertEquals(POST_PRIMARY, ((Number) change.get("POST_ID")).longValue());
        assertEquals(today.plusDays(30).toString(), String.valueOf(change.get("EFFECTIVE_DATE")));
        assertEquals("hr.resign", change.get("BUSINESS_TYPE"));
        assertEquals(id, ((Number) change.get("BUSINESS_ID")).longValue());
        assertEquals(1L, ((Number) change.get("OPERATOR_USER_ID")).longValue());
        // 台账原因写字典标签而不是值（此前台账显示的是「1」）。
        assertEquals("个人原因", change.get("REASON"));
        // 本人列取提交时的账号快照，与本用例提交时的绑定一致。
        assertEquals(userId, ((Number) change.get("USER_ID")).longValue());

        // 账号停用 + token_version 推进；密码列不被伪造。
        Map<String, Object> account = jdbcTemplate.queryForMap(
                "SELECT status, token_version, password FROM sys_user WHERE id = ?", userId);
        assertEquals(0, ((Number) account.get("STATUS")).intValue());
        assertEquals(tokenVersionBefore + 1, ((Number) account.get("TOKEN_VERSION")).intValue());
        assertEquals("", account.get("PASSWORD"));
    }

    @Test
    void rejectedAndWithdrawnAreTerminalWithoutSideEffectsAndSameValueIsIdempotent() throws Exception {
        long employeeId = insertEmployee("T3792401", null, "T379拒绝", CHILD_DEPT, POST_PRIMARY);
        long rejected = createTransfer(employeeId, ROOT_DEPT, POST_NEXT, today.plusDays(5), "");
        submitTransfer(rejected, "t379-rejected-1").andExpect(jsonPath("$.code").value(200));
        decide(processIdOf("hr.transfer", rejected), -1);
        assertEquals(-1, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, rejected));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId));
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, employeeId));

        long withdrawn = createResign(employeeId, today.plusDays(15), "1", "");
        submitResign(withdrawn, "t379-withdrawn-1").andExpect(jsonPath("$.code").value(200));
        approval.withdraw(operatorUser(), processIdOf("hr.resign", withdrawn));
        assertEquals(-2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, withdrawn));
        assertEquals(0, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId));

        // 同值终态重复送达 = no-op：直接再调一次回调不抛错也不重复写异动。
        // 异值终态 = 201 并回滚（单据状态是唯一仲裁）。
        assertEquals(201, terminalConflict(rejected, "APPROVED"));
    }

    @Test
    void concurrentIdenticalTerminalCallbacksAreIdempotentAndSettleOnce() throws Exception {
        // 重复同值终态回调并发到达：只有一个写终态并触发通过副作用，另一个 CAS 0 行后按当前读
        // 重判同终态 no-op。H2 跑在 READ COMMITTED，只能证明行锁串行化与幂等；InnoDB
        // REPEATABLE READ 下普通读会停在旧 Read View，由 settle 的 FOR UPDATE 重读兜底
        // （HrDocumentLifecycleTest 模拟旧快照钉住该分支）。
        long transferEmployee = insertEmployee("T3797301", null, "T379终态并发", ROOT_DEPT,
                POST_PRIMARY);
        long transferId = createTransfer(transferEmployee, CHILD_DEPT, POST_NEXT,
                today.plusDays(5), "t379并发终态");
        submitTransfer(transferId, "t379-terminal-race").andExpect(jsonPath("$.code").value(200));

        for (Throwable err : runConcurrentTerminals(hrTransferCallback(), transferId,
                List.of(BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.APPROVED))) {
            assertEquals(null, err, () -> "重复通过回调必须幂等成功: " + err);
        }
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, transferId));
        assertEquals(CHILD_DEPT, jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, transferEmployee));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + transferEmployee + " AND business_type = 'hr.transfer' AND business_id = "
                + transferId));

        long resignEmployee = insertEmployee("T3797302", null, "T379离职终态并发", ROOT_DEPT,
                POST_PRIMARY);
        long resignId = createResign(resignEmployee, today.plusDays(30), "1", "t379并发终态");
        submitResign(resignId, "t379-resign-terminal-race")
                .andExpect(jsonPath("$.code").value(200));

        for (Throwable err : runConcurrentTerminals(hrResignCallback(), resignId,
                List.of(BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.APPROVED))) {
            assertEquals(null, err, () -> "离职重复通过回调必须幂等成功: " + err);
        }
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_resign WHERE id = ?", Integer.class, resignId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM hr_employee WHERE id = ?", Integer.class, resignEmployee));
        assertEquals(1, count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + resignEmployee + " AND business_type = 'hr.resign' AND business_id = "
                + resignId));
    }

    @Test
    void concurrentConflictingTerminalCallbacksHaveExactlyOneWinner() throws Exception {
        long employeeId = insertEmployee("T3797303", null, "T379终态冲突", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(5),
                "t379并发终态冲突");
        submitTransfer(id, "t379-terminal-conflict-race")
                .andExpect(jsonPath("$.code").value(200));

        List<Throwable> errors = runConcurrentTerminals(hrTransferCallback(), id,
                List.of(BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.REJECTED));
        int succeeded = 0;
        int conflicted = 0;
        for (Throwable err : errors) {
            if (err == null) {
                succeeded++;
            } else if (err instanceof BusinessException be && be.getCode() == 201
                    && "调岗单终态冲突".equals(be.getMessage())) {
                conflicted++;
            } else {
                throw new AssertionError("意外异常", err);
            }
        }
        assertEquals(1, succeeded);
        assertEquals(1, conflicted);
        int status = jdbcTemplate.queryForObject(
                "SELECT status FROM hr_transfer WHERE id = ?", Integer.class, id);
        assertTrue(status == 2 || status == -1, "终态必须是获胜回调的目标状态");
        long deptId = jdbcTemplate.queryForObject(
                "SELECT dept_id FROM hr_employee WHERE id = ?", Long.class, employeeId);
        int changes = count("SELECT COUNT(*) FROM hr_employee_change WHERE employee_id = "
                + employeeId);
        if (status == 2) {
            assertEquals(CHILD_DEPT, deptId);
            assertEquals(1, changes);
        } else {
            assertEquals(ROOT_DEPT, deptId);
            assertEquals(0, changes);
        }
    }

    @Test
    void terminalRereadUsesLockingCurrentReadForBothDocumentTypes() throws Exception {
        long transferEmployee = insertEmployee("T3797304", null, "T379锁定读", ROOT_DEPT,
                POST_PRIMARY);
        long transferId = createTransfer(transferEmployee, CHILD_DEPT, POST_NEXT,
                today.plusDays(5), "");
        long resignEmployee = insertEmployee("T3797305", null, "T379锁定读二", ROOT_DEPT,
                POST_PRIMARY);
        long resignId = createResign(resignEmployee, today.plusDays(30), "1", "");

        // 终态 CAS 0 行的重读必须阻塞在 FOR UPDATE 上：H2 是 READ COMMITTED，无法复现
        // InnoDB REPEATABLE READ 的旧 Read View；这里按住单据行锁钉住阻塞语句形态，
        // 防止 loadForUpdate 退回普通 SELECT。
        HrDocumentSnapshot<HrTransfer> transfer = loadUnderRowLock("HR_TRANSFER", transferId,
                () -> transferAdapter.loadForUpdate(transferId));
        assertEquals(HrApplyStatus.DRAFT, transfer.status());
        HrDocumentSnapshot<HrResign> resign = loadUnderRowLock("HR_RESIGN", resignId,
                () -> resignAdapter.loadForUpdate(resignId));
        assertEquals(HrApplyStatus.DRAFT, resign.status());
    }

    private List<Throwable> runConcurrentTerminals(BusinessApprovalCallback callback,
                                                   long businessId,
                                                   List<BusinessApprovalOutcome> outcomes)
            throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newFixedThreadPool(outcomes.size());
        CountDownLatch ready = new CountDownLatch(outcomes.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            for (BusinessApprovalOutcome outcome : outcomes) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        transaction.executeWithoutResult(status ->
                                callback.onTerminal(businessId, outcome));
                        return null;
                    } catch (Throwable ex) {
                        return ex;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发终态回调线程未就绪");
            start.countDown();
            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                errors.add(future.get(20, TimeUnit.SECONDS));
            }
            return errors;
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private <T> T loadUnderRowLock(String table, long id, Supplier<T> lockedLoad)
            throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", Long.class, id);
                locked.countDown();
                await(release);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "单据行锁未持有");
            Future<T> reader = pool.submit(() -> transaction.execute(status -> lockedLoad.get()));
            String waiting = awaitBlockedStatement(table);
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return reader.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    // ------------------------------------------------------------ 员工详情与删除保护

    @Test
    void employeeDetailCarriesDocumentsWithLatestApprovalSummary() throws Exception {
        long employeeId = insertEmployee("T3792501", null, "T379详情", ROOT_DEPT, POST_PRIMARY);
        long transfer = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(5), "t379-详情");
        submitTransfer(transfer, "t379-detail").andExpect(jsonPath("$.code").value(200));
        createResign(employeeId, today.plusDays(60), "1", "");

        mockMvc.perform(get("/admin/hr/employee/get/" + employeeId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.transfers[*].id", hasItems((int) transfer)))
                .andExpect(jsonPath("$.data.transfers[0].status").value(1))
                .andExpect(jsonPath("$.data.transfers[0].approval.status").value(1))
                .andExpect(jsonPath("$.data.resigns.length()").value(1))
                .andExpect(jsonPath("$.data.resigns[0].status").value(0));
    }

    @Test
    void employeeWithDocumentsOrNonEntryChangesCannotBeDeleted() throws Exception {
        long withTransfer = insertEmployee("T3792601", null, "T379有单据", ROOT_DEPT, POST_PRIMARY);
        createTransfer(withTransfer, CHILD_DEPT, POST_NEXT, today.plusDays(5), "");

        mockMvc.perform(delete("/admin/hr/employee/remove/" + withTransfer)
                        .header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该员工存在人事单据，不允许删除"));

        long withChange = insertEmployee("T3792602", null, "T379有异动", ROOT_DEPT, POST_PRIMARY);
        jdbcTemplate.update("INSERT INTO hr_employee_change (employee_id, change_type, dept_id, "
                + "post_id, effective_date, operator_user_id, is_deleted) "
                + "VALUES (?, 2, ?, ?, ?, 1, 0)", withChange, CHILD_DEPT, POST_NEXT, today);

        mockMvc.perform(delete("/admin/hr/employee/remove/" + withChange)
                        .header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该员工存在入职之外的人事异动，不允许删除"));
    }

    // ------------------------------------------------------------ 异动台账

    @Test
    void changeLedgerFiltersByKeywordTypeDeptAndDateRange() throws Exception {
        insertChange(37931L, "T3793101", ROOT_DEPT, CHILD_DEPT, 1, today.minusDays(40));
        insertChange(37932L, "T3793102", CHILD_DEPT, OTHER_DEPT, 2, today.minusDays(10));
        insertChange(37933L, "T3793103", ROOT_DEPT, ROOT_DEPT, 3, today);

        mockMvc.perform(changePage(adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(3));

        mockMvc.perform(changePage(adminToken()).param("keyword", "T3793102"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3793102"));
        mockMvc.perform(changePage(adminToken()).param("changeType", "2"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].changeType").value(2));
        mockMvc.perform(changePage(adminToken()).param("changeType", "7"))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(changePage(adminToken()).param("deptId", String.valueOf(CHILD_DEPT)))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].deptName").value("T379研发部"));
        mockMvc.perform(changePage(adminToken())
                        .param("beginDate", today.minusDays(15).toString())
                        .param("endDate", today.toString()))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void changeDeptFilterOnMissingOrDeletedDepartmentReturnsZeroRows() throws Exception {
        insertChange(37935L, "T3793501", ROOT_DEPT, CHILD_DEPT, 2, today.minusDays(1));
        long deletedDept = insertDept(3799L, 0, ",0,3799,", "T379已删部门");
        jdbcTemplate.update("UPDATE sys_dept SET is_deleted = 1 WHERE id = ?", deletedDept);

        mockMvc.perform(changePage(adminToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1));
        // 显式 deptId 解析为空子树（部门不存在/已删除）：拼恒假条件得零行，不能退化为不过滤。
        mockMvc.perform(changePage(adminToken()).param("deptId", "9999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(changePage(adminToken()).param("deptId", String.valueOf(deletedDept)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void changeLedgerAppliesTheFiveTierDataScopeOnThePostChangeDeptSnapshot() throws Exception {
        insertChange(37941L, "T3794101", ROOT_DEPT, CHILD_DEPT, 2, today.minusDays(3));
        insertChange(37942L, "T3794102", ROOT_DEPT, OTHER_DEPT, 2, today.minusDays(2));

        long selfUser = insertUser(37943L, "t379-scope-self", "T379本人", ROOT_DEPT, 1);
        long own = insertChange(37944L, "T3794103", ROOT_DEPT, ROOT_DEPT, 1, today.minusDays(1));
        jdbcTemplate.update("UPDATE hr_employee_change SET user_id = ? WHERE id = ?", selfUser, own);

        insertRole(3795L, 5);
        grantRoleTo(3795L, selfUser);

        // 本人档：只看到自己账号快照那行。
        mockMvc.perform(changePage(token(selfUser, "t379-scope-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3794103"));

        // 部门档（总部）：按生效后部门快照看到总部两行（研发/销售不在范围内）。
        long deptUser = insertUser(37945L, "t379-scope-dept", "T379部门", ROOT_DEPT, 1);
        insertRole(3796L, 3);
        grantRoleTo(3796L, deptUser);
        mockMvc.perform(changePage(token(deptUser, "t379-scope-dept")))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].employeeNo").value("T3794103"));

        // 零范围：自定义部门集里只有一个不存在/已删的部门 → 零行，不是全表。
        long scopedUser = insertUser(37946L, "t379-scope-none", "T379无范围", ROOT_DEPT, 1);
        insertRole(3797L, 2, 9999999L);
        grantRoleTo(3797L, scopedUser);
        mockMvc.perform(changePage(token(scopedUser, "t379-scope-none")))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void transferReadsAndWritesCannotBypassTheDataScopeByDocumentId() throws Exception {
        long selfUser = insertUser(37951L, "t379-employee-self", "T379员工", CHILD_DEPT, 1);
        long inScope = insertEmployee("T3795102", selfUser, "T379范围", CHILD_DEPT, POST_PRIMARY);
        long outsideId = insertEmployee("T3795103", null, "T379范围外", OTHER_DEPT, POST_PRIMARY);

        long inside = createTransfer(inScope, ROOT_DEPT, POST_NEXT, today.plusDays(5), "");
        long outside = createTransfer(outsideId, ROOT_DEPT, POST_NEXT, today.plusDays(5), "");

        insertRole(3798L, 5);
        grantButton(3798L, "hr:employee:transfer");
        grantRoleTo(3798L, selfUser);

        mockMvc.perform(get("/admin/hr/transfer/get/" + inside)
                        .header("token", token(selfUser, "t379-employee-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.employeeNo").value("T3795102"));
        mockMvc.perform(get("/admin/hr/transfer/get/" + outside)
                        .header("token", token(selfUser, "t379-employee-self")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调岗单不存在"));

        // 按员工读：范围外员工返回空列表（不泄露存在性）。
        mockMvc.perform(get("/admin/hr/transfer/by-employee/" + outsideId)
                        .header("token", token(selfUser, "t379-employee-self")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));

        // 提同样不能靠 ID 绕过。
        submitTransferAs(outside, "t379-scope-submit", token(selfUser, "t379-employee-self"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调岗单不存在"));
    }

    @Test
    void transferAndChangeRoutesGateReadsOnThePageAndWritesOnTheButtonPoint() throws Exception {
        long employeeId = insertEmployee("T3796101", null, "T379授权", ROOT_DEPT, POST_PRIMARY);
        long id = createTransfer(employeeId, CHILD_DEPT, POST_NEXT, today.plusDays(5), "");

        // 只授员工档案页面（不授异动页）：异动读必须 205。
        long pageOnlyUser = insertUser(37961L, "t379-page-only", "T379只读", ROOT_DEPT, 1);
        insertRole(3799L, 1, false);
        grantPageOnly(3799L);
        grantRoleTo(3799L, pageOnlyUser);

        mockMvc.perform(get("/admin/hr/transfer/by-employee/" + employeeId)
                        .header("token", token(pageOnlyUser, "t379-page-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/hr/change/1/10")
                        .header("token", token(pageOnlyUser, "t379-page-only")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(post("/admin/hr/transfer/save")
                        .header("token", token(pageOnlyUser, "t379-page-only"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + CHILD_DEPT
                                + ",\"newPostId\":" + POST_NEXT + ",\"effectiveDate\":\""
                                + today.plusDays(5) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(delete("/admin/hr/transfer/remove/" + id)
                        .header("token", token(pageOnlyUser, "t379-page-only")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void changeDeptsEndpointUsesTheChangePageGrantAndEnabledDeptTree() throws Exception {
        long disabledDept = insertDept(3793L, 0, ",0,3793,", "T379停用部门");
        jdbcTemplate.update("UPDATE sys_dept SET status = 0 WHERE id = ?", disabledDept);

        long changeUser = insertUser(37962L, "t379-change-only", "T379异动页", ROOT_DEPT, 1);
        insertRole(3798L, 1, false);
        grantPage(3798L, CHANGE_PAGE);
        grantRoleTo(3798L, changeUser);

        mockMvc.perform(get("/admin/hr/change/depts")
                        .header("token", token(changeUser, "t379-change-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].name", hasItems("T379总部", "T379销售部")))
                .andExpect(jsonPath("$.data[*].name", not(hasItem("T379停用部门"))));
        // 只有异动页授予：不借用员工档案页端点（旧端点 205）。
        mockMvc.perform(get("/admin/hr/employee/depts")
                        .header("token", token(changeUser, "t379-change-only")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        long noGrant = insertUser(37963L, "t379-change-none", "T379无权", ROOT_DEPT, 1);
        mockMvc.perform(get("/admin/hr/change/depts")
                        .header("token", token(noGrant, "t379-change-none")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    private String awaitBlockedStatement(String table) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            List<String> statements = jdbcTemplate.queryForList(
                    "SELECT EXECUTING_STATEMENT FROM INFORMATION_SCHEMA.SESSIONS "
                            + "WHERE BLOCKER_ID IS NOT NULL AND EXECUTING_STATEMENT IS NOT NULL",
                    String.class);
            for (String statement : statements) {
                if (statement != null
                        && statement.toUpperCase(Locale.ROOT).contains(table)) {
                    return statement;
                }
            }
            Thread.yield();
        }
        throw new AssertionError("并发提交未在 " + table + " 行锁上等待");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同等待中断", e);
        }
    }

    // ------------------------------------------------------------ 请求构造

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder changePage(
            String token) {
        return get("/admin/hr/change/1/50").header("token", token);
    }

    private ResultActions submitTransfer(long id, String key) throws Exception {
        return submitTransferAs(id, key, adminToken());
    }

    private ResultActions submitTransferAs(long id, String key, String token) throws Exception {
        return mockMvc.perform(post("/admin/hr/transfer/" + id + "/submit").header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private ResultActions submitResign(long id, String key) throws Exception {
        return mockMvc.perform(post("/admin/hr/resign/" + id + "/submit").header("token", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"" + key + "\"}"));
    }

    private long createTransfer(long employeeId, long newDeptId, long newPostId,
                                LocalDate effectiveDate, String reason) throws Exception {
        mockMvc.perform(post("/admin/hr/transfer/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + newDeptId
                                + ",\"newPostId\":" + newPostId + ",\"effectiveDate\":\""
                                + effectiveDate + "\",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT max(id) FROM hr_transfer WHERE employee_id = ?", Long.class, employeeId);
    }

    private long createResign(long employeeId, LocalDate leaveDate, String reasonCode,
                              String handoverNote) throws Exception {
        mockMvc.perform(post("/admin/hr/resign/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"leaveDate\":\"" + leaveDate
                                + "\",\"reasonCode\":" + (reasonCode == null ? "null"
                                : "\"" + reasonCode + "\"") + ",\"handoverNote\":\""
                                + handoverNote + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT max(id) FROM hr_resign WHERE employee_id = ?", Long.class, employeeId);
    }

    private void expectSaveTransferReject(long employeeId, long newDeptId, long newPostId,
                                          LocalDate effectiveDate, String message) throws Exception {
        mockMvc.perform(post("/admin/hr/transfer/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"newDeptId\":" + newDeptId
                                + ",\"newPostId\":" + newPostId + ",\"effectiveDate\":\""
                                + effectiveDate + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectSaveResignReject(long employeeId, LocalDate leaveDate, String reasonCode,
                                        String message) throws Exception {
        mockMvc.perform(post("/admin/hr/resign/save").header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":" + employeeId + ",\"leaveDate\":\"" + leaveDate
                                + "\",\"reasonCode\":\"" + reasonCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private int terminalConflict(long transferId, String outcome) {
        try {
            hrTransferCallback().onTerminal(transferId,
                    com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome.valueOf(outcome));
            return 200;
        } catch (com.lautung.lingshu.oa.framework.config.exception.BusinessException rejection) {
            return rejection.getCode();
        }
    }

    private com.lautung.lingshu.oa.process.business.BusinessApprovalCallback hrTransferCallback() {
        return applicationContext.getBean(
                com.lautung.lingshu.oa.hr.approval.HrTransferApprovalCallback.class);
    }

    private BusinessApprovalCallback hrResignCallback() {
        return applicationContext.getBean(
                com.lautung.lingshu.oa.hr.approval.HrResignApprovalCallback.class);
    }

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    private long processIdOf(String businessType, long businessId) {
        return jdbcTemplate.queryForObject("SELECT id FROM oa_process WHERE business_type = ? "
                + "AND business_id = ?", Long.class, businessType, businessId);
    }

    private void decide(long processId, int status) {
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
        String taskId = taskService.createTaskQuery().processInstanceId(instanceId)
                .singleResult().getId();
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(taskId);
        vo.setStatus(status);
        approval.approve(approverUser(), vo);
    }

    private SysUser approverUser() {
        SysUser user = new SysUser();
        user.setId(APPROVER);
        user.setUsername("t379-approver");
        user.setName("审批人");
        return user;
    }

    private SysUser operatorUser() {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setName("admin");
        return user;
    }

    // ------------------------------------------------------------ 模板/映射夹具

    private void seedMapping(String businessType) {
        seedMapping(businessType, 1L);
    }

    private void seedMapping(String businessType, long templateId) {
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?", businessType);
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES (?, ?)", businessType, templateId);
    }

    private void ensureResignTemplate() {
        if (count("SELECT COUNT(*) FROM oa_process_template WHERE id = " + RESIGN_TEMPLATE_ID) > 0) {
            return;
        }
        jdbcTemplate.update("INSERT INTO oa_process_template_def "
                + "(id, name, process_type_id, purpose, business_type, enabled, is_deleted) "
                + "VALUES (?, 't379离职审批', 1, 'BUSINESS', 'hr.resign', 1, 0)",
                RESIGN_TEMPLATE_ID);
        jdbcTemplate.update("INSERT INTO oa_process_template "
                + "(id, name, process_type_id, status, template_id, version_no, process_source, is_deleted) "
                + "VALUES (?, 't379离职审批', 1, 0, ?, 1, 'UPLOAD', 0)",
                RESIGN_TEMPLATE_ID, RESIGN_TEMPLATE_ID);
    }

    private void publishTemplate(long versionId, String businessType) throws IOException {
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id = ?",
                versionId);
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = ?", versionId);
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', business_type = ? "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = ?)",
                businessType, versionId);
        ProcessTemplate template = approvalTemplate.read(versionId);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "hrApply.zip", "application/zip", bpmnZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    private static byte[] bpmnZip() throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://www.activiti.org/processdef">
                  <process id="hrApply" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approve" name="审批" activiti:assignee="t379-approver"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approve"/>
                    <sequenceFlow id="flow2" sourceRef="approve" targetRef="end"/>
                  </process>
                </definitions>
                """;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("hrApply.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------ 夹具

    private void resetFixtures() {
        String employees = "(SELECT id FROM hr_employee WHERE employee_no LIKE 'T379%')";
        jdbcTemplate.update("DELETE FROM hr_employee_change WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_employee_contract WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_transfer WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_resign WHERE employee_id IN " + employees);
        jdbcTemplate.update("DELETE FROM hr_employee WHERE employee_no LIKE 'T379%'");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type IN ('hr.transfer','hr.resign'))");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type IN "
                + "('hr.transfer','hr.resign')");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type IN "
                + "('hr.transfer','hr.resign')");
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't379%')");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN "
                + "(SELECT id FROM sys_user WHERE username LIKE 't379%')");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't379%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 3790 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 3790 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 3790 AND 3799");
        jdbcTemplate.update("DELETE FROM sys_post WHERE post_code LIKE 't379%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE name LIKE 'T379%'");
        // 逐测恢复可能被改动的字典行。
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'hr_resign_reason'");
    }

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
                    + "is_deleted) VALUES (?, ?, ?, 1, 1, 0)", id, "t379_" + id, name);
        }
    }

    private long insertUser(long id, String username, String name, Long deptId, int status) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, phone, dept_id, "
                + "status, token_version, is_deleted) VALUES (?, ?, '', ?, '13800003790', ?, ?, 0, 0)",
                id, username, name, deptId, status);
        return id;
    }

    private long insertEmployee(String employeeNo, Long userId, String name, long deptId,
                                long postId) {
        jdbcTemplate.update("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, "
                        + "dept_id, post_id, hire_date, status, is_deleted) "
                        + "VALUES (?, ?, ?, '13800003700', 0, ?, ?, ?, 1, 0)",
                employeeNo, userId, name, deptId, postId, today.minusDays(30));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM hr_employee WHERE employee_no = ? AND is_deleted = 0",
                Long.class, employeeNo);
    }

    /** 直插一条异动行：只测台账读面（写面由调岗/离职回调覆盖）。 */
    private long insertChange(long changeId, String employeeNo, long oldDeptId, long deptId,
                              int changeType, LocalDate effectiveDate) {
        long employeeId = insertEmployee(employeeNo, null, employeeNo, deptId, POST_PRIMARY);
        jdbcTemplate.update("INSERT INTO hr_employee_change (id, employee_id, change_type, "
                        + "old_dept_id, dept_id, old_post_id, post_id, effective_date, "
                        + "operator_user_id, is_deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 0)",
                changeId, employeeId, changeType, oldDeptId, deptId, POST_PRIMARY, POST_PRIMARY,
                effectiveDate);
        return changeId;
    }

    private void insertRole(long id, int dataScope, long... customDepts) {
        insertRole(id, dataScope, true, customDepts);
    }

    private void insertRole(long id, int dataScope, boolean grantHrPages, long... customDepts) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", id, "t379角色" + id, "t379_role_" + id, dataScope);
        for (long deptId : customDepts) {
            jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) "
                    + "VALUES (?, ?, 0)", id, deptId);
        }
        if (!grantHrPages) {
            return;
        }
        for (String page : new String[] {EMPLOYEE_PAGE, CHANGE_PAGE}) {
            Long menuId = jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                    Long.class, page);
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) "
                    + "VALUES (?, ?, 0)", id, menuId);
        }
    }

    private void grantButton(long roleId, String perms) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                Long.class, perms);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) "
                + "VALUES (?, ?, 0)", roleId, menuId);
    }

    private void grantPageOnly(long roleId) {
        grantPage(roleId, EMPLOYEE_PAGE);
    }

    private void grantPage(long roleId, String page) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                Long.class, page);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) "
                + "VALUES (?, ?, 0)", roleId, menuId);
    }

    private void grantRoleTo(long roleId, long userId) {
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) "
                + "VALUES (?, ?, 0)", userId, roleId);
    }

    private int count(String sql) {
        Integer result = jdbcTemplate.queryForObject(sql, Integer.class);
        return result == null ? 0 : result;
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }
}
