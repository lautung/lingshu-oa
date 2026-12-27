package com.lautung.lingshu.oa.expense;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.application.ExpenseSubmitSnapshot;
import com.lautung.lingshu.oa.expense.application.ExpenseSubmitter;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.QueryCountTestConfig;
import com.lautung.lingshu.oa.support.QueryCountTestConfig.QueryCounter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #384 的我的报销单合同：本人隔离、无部门拒绝、非草稿禁删、发票同单校验、服务端重算合计、
 * 删发票置空明细引用、删草稿软删附件并释放无引用 S3 对象，以及审批中禁止增删发票附件、
 * 非本人禁止上传与越权下载。
 *
 * <p>真迁移建好三张报销表、{@code expense_type} 字典与 {@code oa_attachment} 业务键列；
 * {@code alice/lisi} 账号由审批合同 schema 提供，本类在测试前给他们补 {@code dept_id}。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
@Import(QueryCountTestConfig.class)
class ExpenseClaimContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private AttachmentMapper attachmentMapper;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @Autowired
    private ExpenseSubmitter expenseSubmitter;

    @Autowired
    private QueryCounter queryCounter;

    @BeforeEach
    void reset() {
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        // 两个演示账号都归到演示部门 100（数据范围与部门快照需要）。
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN ('alice', 'lisi')");
        // 确保 expense_type 字典可用（真迁移已种；重放幂等）。
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
    }

    @Test
    void createsADraftWithServerRecomputedTotalAndDictionaryLabels() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("差旅报销", """
                [{"expenseDate":"%s","expenseType":"1","amount":120.50,"description":"高铁"},
                 {"expenseDate":"%s","expenseType":"3","amount":300.00}]
                """.formatted(today(), today()), "[]"));

        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.totalAmount").value(420.50))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].expenseTypeLabel").value("交通"))
                .andExpect(jsonPath("$.data.items[1].expenseTypeLabel").value("住宿"));
    }

    @Test
    void ignoresAClientSuppliedTotalAndRejectsInvalidAmountsAndFutureDates() throws Exception {
        String aliceToken = loginToken("alice");
        // 客户端伪造合计（请求里没有 totalAmount 字段，服务端只按明细重算）。
        long claimId = createClaim(aliceToken, claimBody("伪造合计", """
                [{"expenseDate":"%s","expenseType":"1","amount":10.00}]
                """.formatted(today()), "[]"));
        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.data.totalAmount").value(10.00));

        assertRejected(aliceToken, claimBody("零金额", """
                [{"expenseDate":"%s","expenseType":"1","amount":0}]
                """.formatted(today()), "[]"), "费用金额必须大于 0");
        assertRejected(aliceToken, claimBody("负金额", """
                [{"expenseDate":"%s","expenseType":"1","amount":-5}]
                """.formatted(today()), "[]"), "费用金额必须大于 0");
        assertRejected(aliceToken, claimBody("未来日期", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(tomorrow()), "[]"), "费用发生日期不能晚于今天");
        assertRejected(aliceToken, claimBody("非法类型", """
                [{"expenseDate":"%s","expenseType":"no-such-type","amount":5}]
                """.formatted(today()), "[]"), "费用类型不合法");
        assertRejected(aliceToken, claimBody("三位小数", """
                [{"expenseDate":"%s","expenseType":"1","amount":1.234}]
                """.formatted(today()), "[]"), "费用金额最多两位小数");
    }

    /**
     * 子 DTO 的 JSR-303 约束与服务层 validate 同文案（#503）：畸形载荷在控制器 @Valid 就拒绝，
     * 不进入服务、不碰库；跨字段/字典/未来日期仍由服务层给出同一套文案。
     */
    @Test
    void childDtoValidationMirrorsServiceRulesWithStableMessages() throws Exception {
        String aliceToken = loginToken("alice");

        assertRejected(aliceToken, claimBody("缺日期", """
                [{"expenseType":"1","amount":5}]
                """, "[]"), "费用发生日期不能为空");
        assertRejected(aliceToken, claimBody("缺金额", """
                [{"expenseDate":"%s","expenseType":"1"}]
                """.formatted(today()), "[]"), "费用金额必须大于 0");
        assertRejected(aliceToken, claimBody("零金额", """
                [{"expenseDate":"%s","expenseType":"1","amount":0}]
                """.formatted(today()), "[]"), "费用金额必须大于 0");
        assertRejected(aliceToken, claimBody("负金额", """
                [{"expenseDate":"%s","expenseType":"1","amount":-5}]
                """.formatted(today()), "[]"), "费用金额必须大于 0");
        assertRejected(aliceToken, claimBody("三位小数", """
                [{"expenseDate":"%s","expenseType":"1","amount":1.234}]
                """.formatted(today()), "[]"), "费用金额最多两位小数");
        assertRejected(aliceToken, claimBody("明细超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":1000000000000}]
                """.formatted(today()), "[]"), "费用金额超出上限");
        assertRejected(aliceToken, claimBody("明细20位超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":10000000000000000000}]
                """.formatted(today()), "[]"), "费用金额超出上限");
        assertRejected(aliceToken, claimBody("明细科学计数超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":1e20}]
                """.formatted(today()), "[]"), "费用金额超出上限");
        assertRejected(aliceToken, claimBody("明细超上限且三位小数", """
                [{"expenseDate":"%s","expenseType":"1","amount":1000000000000.123}]
                """.formatted(today()), "[]"), "费用金额超出上限");
        assertRejected(aliceToken, claimBody("说明过长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5,"description":"%s"}]
                """.formatted(today(), "a".repeat(256)), "[]"), "费用说明不能超过 255 个字符");
        assertRejected(aliceToken, claimBody("负发票下标", """
                [{"expenseDate":"%s","expenseType":"1","amount":5,"invoiceRef":-1}]
                """.formatted(today()), "[]"), "费用明细引用的发票不合法");

        assertRejected(aliceToken, claimBody("发票号过长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"invoiceNo":"%s"}]
                """.formatted("N".repeat(65))), "发票号不能超过 64 个字符");
        assertRejected(aliceToken, claimBody("发票号空白填充超长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"invoiceNo":"%s "}]
                """.formatted("N".repeat(64))), "发票号不能超过 64 个字符");
        assertRejected(aliceToken, claimBody("发票代码过长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"invoiceCode":"%s"}]
                """.formatted("C".repeat(65))), "发票代码不能超过 64 个字符");
        assertRejected(aliceToken, claimBody("发票代码空白填充超长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"invoiceCode":"%s "}]
                """.formatted("C".repeat(64))), "发票代码不能超过 64 个字符");
        assertRejected(aliceToken, claimBody("发票负金额", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":-0.01}]
                """), "发票金额不能为负数");
        assertRejected(aliceToken, claimBody("发票三位小数", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":1.234}]
                """), "发票金额最多两位小数");
        assertRejected(aliceToken, claimBody("发票超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":1000000000000}]
                """), "发票金额超出上限");
        assertRejected(aliceToken, claimBody("发票20位超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":10000000000000000000}]
                """), "发票金额超出上限");
        assertRejected(aliceToken, claimBody("发票科学计数超上限", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":1e20}]
                """), "发票金额超出上限");
        assertRejected(aliceToken, claimBody("发票超上限且三位小数", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"amount":1000000000000.123}]
                """), "发票金额超出上限");
        assertRejected(aliceToken, claimBody("发票备注过长", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), """
                [{"remark":"%s"}]
                """.formatted("R".repeat(256))), "发票备注不能超过 255 个字符");
    }

    /**
     * 发票可空字段显式清空（#503）：请求里带 id 的发票行按原列覆盖，invoiceNo/invoiceCode/
     * amount/invoiceDate/remark 都能置空并持久化；update_time 由公共字段 handler 刷新（ADR 0031）。
     */
    @Test
    void editingAnInvoiceCanClearItsNullableFields() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("清空发票", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00,"invoiceRef":0}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-CLEAR","invoiceCode":"CODE-CLEAR","amount":100.00,
                  "invoiceDate":"%s","remark":"待清空"}]
                """.formatted(today())));
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = " + claimId, Long.class);
        Timestamp oldUpdateTime = Timestamp.valueOf("2020-01-01 00:00:00");
        jdbcTemplate.update("UPDATE expense_invoice SET update_time = ? WHERE id = ?",
                oldUpdateTime, invoiceId);

        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "清空发票", """
                                [{"expenseDate":"%s","expenseType":"1","amount":80.00,"invoiceRef":0}]
                                """.formatted(today()), """
                                [{"id":%d}]
                                """.formatted(invoiceId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.invoices.length()").value(1))
                .andExpect(jsonPath("$.data.invoices[0].id").value(invoiceId))
                .andExpect(jsonPath("$.data.items[0].invoiceId").value(invoiceId));

        assertEquals(1L, count("SELECT COUNT(*) FROM expense_invoice WHERE id = " + invoiceId
                + " AND is_deleted = 0 AND invoice_no IS NULL AND invoice_code IS NULL "
                + "AND amount IS NULL AND invoice_date IS NULL AND remark IS NULL"));
        assertEquals(1L, count("SELECT COUNT(*) FROM expense_invoice WHERE id = " + invoiceId
                + " AND update_time > '2020-01-01 00:00:00'"));
    }

    /**
     * 更新草稿先校验后取单头行锁（#503）：另一个事务占着单头行锁时，畸形载荷仍应立即
     * 返回 201 校验文案，不能先等锁再校验。未来日期由服务层校验（DTO 不拦），字典读也发生在
     * 事务外；事务内首条 DB 语句仍是 requireOwnForUpdate（#398）。
     */
    @Test
    void invalidUpdateIsRejectedBeforeTakingTheClaimRowLock() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("锁外校验", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), "[]"));

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> occupier = executor.submit(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    jdbcTemplate.queryForObject(
                            "SELECT id FROM expense_claim WHERE id = ? FOR UPDATE",
                            Long.class, claimId);
                    locked.countDown();
                    await(release);
                }));
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            mockMvc.perform(put("/admin/expense/my/update")
                            .header("token", aliceToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(updateBodyWithItems(claimId, "畸形载荷", """
                                    [{"expenseDate":"%s","expenseType":"1","amount":5}]
                                    """.formatted(tomorrow()), "[]")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(201))
                    .andExpect(jsonPath("$.message").value("费用发生日期不能晚于今天"));
            // 未拿锁也没有写入：事由保持原值。
            assertEquals("锁外校验", jdbcTemplate.queryForObject(
                    "SELECT reason FROM expense_claim WHERE id = ?", String.class, claimId));
        } finally {
            release.countDown();
            occupier.get(10, TimeUnit.SECONDS);
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void applicantWithoutDepartmentIsRejected() throws Exception {
        String lisiToken = loginToken("lisi");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = NULL WHERE username = 'lisi'");
        mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody("无部门", """
                                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                                """.formatted(today()), "[]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("申请人没有所属部门，不能保存报销单"));
    }

    @Test
    void oneApplicantCannotReadOrWriteAnotherApplicantsClaim() throws Exception {
        String aliceToken = loginToken("alice");
        String lisiToken = loginToken("lisi");
        long claimId = createClaim(aliceToken, claimBody("本人单", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), "[]"));

        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", lisiToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody(claimId, "越权改")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(delete("/admin/expense/my/remove/" + claimId).header("token", lisiToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));

        // 本人列表只出现自己的单。
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", lisiToken))
                .andExpect(jsonPath("$.data.records.length()").value(0));
    }

    @Test
    void invoiceReferenceMustBelongToTheSameClaimAndDeletingAnInvoiceClearsItemReference()
            throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("带票", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00,"invoiceRef":0}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-1","amount":100.00}]
                """));

        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.data.invoices.length()").value(1))
                .andExpect(jsonPath("$.data.invoiceTotal").value(100.00))
                .andExpect(jsonPath("$.data.items[0].invoiceId").value(
                        org.hamcrest.Matchers.notNullValue()));

        // 明细引用不存在的发票下标 → 201。
        assertRejected(aliceToken, claimBody("坏引用", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00,"invoiceRef":3}]
                """.formatted(today()), "[]"), "费用明细引用的发票不合法");

        // 编辑时去掉发票：明细的 invoiceId 必须置空。
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = " + claimId, Long.class);
        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "带票改无票", """
                                [{"expenseDate":"%s","expenseType":"1","amount":100.00}]
                                """.formatted(today()), "[]")))
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(0L, count("SELECT COUNT(*) FROM expense_claim_item "
                + "WHERE claim_id = " + claimId + " AND invoice_id IS NOT NULL"));
        assertEquals(0L, count("SELECT COUNT(*) FROM expense_invoice "
                + "WHERE id = " + invoiceId + " AND is_deleted = 0"));
    }

    @Test
    void onlyDraftsAreDeletableAndDraftDeletionCascadesAttachments() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("可删草稿", """
                [{"expenseDate":"%s","expenseType":"1","amount":50.00}]
                """.formatted(today()), "[]"));
        // 审批中（status = 1）不可删。
        jdbcTemplate.update("UPDATE expense_claim SET status = 1 WHERE id = " + claimId);
        mockMvc.perform(delete("/admin/expense/my/remove/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅草稿状态的报销单允许删除"));
        jdbcTemplate.update("UPDATE expense_claim SET status = 0 WHERE id = " + claimId);

        // 给这张单的一张发票挂一个业务附件，再删草稿，附件行与对象都应清理。
        long invoiceId = insertInvoice(claimId, "INV-CASCADE");
        long attachmentId = insertInvoiceAttachment(aliceToken, invoiceId, "receipt.pdf", 20);
        String objectKey = attachmentMapper.selectById(attachmentId).getObjectKey();
        assertTrue(objectStore.contains(objectKey));

        mockMvc.perform(delete("/admin/expense/my/remove/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(0L, count("SELECT COUNT(*) FROM expense_claim WHERE id = " + claimId
                + " AND is_deleted = 0"));
        assertEquals(0L, count("SELECT COUNT(*) FROM expense_claim_item WHERE claim_id = "
                + claimId + " AND is_deleted = 0"));
        assertEquals(0L, count("SELECT COUNT(*) FROM expense_invoice WHERE claim_id = "
                + claimId + " AND is_deleted = 0"));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(attachmentId).getStatus());
        assertFalse(objectStore.contains(objectKey));
    }

    @Test
    void invoiceAttachmentUploadIsBlockedWhileClaimIsInApproval() throws Exception {
        String aliceToken = loginToken("alice");
        String lisiToken = loginToken("lisi");
        long claimId = createClaim(aliceToken, claimBody("冻结票", """
                [{"expenseDate":"%s","expenseType":"1","amount":10.00}]
                """.formatted(today()), "[]"));
        long invoiceId = insertInvoice(claimId, "INV-FROZEN-2");

        // 审批中：本人也不能上传发票附件。
        jdbcTemplate.update("UPDATE expense_claim SET status = 1 WHERE id = " + claimId);
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(invoiceId, "frozen.pdf", 10)))
                .andExpect(jsonPath("$.code").value(205));

        // 非本人（lisi）在草稿态也不能上传。
        jdbcTemplate.update("UPDATE expense_claim SET status = 0 WHERE id = " + claimId);
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(invoiceId, "other.pdf", 10)))
                .andExpect(jsonPath("$.code").value(205));

        // 非本人且不在数据范围：越权下载被拒。
        long attachmentId = insertInvoiceAttachment(aliceToken, invoiceId, "mine.pdf", 12);
        mockMvc.perform(post("/admin/attachments/businesses/expense.invoice/" + invoiceId
                        + "/" + attachmentId + "/download-url").header("token", lisiToken))
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/attachments/businesses/expense.invoice/" + invoiceId
                        + "/" + attachmentId + "/download-url").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200));
    }

    /**
     * 详情路由必须带数字约束（#388 接口套件 K1）：{@code GET .../my/save} 若被
     * {@code @GetMapping("{id}")} 匹配成 id="save"，Long 转换失败会落到全局异常处理，
     * 返回 200 失败信封而不是 POST-only 端点该有的容器级 405。
     */
    @Test
    void getOnThePostOnlySaveEndpointIsAContainerLevel405() throws Exception {
        String aliceToken = loginToken("alice");
        mockMvc.perform(get("/admin/expense/my/save").header("token", aliceToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请求方法不支持"));
    }

    @Test
    void myListSupportsStatusFilterAndOnlyShowsOwnClaims() throws Exception {
        String aliceToken = loginToken("alice");
        long draftId = createClaim(aliceToken, claimBody("草稿", """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), "[]"));
        long submittedId = createClaim(aliceToken, claimBody("审批中", """
                [{"expenseDate":"%s","expenseType":"1","amount":6}]
                """.formatted(today()), "[]"));
        jdbcTemplate.update("UPDATE expense_claim SET status = 1 WHERE id = " + submittedId);

        mockMvc.perform(get("/admin/expense/my/1/10").param("status", "0").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.records[0].id").value(draftId));

        // 非法状态档 201。
        mockMvc.perform(get("/admin/expense/my/1/10").param("status", "99").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单据状态不合法"));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /**
     * 编辑单据时发票行按 id 增量合并（#387）：请求里带 id 的发票行原样保留，因此挂在上面的
     * 业务附件不丢——「改明细再重提」是本域最常走的一条路径（#384 的整表重建会静默丢文件）。
     */
    @Test
    void editingKeepsInvoiceRowsAndTheirAttachmentsUnlessTheRowIsDropped() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("保留附件", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00,"invoiceRef":0}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-KEEP","amount":100.00}]
                """));
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = " + claimId, Long.class);
        long attachmentId = insertInvoiceAttachment(aliceToken, invoiceId, "keep.pdf", 9);

        // 改金额与事由，发票行带 id 提交：同一行、附件仍在、明细仍指向它。
        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "保留附件-改", """
                                [{"expenseDate":"%s","expenseType":"1","amount":80.00,"invoiceRef":0}]
                                """.formatted(today()), """
                                [{"id":%d,"invoiceNo":"INV-KEEP-改","amount":80.00}]
                                """.formatted(invoiceId))))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.invoices[0].id").value(invoiceId))
                .andExpect(jsonPath("$.data.invoices[0].attachments[0].id").value(attachmentId))
                .andExpect(jsonPath("$.data.items[0].invoiceId").value(invoiceId));

        assertEquals(1L, count("SELECT COUNT(*) FROM expense_invoice WHERE id = " + invoiceId
                + " AND is_deleted = 0"));
        assertEquals(Attachment.ATTACHED,
                attachmentMapper.selectById(attachmentId).getStatus());

        // 再把该发票从请求里去掉：行软删、附件软删、明细引用清空。
        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "去掉发票", """
                                [{"expenseDate":"%s","expenseType":"1","amount":80.00}]
                                """.formatted(today()), "[]")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.invoices.length()").value(0));

        assertEquals(0L, count("SELECT COUNT(*) FROM expense_invoice WHERE id = " + invoiceId
                + " AND is_deleted = 0"));
        assertEquals(Attachment.DELETED, attachmentMapper.selectById(attachmentId).getStatus());
        assertEquals(0L, count("SELECT COUNT(*) FROM expense_claim_item "
                + "WHERE claim_id = " + claimId + " AND invoice_id IS NOT NULL"));
    }

    /**
     * 改草稿的 wrapper 更新必须刷新 {@code update_time}（#504，低 228-3 报销）：仓库层
     * 把实体传给 {@code update(entity, wrapper)}，由公共字段 handler 填时刻（ADR 0031）。
     */
    @Test
    void editingDraftRefreshesClaimUpdateTime() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("改草稿时间", """
                [{"expenseDate":"%s","expenseType":"1","amount":10.00}]
                """.formatted(today()), "[]"));
        Timestamp old = Timestamp.valueOf("2020-01-01 00:00:00");
        jdbcTemplate.update("UPDATE expense_claim SET update_time = ? WHERE id = ?", old, claimId);

        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "改草稿时间-改", """
                                [{"expenseDate":"%s","expenseType":"1","amount":20.00}]
                                """.formatted(today()), "[]")))
                .andExpect(jsonPath("$.code").value(200));

        Timestamp updated = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim WHERE id = ?", Timestamp.class, claimId);
        assertTrue(updated != null && updated.after(old), "改草稿必须刷新 expense_claim.update_time");
    }

    /** 解除明细的发票引用也走 wrapper 更新，同样必须刷新 {@code update_time}（#504/#501）。 */
    @Test
    void detachingItemsFromInvoicesRefreshesItemUpdateTime() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("解除引用时间", """
                [{"expenseDate":"%s","expenseType":"1","amount":10.00,"invoiceRef":0}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-DETACH"}]
                """));
        long itemId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_claim_item WHERE claim_id = ?", Long.class, claimId);
        Timestamp old = Timestamp.valueOf("2020-01-01 00:00:00");
        jdbcTemplate.update("UPDATE expense_claim_item SET update_time = ? WHERE id = ?", old, itemId);

        mockMvc.perform(put("/admin/expense/my/update")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBodyWithItems(claimId, "解除引用时间-改", """
                                [{"expenseDate":"%s","expenseType":"1","amount":20.00}]
                                """.formatted(today()), "[]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 旧明细行逻辑删除后仍可查：解除引用发生在删除之前，update_time 应已被刷新。
        assertEquals(1L, count("SELECT COUNT(*) FROM expense_claim_item WHERE id = " + itemId
                + " AND is_deleted = 1 AND invoice_id IS NULL"));
        Timestamp updated = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim_item WHERE id = ?", Timestamp.class, itemId);
        assertTrue(updated != null && updated.after(old),
                "解除发票引用必须刷新 expense_claim_item.update_time");
    }

    /**
     * 列表发票合计批量读（#504，低 228-1）：分页装配只发一次发票查询，SQL 准备次数
     * 不随单据数增长；每行 invoiceTotal 仍按各自发票求和。
     */
    @Test
    void myClaimPageLoadsInvoiceTotalsInOneBatchQuery() throws Exception {
        String aliceToken = loginToken("alice");
        createClaim(aliceToken, claimBody("批量列表一", """
                [{"expenseDate":"%s","expenseType":"1","amount":60.00}]
                """.formatted(today()), """
                [{"invoiceNo":"A","amount":10.00},{"invoiceNo":"B","amount":20.00},
                 {"invoiceNo":"C","amount":30.00}]
                """));
        // 预热一次请求，避免首次请求的初始化噪声混入对比。
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", aliceToken))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].invoiceTotal").value(60.00));
        queryCounter.reset();
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(1));
        int singleClaimStatements = queryCounter.count();

        createClaim(aliceToken, claimBody("批量列表二", """
                [{"expenseDate":"%s","expenseType":"1","amount":12.00}]
                """.formatted(today()), """
                [{"invoiceNo":"D","amount":5.00},{"invoiceNo":"E","amount":7.00}]
                """));
        createClaim(aliceToken, claimBody("批量列表三", """
                [{"expenseDate":"%s","expenseType":"1","amount":8.00}]
                """.formatted(today()), """
                [{"invoiceNo":"F","amount":8.00}]
                """));
        queryCounter.reset();
        mockMvc.perform(get("/admin/expense/my/1/10").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records.length()").value(3))
                .andExpect(jsonPath("$.data.records[*].invoiceTotal",
                        containsInAnyOrder(60.00, 12.00, 8.00)));
        int threeClaimStatements = queryCounter.count();

        assertEquals(singleClaimStatements, threeClaimStatements,
                "我的报销单分页应按批一次取回发票合计，SQL 准备次数不随单据数增长");
    }

    /**
     * 详情发票附件批量读（#504，低 228-1）：多张发票的附件装配只发一次查询，SQL 准备次数
     * 不随发票数增长，同时每张发票仍挂回自己的附件。
     */
    @Test
    void claimDetailLoadsInvoiceAttachmentsInOneBatchQuery() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("批量详情", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-1","amount":100.00}]
                """));
        long firstInvoice = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, claimId);
        insertInvoiceAttachment(aliceToken, firstInvoice, "one.pdf", 10);
        // 预热一次请求，避免首次请求的初始化噪声混入对比。
        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.data.invoices.length()").value(1));
        queryCounter.reset();
        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.invoices.length()").value(1));
        int oneInvoiceStatements = queryCounter.count();

        for (String invoiceNo : List.of("INV-2", "INV-3")) {
            long extraInvoice = insertInvoice(claimId, invoiceNo);
            insertInvoiceAttachment(aliceToken, extraInvoice, invoiceNo + ".pdf", 11);
        }
        queryCounter.reset();
        mockMvc.perform(get("/admin/expense/my/" + claimId).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.invoices.length()").value(3))
                .andExpect(jsonPath("$.data.invoices[*].attachments[*].fileName",
                        containsInAnyOrder("one.pdf", "INV-2.pdf", "INV-3.pdf")));
        int threeInvoiceStatements = queryCounter.count();

        assertEquals(oneInvoiceStatements, threeInvoiceStatements,
                "详情发票附件应一次批量查询，SQL 准备次数不随发票数增长");
    }

    /**
     * 提交前复核批量读（#504，低 228-1）：prepareSubmit 收集多张发票的附件 id 只发一次查询，
     * SQL 准备次数不随发票数增长。
     */
    @Test
    void submitPreparationReadsInvoiceAttachmentsInOneBatchQuery() throws Exception {
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, claimBody("批量提交", """
                [{"expenseDate":"%s","expenseType":"1","amount":100.00}]
                """.formatted(today()), """
                [{"invoiceNo":"INV-P1","amount":100.00}]
                """));
        long firstInvoice = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, claimId);
        insertInvoiceAttachment(aliceToken, firstInvoice, "p1.pdf", 10);
        ExpenseSubmitSnapshot oneInvoice = expenseSubmitter.load(claimId);
        queryCounter.reset();
        expenseSubmitter.prepareSubmit(oneInvoice);
        int oneInvoiceStatements = queryCounter.count();

        long extraInvoice = insertInvoice(claimId, "INV-P2");
        insertInvoiceAttachment(aliceToken, extraInvoice, "p2.pdf", 12);
        ExpenseSubmitSnapshot twoInvoices = expenseSubmitter.load(claimId);
        queryCounter.reset();
        expenseSubmitter.prepareSubmit(twoInvoices);
        int twoInvoiceStatements = queryCounter.count();

        assertEquals(oneInvoiceStatements, twoInvoiceStatements,
                "提交前复核应一次批量查询各发票附件，SQL 准备次数不随发票数增长");
    }

    private long createClaim(String token, String body) throws Exception {
        String response = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.data.id")).longValue();
    }

    private void assertRejected(String token, String body, String message) throws Exception {
        mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", interrupted);
        }
    }

    private long insertInvoice(long claimId, String invoiceNo) {
        jdbcTemplate.update("INSERT INTO expense_invoice (claim_id, invoice_no, amount, sort_no, is_deleted) "
                + "VALUES (?, ?, 0.00, 0, 0)", claimId, invoiceNo);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ? AND invoice_no = ?",
                Long.class, claimId, invoiceNo);
    }

    private long insertInvoiceAttachment(String token, long invoiceId, String fileName, long size)
            throws Exception {
        String response = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(uploadBody(invoiceId, fileName, size)))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        long attachmentId = ((Number) JsonPath.read(response, "$.data.attachmentId")).longValue();
        Attachment attachment = attachmentMapper.selectById(attachmentId);
        objectStore.put(attachment.getObjectKey(), size, "application/pdf");
        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete").header("token", token))
                .andExpect(jsonPath("$.code").value(200));
        return attachmentId;
    }

    private static String uploadBody(long invoiceId, String fileName, long size) {
        return "{\"businessType\":\"expense.invoice\",\"businessId\":" + invoiceId
                + ",\"fileName\":\"" + fileName + "\",\"contentType\":\"application/pdf\","
                + "\"sizeBytes\":" + size + "}";
    }

    private static String claimBody(String reason, String items, String invoices) {
        return "{\"reason\":\"" + reason + "\",\"items\":" + items + ",\"invoices\":" + invoices + "}";
    }

    private static String updateBody(long id, String reason) {
        return updateBodyWithItems(id, reason, """
                [{"expenseDate":"%s","expenseType":"1","amount":5}]
                """.formatted(today()), "[]");
    }

    private static String updateBodyWithItems(long id, String reason, String items, String invoices) {
        return "{\"id\":" + id + ",\"reason\":\"" + reason + "\",\"items\":" + items
                + ",\"invoices\":" + invoices + "}";
    }

    private static String today() {
        return java.time.LocalDate.now().toString();
    }

    private static String tomorrow() {
        return java.time.LocalDate.now().plusDays(1).toString();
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
