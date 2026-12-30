package com.lautung.lingshu.oa.expense;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.approval.ExpenseClaimApprovalCallback;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #385 的报销审批闭环合同：提交校验留草稿、状态 CAS 并发防重、同键重放、三态回调与幂等/异值
 * 回滚，以及「提交生成独立 process 附件快照 → 拒绝后改单重提 → 旧审批旧快照不变」的隔离。
 *
 * <p>真实发布模板与 {@code oa_business_template('expense.claim')} 映射在本类 setUp 里种；
 * BPMN 用现有两节点审批夹具（第一节点 DEPT_LEADER 语义由引擎解析，测试直接操作任务）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
class ExpenseApprovalContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private AttachmentMapper attachmentMapper;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ExpenseClaimApprovalCallback expenseCallback;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void reset() throws IOException {
        clearEngineInstances();
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        jdbcTemplate.update("DELETE FROM oa_business_template");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN ('alice', 'lisi', 'zhangsan')");
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
        deployPublishedTemplate();
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', business_type = ? "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = 1)",
                ExpenseBusinessTypes.CLAIM);
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES (?, 1)", ExpenseBusinessTypes.CLAIM);
    }

    @AfterEach
    void cleanup() {
                FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
jdbcTemplate.update("DELETE FROM oa_business_template");
        loginClear();
    }

    @Test
    void submitRejectsEmptyItemsMissingReasonAndMissingMappingButKeepsDraft() throws Exception {
        String aliceToken = loginToken("alice");

        // 无事由。
        long noReason = createClaim(aliceToken, null, itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + noReason + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("k-no-reason")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销事由不能为空"));
        assertEquals(0, statusOf(noReason));

        // 空明细：直接造一张无明细的草稿（save 端到端不接受空明细，这里走 DB 造）。
        long noItems = insertClaim(2L, "某事由", 0, 0);
        mockMvc.perform(post("/admin/expense/my/" + noItems + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("k-no-items")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("至少需要一条费用明细"));

        // 超过 50 条。
        long manyItems = insertClaim(2L, "超条", 0, 0);
        for (int i = 0; i < 51; i++) {
            jdbcTemplate.update("INSERT INTO expense_claim_item "
                            + "(claim_id, expense_date, expense_type, amount, sort_no, is_deleted) "
                            + "VALUES (?, ?, '1', 1.00, ?, 0)", manyItems, today(), i);
        }
        mockMvc.perform(post("/admin/expense/my/" + manyItems + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("k-many")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("费用明细不能超过 50 条"));

        // 模板映射缺失。
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?",
                ExpenseBusinessTypes.CLAIM);
        long okClaim = createClaim(aliceToken, "正常", itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + okClaim + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("k-no-map")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该业务类型未配置审批模板，不能发起"));
        assertEquals(0, statusOf(okClaim), "映射缺失时必须留在草稿");
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process"));
    }

    @Test
    void submitStartsApprovalSnapshotsInvoiceAttachmentsAndReplaysTheSameKey() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaimWithInvoice(aliceToken);
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, claimId);
        long attachmentId = uploadInvoiceAttachment(aliceToken, invoiceId, "receipt.pdf", 33);
        Attachment business = attachmentMapper.selectById(attachmentId);

        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("submit-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.deptId").value(100))
                .andExpect(jsonPath("$.data.totalAmount").value(10.00));

        // 同一幂等键重放：返回原审批、不新增 process 行。
        long before = count("SELECT COUNT(*) FROM oa_process");
        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("submit-1")))
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(before, count("SELECT COUNT(*) FROM oa_process"));

        // 审批已持有独立的快照附件（新 storage_id/object_key，业务键留空）。
        Attachment snapshot = attachmentMapper.selectList(null).stream()
                .filter(row -> row.getProcessId() != null)
                .findFirst()
                .orElseThrow();
        assertNotEquals(business.getStorageId(), snapshot.getStorageId());
        assertNotEquals(business.getObjectKey(), snapshot.getObjectKey());
        assertEquals(null, snapshot.getBusinessType());
        assertTrue(objectStore.contains(snapshot.getObjectKey()));

        // 业务侧附件行不动。
        assertEquals(ExpenseBusinessTypes.INVOICE_ATTACHMENT,
                attachmentMapper.selectById(attachmentId).getBusinessType());
    }

    @Test
    void threeStateCallbackWritesStatusAndResubmitKeepsOldSnapshotIntact() throws Exception {
        String aliceToken = loginToken("alice");
        String approverToken = loginToken("zhangsan");
        String secondApproverToken = loginToken("lisi");
        long claimId = createClaimWithInvoice(aliceToken);
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, claimId);
        long attachmentId = uploadInvoiceAttachment(aliceToken, invoiceId, "v1.pdf", 20);

        long firstProcessId = submitAndGetProcessId(aliceToken, claimId, "round-1");
        Attachment firstSnapshot = processAttachments(firstProcessId).get(0);
        String firstSnapshotKey = firstSnapshot.getObjectKey();

        // 审批人拒绝 → -1。
        approveTask(approverToken, firstProcessId, -1);
        assertEquals(-1, statusOf(claimId));

        // 改单（换发票文件）并重提：新审批持有新快照，旧审批旧快照原样。
        jdbcTemplate.update("UPDATE oa_attachment SET status = 'DELETED' WHERE id = ?", attachmentId);
        long attachment2 = uploadInvoiceAttachment(aliceToken, invoiceId, "v2.pdf", 21);
        long secondProcessId = submitAndGetProcessId(aliceToken, claimId, "round-2");
        assertNotEquals(firstProcessId, secondProcessId);
        Attachment secondSnapshot = processAttachments(secondProcessId).get(0);
        assertNotEquals(firstSnapshotKey, secondSnapshot.getObjectKey());

        // 旧审批的快照行仍指向旧对象、未变。
        Attachment reloadedFirst = attachmentMapper.selectById(firstSnapshot.getId());
        assertEquals(firstSnapshotKey, reloadedFirst.getObjectKey());
        assertTrue(objectStore.contains(firstSnapshotKey));

        // 第二轮：一审通过 → 仍在审批中，二审通过 → 2（BPMN 是两节点线性）。
        approveTask(approverToken, secondProcessId, 1);
        assertEquals(1, statusOf(claimId));
        approveTask(secondApproverToken, secondProcessId, 1);
        assertEquals(2, statusOf(claimId));

        // 通过后不可重提。
        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("round-3")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据已通过，不能重新提交"));
    }

    /** 提交与终态回写的 CAS wrapper 更新都必须刷新 {@code update_time}（#504，低 228-3 报销）。 */
    @Test
    void submitAndTerminalCallbacksRefreshClaimUpdateTime() throws Exception {
        String aliceToken = loginToken("alice");
        String approverToken = loginToken("zhangsan");
        long claimId = createClaim(aliceToken, "时间刷新", itemBody(today(), "1", "10.00"));
        Timestamp old = Timestamp.valueOf("2020-01-01 00:00:00");
        jdbcTemplate.update("UPDATE expense_claim SET update_time = ? WHERE id = ?", old, claimId);

        long processId = submitAndGetProcessId(aliceToken, claimId, "time-1");
        Timestamp afterSubmit = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim WHERE id = ?", Timestamp.class, claimId);
        assertTrue(afterSubmit != null && afterSubmit.after(old),
                "提交 CAS 必须刷新 expense_claim.update_time");

        jdbcTemplate.update("UPDATE expense_claim SET update_time = ? WHERE id = ?", old, claimId);
        approveTask(approverToken, processId, -1);
        Timestamp afterReject = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim WHERE id = ?", Timestamp.class, claimId);
        assertTrue(afterReject != null && afterReject.after(old),
                "终态 CAS 必须刷新 expense_claim.update_time");
    }

    @Test
    void withdrawCallbackMarksWithdrawnAndAllowsResubmit() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, "撤回单", itemBody(today(), "1", "5.00"));
        long processId = submitAndGetProcessId(aliceToken, claimId, "w-1");

        // 直接走 ApprovalWriter.withdraw（等价申请人撤回）。
        autowiredWithdraw(processId);

        assertEquals(-2, statusOf(claimId), "回调后单据应为已撤回");
        // 撤回后可再提交（同单）。
        long again = submitAndGetProcessId(aliceToken, claimId, "w-2");
        assertNotEquals(processId, again);
    }

    @Test
    void repeatedSameTerminalCallbackIsNoOpAndConflictingCallbackIsRejected() throws Exception {
        long claimId = insertClaim(2L, "终态幂等", 1, 0);

        runTerminal(claimId, BusinessApprovalOutcome.APPROVED);
        assertEquals(2, statusOf(claimId));

        // 同值重复送达 = no-op：不抛错也不重复写。
        runTerminal(claimId, BusinessApprovalOutcome.APPROVED);
        assertEquals(2, statusOf(claimId));

        // 异值终态 = 201「报销单终态冲突」，已通过终态不被回滚。
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> runTerminal(claimId, BusinessApprovalOutcome.REJECTED));
        assertEquals(201, conflict.getCode());
        assertEquals("报销单终态冲突", conflict.getMessage());
        assertEquals(2, statusOf(claimId));
    }

    @Test
    void concurrentIdenticalTerminalCallbacksAreIdempotent() throws Exception {
        // 重复同值终态回调并发到达：行锁串行化后，后到者 CAS 0 行或锁定重读看到同终态即 no-op。
        // H2 跑在 READ COMMITTED，只能证明行锁串行化与幂等；InnoDB REPEATABLE READ 下的旧
        // Read View 由 ExpenseDocumentLifecycleTest 钉住（settle 首条查询与 CAS 0 行后均锁定读）。
        long claimId = insertClaim(2L, "并发终态", 1, 0);

        List<Throwable> errors = runConcurrentTerminals(claimId,
                List.of(BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.APPROVED));

        for (Throwable err : errors) {
            assertEquals(null, err, () -> "重复通过回调必须幂等成功: " + err);
        }
        assertEquals(2, statusOf(claimId));
    }

    @Test
    void concurrentConflictingTerminalCallbacksHaveExactlyOneWinner() throws Exception {
        long claimId = insertClaim(2L, "并发终态冲突", 1, 0);

        List<Throwable> errors = runConcurrentTerminals(claimId,
                List.of(BusinessApprovalOutcome.APPROVED, BusinessApprovalOutcome.REJECTED));

        int succeeded = 0;
        int conflicted = 0;
        for (Throwable err : errors) {
            if (err == null) {
                succeeded++;
            } else if (err instanceof BusinessException be && be.getCode() == 201
                    && "报销单终态冲突".equals(be.getMessage())) {
                conflicted++;
            } else {
                throw new AssertionError("意外异常", err);
            }
        }
        assertEquals(1, succeeded);
        assertEquals(1, conflicted);
        int status = statusOf(claimId);
        assertTrue(status == 2 || status == -1, "终态必须是获胜回调的目标状态");
    }

    @Test
    void terminalSettleFirstReadBlocksOnClaimRowLockWithForUpdate() throws Exception {
        // H2 是 READ COMMITTED，无法复现 InnoDB 旧 Read View；按住单头行锁钉住阻塞语句形态，
        // 防止 settle 首条查询退化为普通 SELECT（那样会先成功读旧值，阻塞落在 UPDATE 上）。
        long claimId = insertClaim(2L, "锁行终态", 1, 0);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Throwable callbackError = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "expense_claim", claimId, "并发回调",
                () -> {
                    try {
                        transaction.executeWithoutResult(status ->
                                expenseCallback.onTerminal(claimId, BusinessApprovalOutcome.APPROVED));
                        return null;
                    } catch (Throwable ex) {
                        return ex;
                    }
                });

        assertNull(callbackError);
        assertEquals(2, statusOf(claimId));
    }

    @Test
    void concurrentSubmitsUnderClaimRowLockAllowExactlyOneWinner() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, "并发提交", itemBody(today(), "1", "10.00"));
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            String key = "submit-race-" + attempt;
            actions.add(() -> {
                try {
                    bodies[slot] = mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                                    .header("token", aliceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(submitBody(key)))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrentlyUnderRowLock(
                jdbcTemplate, transactionManager, "expense_claim", claimId, actions);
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
                assertEquals("单据状态已变化，请刷新后重试", JsonPath.read(body, "$.message"));
                rejected++;
            }
        }
        assertEquals(1, submitted, "同一报销单只能有一次提交成功");
        assertEquals(1, rejected, "并发后到者必须收到命名 201");
        assertEquals(1, statusOf(claimId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id = " + claimId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'expense.claim' AND business_id = "
                + claimId + ")"));
    }

    // ------------------------------------------------------------------
    // A08：模板用途与业务发起入口隔离（#567）
    // ------------------------------------------------------------------

    @Test
    void a08SwitchingExpenseBindingKeepsOldTemplateOutOfGenericStartAndRejectsOldLinkAndDirectStart()
            throws Exception {
        String aliceToken = loginToken("alice");
        ProcessTemplate replacement = createPublishedTemplate(
                "新版报销审批", ApprovalTemplateSupport.用途_业务, ExpenseBusinessTypes.CLAIM);
        processTemplateService.bindBusinessTemplate(ExpenseBusinessTypes.CLAIM, replacement.getTemplateId());

        // 换绑后原业务模板用途保持 BUSINESS，旧模板与新模板都不进入通用发起清单。
        assertEquals(ApprovalTemplateSupport.用途_业务,
                approvalTemplate.read(1L).getTemplatePurpose());
        List<Number> startableIds = startableVersionIds(aliceToken);
        assertTrue(startableIds.stream().noneMatch(id -> id.longValue() == 1L),
                "换绑后旧业务模板不得进入通用发起清单");
        assertTrue(startableIds.stream().noneMatch(id -> id.longValue() == replacement.getId()),
                "业务模板不得进入通用发起清单");

        // 旧链接明确显示不可发起（旧发起页据此阻断）。
        mockMvc.perform(get("/admin/process/getProcessTemplate/1").header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.availableForInitiation").value(false))
                .andExpect(jsonPath("$.data.availabilityMessage").value("业务单据请从业务页发起"));

        // 直接请求旧模板发起：服务端拒绝且不落审批行。
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":1,\"processTypeId\":1,"
                                + "\"formValues\":\"{\\\"formData\\\":{},\\\"formShowData\\\":{}}\","
                                + "\"idempotencyKey\":\"a08-old-template\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("业务单据请从业务页发起"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process"));

        // 正常报销提交走换绑后的新模板。
        long claimId = createClaim(aliceToken, "换绑后报销", itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("a08-switch-submit")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        assertEquals(replacement.getId(), jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE business_type = 'expense.claim' "
                        + "AND business_id = ?", Long.class, claimId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                + "AND business_id = " + claimId));
    }

    @Test
    void a08MissingBindingAndTamperedPurposeMismatchRejectExpenseSubmissionWithoutPersistence()
            throws Exception {
        String aliceToken = loginToken("alice");

        // 无有效绑定：明确拒绝，报销单留草稿，不落审批。
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?",
                ExpenseBusinessTypes.CLAIM);
        long unmapped = createClaim(aliceToken, "无绑定报销", itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + unmapped + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("a08-no-binding")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该业务类型未配置审批模板，不能发起"));
        assertEquals(0, statusOf(unmapped));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process"));

        // 绑定被篡改为通用模板：业务发起必须按用途不符拒绝。
        ProcessTemplate general = createPublishedTemplate(
                "通用审批模板", ApprovalTemplateSupport.用途_通用, null);
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?",
                ExpenseBusinessTypes.CLAIM);
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES (?, ?)", ExpenseBusinessTypes.CLAIM, general.getTemplateId());
        long wrongPurpose = createClaim(aliceToken, "用途不符报销", itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + wrongPurpose + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("a08-wrong-purpose")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("业务模板用途不符，不能发起"));
        assertEquals(0, statusOf(wrongPurpose));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process"));

        // 绑定被篡改为另一业务类型的业务模板：按业务类型不匹配拒绝。
        ProcessTemplate otherBusiness = createPublishedTemplate(
                "请假业务模板", ApprovalTemplateSupport.用途_业务, "attendance.leave");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?",
                ExpenseBusinessTypes.CLAIM);
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES (?, ?)", ExpenseBusinessTypes.CLAIM, otherBusiness.getTemplateId());
        long wrongType = createClaim(aliceToken, "业务类型不符报销", itemBody(today(), "1", "10.00"));
        mockMvc.perform(post("/admin/expense/my/" + wrongType + "/submit")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody("a08-wrong-type")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("业务模板与业务类型不匹配，不能发起"));
        assertEquals(0, statusOf(wrongType));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process"));
    }

    // ------------------------------------------------------------------
    // A06：版本切换后新申请与拒绝/撤回重提使用新版（#569）
    // ------------------------------------------------------------------

    @Test
    void a06ResubmitAfterRejectUsesCurrentPublishedRevisionAndKeepsOldProcessOnOldVersion()
            throws Exception {
        String aliceToken = loginToken("alice");
        String approverToken = loginToken("zhangsan");
        long claimId = createClaim(aliceToken, "版本切换报销", itemBody(today(), "1", "10.00"));

        // V1 提交并拒绝。
        long firstProcessId = submitAndGetProcessId(aliceToken, claimId, "a06-v1-submit");
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, firstProcessId));
        approveTask(approverToken, firstProcessId, -1);
        assertEquals(-1, statusOf(claimId));

        // 基于 V1 创建修订并发布 V2：业务绑定仍指向模板层，发起应取当前生效版本 V2。
        Long templateId = approvalTemplate.read(1L).getTemplateId();
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        approvalTemplate.publish(revision.getId(), approvalTemplate.read(revision.getId()).getRevision());
        assertEquals(revision.getId(), jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId));

        // 拒绝后重提：新审批绑定 V2；旧审批仍绑定 V1 且保持原状态。
        long secondProcessId = submitAndGetProcessId(aliceToken, claimId, "a06-v2-resubmit");
        assertEquals(revision.getId(), jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, secondProcessId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, firstProcessId));
        assertEquals(-1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, firstProcessId));

        // 撤回后重提同样使用当前生效版本 V2。
        autowiredWithdraw(secondProcessId);
        assertEquals(-2, statusOf(claimId));
        long thirdProcessId = submitAndGetProcessId(aliceToken, claimId, "a06-v2-withdraw-resubmit");
        assertEquals(revision.getId(), jdbcTemplate.queryForObject(
                "SELECT process_template_id FROM oa_process WHERE id = ?", Long.class, thirdProcessId));
        assertEquals(revision.getId(), approvalTemplate.resolveForBusinessInitiation(
                ExpenseBusinessTypes.CLAIM, templateId).template().getId());
    }

    private ProcessTemplate createPublishedTemplate(String name, String purpose, String businessType)
            throws IOException {
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalTwoStep.zip", "application/zip", approvalTwoStepZip()));
        ProcessTemplate template = new ProcessTemplate();
        template.setName(name);
        template.setProcessTypeId(1L);
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        template.setTemplatePurpose(purpose);
        template.setTemplateBusinessType(businessType);
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
        return template;
    }

    private List<Number> startableVersionIds(String token) throws Exception {
        String response = mockMvc.perform(get("/admin/process/findStartable").header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(response, "$.data[*].processTemplateList[*].id");
        return ids == null ? List.of() : ids;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    @Autowired
    private com.lautung.lingshu.oa.process.approval.ApprovalWriter approvalWriter;

    private void autowiredWithdraw(long processId) {
        com.lautung.lingshu.oa.model.system.SysUser alice =
                new com.lautung.lingshu.oa.model.system.SysUser();
        alice.setId(2L);
        alice.setUsername("alice");
        approvalWriter.withdraw(alice, processId);
    }

    private void runTerminal(long claimId, BusinessApprovalOutcome outcome) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                expenseCallback.onTerminal(claimId, outcome));
    }

    private List<Throwable> runConcurrentTerminals(long claimId,
                                                   List<BusinessApprovalOutcome> outcomes)
            throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        List<Runnable> actions = outcomes.stream()
                .map(outcome -> (Runnable) () -> transaction.executeWithoutResult(status ->
                        expenseCallback.onTerminal(claimId, outcome)))
                .toList();
        return ConcurrencyContractSupport.runConcurrent(actions);
    }

    private long submitAndGetProcessId(String token, long claimId, String key) throws Exception {
        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody(key)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        Long processId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process WHERE business_type = 'expense.claim' "
                        + "AND business_id = ?", Long.class, claimId);
        assertNotNull(processId);
        return processId;
    }

    private List<Attachment> processAttachments(long processId) {
        return attachmentMapper.selectList(null).stream()
                .filter(row -> row.getProcessId() != null && row.getProcessId().equals(processId))
                .toList();
    }

    private void approveTask(String token, long processId, int status) throws Exception {
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = " + processId, String.class);
        String taskId = taskService.createTaskQuery().processInstanceId(instanceId).singleResult().getId();
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "processId", processId,
                                "taskId", taskId,
                                "status", status))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private long createClaim(String token, String reason, String items) throws Exception {
        String body = "{\"reason\":" + (reason == null ? "null" : "\"" + reason + "\"")
                + ",\"items\":" + items + ",\"invoices\":[]}";
        String response = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.data.id")).longValue();
    }

    private long createClaimWithInvoice(String token) throws Exception {
        String body = "{\"reason\":\"带票\",\"items\":["
                + "{\"expenseDate\":\"" + today() + "\",\"expenseType\":\"1\",\"amount\":10.00,"
                + "\"invoiceRef\":0}],\"invoices\":[{\"invoiceNo\":\"INV-1\",\"amount\":10.00}]}";
        String response = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.data.id")).longValue();
    }

    private long insertClaim(long applicantId, String reason, int status, int payStatus) {
        jdbcTemplate.update("INSERT INTO expense_claim "
                        + "(applicant_id, dept_id, reason, total_amount, status, pay_status, is_deleted) "
                        + "VALUES (?, 100, ?, 0.00, ?, ?, 0)",
                applicantId, reason, status, payStatus);
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM expense_claim", Long.class);
    }

    private long uploadInvoiceAttachment(String token, long invoiceId, String fileName, long size)
            throws Exception {
        String response = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessType\":\"expense.invoice\",\"businessId\":" + invoiceId
                                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\","
                                + "\"sizeBytes\":" + size + "}"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        long attachmentId = ((Number) JsonPath.read(response, "$.data.attachmentId")).longValue();
        Attachment attachment = attachmentMapper.selectById(attachmentId);
        objectStore.put(attachment.getObjectKey(), size, "application/pdf");
        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete").header("token", token))
                .andExpect(jsonPath("$.code").value(200));
        return attachmentId;
    }

    private static String itemBody(String date, String type, String amount) {
        return "[{\"expenseDate\":\"" + date + "\",\"expenseType\":\"" + type + "\",\"amount\":"
                + amount + "}]";
    }

    private static String submitBody(String key) {
        return "{\"idempotencyKey\":\"" + key + "\"}";
    }

    private static String today() {
        return java.time.LocalDate.now().toString();
    }

    private int statusOf(long claimId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM expense_claim WHERE id = " + claimId, Integer.class);
        return status == null ? -99 : status;
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private String loginToken(String username) throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(loginBody, "$.data.token");
    }

    private void loginClear() {
        com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper.removeUserId();
        com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper.removeUsername();
    }

    private void deployPublishedTemplate() throws IOException {
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("approvalTwoStep").list()
                .forEach(definition -> repositoryService.deleteDeployment(definition.getDeploymentId(), true));
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        var template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalTwoStep.zip", "application/zip", approvalTwoStepZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    private void clearEngineInstances() {
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "expense-approval-reset"));
        historyService.createHistoricProcessInstanceQuery().list()
                .forEach(instance -> historyService.deleteHistoricProcessInstance(instance.getId()));
    }

    private static byte[] approvalTwoStepZip() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream bpmn = ExpenseApprovalContractTest.class.getClassLoader()
                     .getResourceAsStream("process/approval-two-step.bpmn20.xml");
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (bpmn == null) throw new IOException("审批合同 BPMN 不存在");
            zip.putNextEntry(new ZipEntry("approval-two-step.bpmn20.xml"));
            bpmn.transferTo(zip);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @TestConfiguration
    static class AttachmentObjectStoreTestConfiguration {
        @Bean
        @Primary
        TestAttachmentObjectStore testAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }

        @Bean
        @Primary
        RedisTemplate<String, String> redisTemplate() {
            return new InMemoryRedisTemplate();
        }
    }
}
