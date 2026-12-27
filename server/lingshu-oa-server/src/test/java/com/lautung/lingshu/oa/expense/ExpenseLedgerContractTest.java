package com.lautung.lingshu.oa.expense;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #386 的报销台账/统计/付款登记合同：五档 {@code DataScope} 覆盖台账列表、后台详情、统计与
 * 付款写端点；台账永不返回草稿；付款登记/撤销校验 {@code status == 2} 与
 * {@code expense:claim:pay}；统计按明细 {@code expense_date} 归月且只计已通过。
 *
 * <p>菜单行由真迁移 V145 种（页面 {@code /business/expense/ledger|stat} 与
 * {@code expense:claim:pay} 按钮），本类只造「角色 → 菜单」与「用户 → 角色」的授予行。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
class ExpenseLedgerContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @Autowired
    private ExpenseLedgerService ledgerService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void reset() {
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN ('alice', 'zhangsan', 'lisi')");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 101 WHERE username = 'eve'");
        // 档位 2/4 用例断言的是「可见集恰好等于夹具部门的并集」。别的套件可能把角色留在这几个
        // 账号上（如 approver schema 的 821/823/825，data_scope 为 null → 解析器按档位 5 补一条
        // 本人行），残留绑定会让列表多出「本人发起」的单据——先清空，再建本类夹具。
        ContractFixtures.clearApprovalAccountRoles(jdbcTemplate);
        cleanFixtures();
    }

    /** 角色与部门夹具按区间回收，前后各跑一次：跨类共库，留在库里就会串味。 */
    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id BETWEEN 9400 AND 9499");
        // 部门行删了但账号还挂在 94xx 上就是悬空引用：别的类按 dept_id 反查部门名会读到空。
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 "
                + "WHERE dept_id BETWEEN 9400 AND 9499");
    }

    @Test
    void ledgerNeverReturnsDraftsAndRespectsOwnScope() throws Exception {
        String aliceToken = loginToken("alice");
        grant(aliceToken, 9201L, 5, "ledgerPage", "statPage");

        long aliceDraft = insertClaim(2L, 100L, "草稿", 0);
        long aliceApproved = insertClaim(2L, 100L, "已通过", 2);
        long bobApproved = insertClaim(3L, 100L, "鲍勃", 2);
        insertClaim(5L, 101L, "别人部门", 2);

        // 默认（status=2）只看到自己已通过的单：不含草稿、不含他人。
        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(1)))
                .andExpect(jsonPath("$.data.records[0].id").value(aliceApproved));

        // 各状态调用都合规；草稿状态 0 被命名为不合法。
        for (int statusValue : new int[]{1, 2, -1, -2}) {
            mockMvc.perform(get("/admin/expense/ledger/1/10")
                            .param("status", String.valueOf(statusValue))
                            .header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(200));
        }
        mockMvc.perform(get("/admin/expense/ledger/1/10").param("status", "0").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("台账不展示草稿，状态筛选不合法"));

        // 范围外详情与不存在同文案；草稿在后台详情同样「不存在」（ADR 0072：草稿只在本人办事面）。
        mockMvc.perform(get("/admin/expense/ledger/get/" + bobApproved).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(get("/admin/expense/ledger/get/" + aliceDraft).header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
    }

    @Test
    void unrestrictedScopeSeesEveryCompletedClaim() throws Exception {
        String adminToken = loginToken("admin");
        grant(adminToken, 9202L, 1, "ledgerPage");
        insertClaim(2L, 100L, "alice 单", 2);
        insertClaim(5L, 101L, "eve 单", 2);
        insertClaim(2L, 100L, "草稿", 0);

        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", adminToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(2)));
    }

    @Test
    void payRequiresApprovedStatusAndThePayPermission() throws Exception {
        String agentToken = loginToken("alice");
        String payerToken = loginToken("admin");
        grant(agentToken, 9203L, 5, "ledgerPage");
        grant(payerToken, 9204L, 1, "ledgerPage", "payButton");

        long draftId = insertClaim(2L, 100L, "草稿", 0);
        long submittedId = insertClaim(2L, 100L, "审批中", 1);
        long approvedId = insertClaim(2L, 100L, "已通过", 2);

        // 有页面无按钮：205。
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/pay").header("token", agentToken))
                .andExpect(jsonPath("$.code").value(205));

        // 有按钮但状态不是已通过：201。
        mockMvc.perform(post("/admin/expense/ledger/" + draftId + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以登记付款"));
        mockMvc.perform(post("/admin/expense/ledger/" + submittedId + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以登记付款"));

        // 已通过：登记成功；重复登记幂等。
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));

        // 撤销付款清空字段、不改审批状态。
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(0))
                .andExpect(jsonPath("$.data.status").value(2));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, approvedId));
        assertEquals(null, jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?", java.sql.Timestamp.class, approvedId));

        // 再次撤销：未付款不可撤销，201 文案与接口契约一致（k-expense.spec.ts K10）。
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已付款的报销单可以撤销付款"));

        // 撤销与登记同前置（#398）：非「已通过」的单据即使 pay_status 被写成 1 也不能撤销。
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", submittedId);
        mockMvc.perform(post("/admin/expense/ledger/" + submittedId + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以撤销付款"));
    }

    /** 付款登记与撤销付款的 CAS wrapper 更新都必须刷新 {@code update_time}（#504，低 228-3 报销）。 */
    @Test
    void payAndUnpayRefreshClaimUpdateTime() throws Exception {
        String payerToken = loginToken("admin");
        grant(payerToken, 9298L, 1, "ledgerPage", "payButton");
        long approvedId = insertClaim(2L, 100L, "付款时间", 2);
        Timestamp old = Timestamp.valueOf("2020-01-01 00:00:00");
        jdbcTemplate.update("UPDATE expense_claim SET update_time = ? WHERE id = ?", old, approvedId);

        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200));
        Timestamp afterPay = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim WHERE id = ?", Timestamp.class, approvedId);
        assertTrue(afterPay != null && afterPay.after(old), "付款登记必须刷新 update_time");

        jdbcTemplate.update("UPDATE expense_claim SET update_time = ? WHERE id = ?", old, approvedId);
        mockMvc.perform(post("/admin/expense/ledger/" + approvedId + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200));
        Timestamp afterUnpay = jdbcTemplate.queryForObject(
                "SELECT update_time FROM expense_claim WHERE id = ?", Timestamp.class, approvedId);
        assertTrue(afterUnpay != null && afterUnpay.after(old), "撤销付款必须刷新 update_time");
    }

    /**
     * 统计页的部门下拉走自己的端点（#398）：只授统计页的角色不该去借道台账的 depts（205）。
     */
    @Test
    void statDeptsEndpointIsGrantedByTheStatPageOnly() throws Exception {
        String statOnlyToken = loginToken("alice");
        grant(statOnlyToken, 9206L, 5, "statPage");

        mockMvc.perform(get("/admin/expense/stat/depts").header("token", statOnlyToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 台账的 depts 仍只认台账页授予。
        mockMvc.perform(get("/admin/expense/ledger/depts").header("token", statOnlyToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void statisticsBucketByExpenseDateMonthAndOnlyCountApprovedClaims() throws Exception {
        String aliceToken = loginToken("alice");
        grant(aliceToken, 9205L, 5, "statPage");

        long approved = insertClaim(2L, 100L, "已通过", 2, "300.00");
        insertItem(approved, "2026-01-05", "1", "100.00");
        insertItem(approved, "2026-01-06", "3", "200.00");
        long rejected = insertClaim(2L, 100L, "已拒绝", -1, "999.00");
        insertItem(rejected, "2026-01-07", "1", "999.00");
        long otherDept = insertClaim(5L, 101L, "别人部门", 2, "500.00");
        insertItem(otherDept, "2026-01-08", "1", "500.00");

        mockMvc.perform(get("/admin/expense/stat/summary")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(300.00));

        mockMvc.perform(get("/admin/expense/stat/monthly")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].expenseMonth").value("2026-01"))
                .andExpect(jsonPath("$.data[0].expenseTypeLabel").value("交通"))
                .andExpect(jsonPath("$.data[0].amount").value(100.00))
                .andExpect(jsonPath("$.data[1].expenseTypeLabel").value("住宿"))
                .andExpect(jsonPath("$.data[1].amount").value(200.00));
    }

    /**
     * 档位 2（自定部门集）：{@code sys_role_dept} 只授部分部门。台账列表、统计、详情与付款
     * 四条路径在同一份夹具上必须同结论，否则留下「列表看不到但详情打得开」或
     * 「详情看不到但付款付得掉」这类洞。
     *
     * <p>夹具刻意让「本人部门」不在授予集内（alice 挂 9420、只授 100 与 9410）：档位 3 只看
     * 9420 那 1 行（实测，不是零行）、档位 5 只能看到自己的单，只有档位 2 的部门集才恰好选出
     * 100/9410 的两行——换成 3 或 5 都会因行数与集合不符转红，用例才钉得住档位 2 本身。
     */
    @Test
    void customDepartmentScopeSeesOnlyTheGrantedDepartments() throws Exception {
        String aliceToken = loginToken("alice");
        insertDept(9410, 100, ",0,100,9410,");
        insertDept(9420, 0, ",0,9420,");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9420 WHERE username = 'alice'");
        grant(aliceToken, 9210L, 2, "ledgerPage", "statPage", "payButton");
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (9210, 100, 0)");
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (9210, 9410, 0)");

        long rootDept = insertClaim(3L, 100L, "授予的根部门", 2, "300.00");
        insertItem(rootDept, "2026-03-05", "1", "300.00");
        long childDept = insertClaim(5L, 9410L, "授予的子部门", 2, "40.00");
        insertItem(childDept, "2026-03-05", "2", "40.00");
        // 授予部门内但未通过：用来验「只按部门过滤，不按状态偷懒」，以及付款的状态前置。
        long submitted = insertClaim(3L, 100L, "授予部门审批中", 1, "50.00");
        // 本人部门（9420）不在授予集：档位 2 只看 sys_role_dept，不看「本部门」也不看本人行。
        long ownDept = insertClaim(2L, 9420L, "本人部门未授予", 2, "700.00");
        insertItem(ownDept, "2026-03-07", "1", "700.00");
        // 完全范围外。
        long outOfScope = insertClaim(5L, 101L, "范围外", 2, "999.00");
        insertItem(outOfScope, "2026-03-06", "1", "999.00");

        // SQL 侧：列表只出两个授予部门的已通过单据。
        mockMvc.perform(get("/admin/expense/ledger/1/10").param("status", "2").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(2)))
                .andExpect(jsonPath("$.data.records[*].id",
                        containsInAnyOrder((int) rootDept, (int) childDept)));

        // SQL 侧：按状态 1 筛，出的是授予部门内那张审批中的单（部门过滤与状态筛选是两个正交条件）。
        mockMvc.perform(get("/admin/expense/ledger/1/10").param("status", "1").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(1)))
                .andExpect(jsonPath("$.data.records[0].id").value(submitted));

        // SQL 侧：统计只计授予部门的已通过金额（340，不含本人部门 700 与范围外 999）。
        // 三张卡的分母都是「已通过」，fixture 的 finish_time 是当前时刻，落在本月与本年内。
        mockMvc.perform(get("/admin/expense/stat/summary")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(340.00))
                .andExpect(jsonPath("$.data.monthApprovedAmount").value(340.00))
                .andExpect(jsonPath("$.data.yearApprovedAmount").value(340.00));
        mockMvc.perform(get("/admin/expense/stat/monthly")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].amount", containsInAnyOrder(300.00, 40.00)))
                // 条数也要钉：金额对但笔数算进范围外明细时，只断言 amount 是看不出来的。
                .andExpect(jsonPath("$.data[*].itemCount", containsInAnyOrder(1, 1)));

        // 内存侧：授予部门的详情打得开。
        for (long visible : new long[]{rootDept, childDept}) {
            mockMvc.perform(get("/admin/expense/ledger/get/" + visible).header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.id").value(visible));
        }

        // 内存侧：本人部门未授予、以及范围外，都与不存在同文案——档位 2 不因「是我的」放行。
        for (long hidden : new long[]{ownDept, outOfScope}) {
            mockMvc.perform(get("/admin/expense/ledger/get/" + hidden).header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(201))
                    .andExpect(jsonPath("$.message").value("报销单不存在"));
        }

        // 写侧同夹具：范围外与本人部门付款都报「不存在」（不能靠猜 id 绕过）；
        // 授予部门内但未通过报状态前置；授予部门内的已通过单据能真的付掉。
        for (long hidden : new long[]{ownDept, outOfScope}) {
            mockMvc.perform(post("/admin/expense/ledger/" + hidden + "/pay").header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(201))
                    .andExpect(jsonPath("$.message").value("报销单不存在"));
        }
        mockMvc.perform(post("/admin/expense/ledger/" + submitted + "/pay").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以登记付款"));
        mockMvc.perform(post("/admin/expense/ledger/" + rootDept + "/pay").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));

        // 范围外那两笔的 pay_status 一次都没被改动。
        for (long untouched : new long[]{ownDept, outOfScope}) {
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, untouched));
        }
    }

    /**
     * 档位 4（本部门及以下）：{@code ancestors} 树形门只向下——子树（含自身）可见，上级与兄弟
     * 部门都不可见。列表（SQL）与详情/统计（内存）必须同结论，这正是「列表看不到但详情打得开」
     * 的探测点。
     *
     * <p>alice 挂在中间层 9401：下方是 9402，上方 9400 与兄弟 9403 都应被挡住。上方的单据
     * 还刻意由 alice 本人发起——若解析器把档位 4 误当档位 5 设上 {@code selfUserId}，
     * 「本人行短路」就会把它放出来。
     */
    @Test
    void departmentSubtreeScopeSeesSelfAndChildrenButNotParentOrSiblings() throws Exception {
        String aliceToken = loginToken("alice");
        // 9400 根 / 9401 子（alice 所在）/ 9402 孙；9403 兄弟部门。
        insertDept(9400, 0, ",0,9400,");
        insertDept(9401, 9400, ",0,9400,9401,");
        insertDept(9402, 9401, ",0,9400,9401,9402,");
        insertDept(9403, 0, ",0,9403,");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9401 WHERE username = 'alice'");
        grant(aliceToken, 9211L, 4, "ledgerPage", "statPage");

        long ownClaim = insertClaim(2L, 9401L, "本部门", 2, "100.00");
        insertItem(ownClaim, "2026-04-01", "1", "100.00");
        long grandClaim = insertClaim(5L, 9402L, "孙部门", 2, "400.00");
        insertItem(grandClaim, "2026-04-02", "3", "400.00");
        // 上级部门：不但部门不在子树里，申请人还是 alice 本人。
        long parentClaim = insertClaim(2L, 9400L, "上级部门且本人发起", 2, "800.00");
        insertItem(parentClaim, "2026-04-03", "1", "800.00");
        long siblingClaim = insertClaim(3L, 9403L, "兄弟部门", 2, "1600.00");
        insertItem(siblingClaim, "2026-04-04", "1", "1600.00");

        // SQL 侧：自身 + 孙两行；上级与兄弟都不出。
        // id 从 JSON 读回是 Integer，与夹具的 long 直接比会「类型不等」，此处统一转 int。
        mockMvc.perform(get("/admin/expense/ledger/1/10").param("status", "2").header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(2)))
                .andExpect(jsonPath("$.data.records[*].id",
                        containsInAnyOrder((int) ownClaim, (int) grandClaim)));

        // SQL 侧：统计只计 500（不含上级 800 与兄弟 1600）。
        mockMvc.perform(get("/admin/expense/stat/summary")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.unpaidApprovedAmount").value(500.00));
        mockMvc.perform(get("/admin/expense/stat/monthly")
                        .param("beginDate", "2026-01-01").param("endDate", "2026-12-31")
                        .header("token", aliceToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].amount", containsInAnyOrder(100.00, 400.00)))
                .andExpect(jsonPath("$.data[*].itemCount", containsInAnyOrder(1, 1)));

        // 内存侧：自身与孙可读；上级（即便是本人发起）与兄弟都「不存在」。
        for (long visible : new long[]{ownClaim, grandClaim}) {
            mockMvc.perform(get("/admin/expense/ledger/get/" + visible).header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.id").value(visible));
        }
        for (long hidden : new long[]{parentClaim, siblingClaim}) {
            mockMvc.perform(get("/admin/expense/ledger/get/" + hidden).header("token", aliceToken))
                    .andExpect(jsonPath("$.code").value(201))
                    .andExpect(jsonPath("$.message").value("报销单不存在"));
        }
    }

    /**
     * scoped 付款登记：范围外的 ID 一律「报销单不存在」，范围内但非「已通过」报状态前置；
     * 两级判定顺序（范围先于状态）由这两条反例指认——否则范围外单据会因状态不合规而
     * 泄露「这张单存在」。
     *
     * <p>付款人 {@code lisi} 挂 9430，授予的部门集是 100（不是他自己的部门）：若把档位 2
     * 误当档位 3 处理，「范围内」那两张单也读不到，用例会当场转红而不是继续绿。
     */
    @Test
    void scopedPayRejectsOutOfScopeBeforeCheckingStatus() throws Exception {
        // 付款人不能用 admin：种子给它挂了 super_admin（data_scope=1），多角色并集会把范围
        // 解析成「全部」，档位 2 的分支根本不会被执行。lisi 在切片 schema 里零角色。
        String payerToken = loginToken("lisi");
        insertDept(9430, 0, ",0,9430,");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9430 WHERE username = 'lisi'");
        grant(payerToken, 9212L, 2, "ledgerPage", "payButton");
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (9212, 100, 0)");

        long outOfScopeApproved = insertClaim(5L, 101L, "范围外已通过", 2);
        long outOfScopeSubmitted = insertClaim(5L, 101L, "范围外审批中", 1);
        long inScopeSubmitted = insertClaim(2L, 100L, "范围内审批中", 1);
        long inScopeApproved = insertClaim(2L, 100L, "范围内已通过", 2);

        // 范围外：即便状态是「已通过」也报不存在（不能靠猜 id 绕过）。
        mockMvc.perform(post("/admin/expense/ledger/" + outOfScopeApproved + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        // 范围外 + 状态不合规：仍是「不存在」，说明范围判定先于状态判定。
        mockMvc.perform(post("/admin/expense/ledger/" + outOfScopeSubmitted + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));

        // 范围内但非「已通过」：状态前置文案。
        mockMvc.perform(post("/admin/expense/ledger/" + inScopeSubmitted + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以登记付款"));

        // 范围内已通过：登记成功且 payStatus 翻 1。
        mockMvc.perform(post("/admin/expense/ledger/" + inScopeApproved + "/pay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(1));

        // 范围外单据未被任何一次调用改动。
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, outOfScopeApproved));
    }

    /** scoped 撤销付款：范围外「不存在」，范围内但 {@code status != 2}（pay_status 被写成 1）报状态前置。 */
    @Test
    void scopedUnpayRejectsOutOfScopeAndRequiresApprovedStatus() throws Exception {
        // 同上：付款人的部门不在授予集里，档位 2 被迫走 sys_role_dept 分支；
        // admin 也不能用，它带 super_admin（全部范围）会绕过部门集。
        String payerToken = loginToken("lisi");
        insertDept(9431, 0, ",0,9431,");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 9431 WHERE username = 'lisi'");
        grant(payerToken, 9213L, 2, "ledgerPage", "payButton");
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id, is_deleted) VALUES (9213, 100, 0)");

        long outOfScopePaid = insertClaim(5L, 101L, "范围外已付", 2);
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", outOfScopePaid);
        long inScopeSubmittedPaid = insertClaim(2L, 100L, "范围内审批中已付", 1);
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", inScopeSubmittedPaid);
        long inScopeApprovedPaid = insertClaim(2L, 100L, "范围内已通过已付", 2);
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", inScopeApprovedPaid);

        mockMvc.perform(post("/admin/expense/ledger/" + outOfScopePaid + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("报销单不存在"));
        mockMvc.perform(post("/admin/expense/ledger/" + inScopeSubmittedPaid + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以撤销付款"));
        mockMvc.perform(post("/admin/expense/ledger/" + inScopeApprovedPaid + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payStatus").value(0));

        // 范围外那笔的 pay_status 没有被撤销：范围判定确实拦在写之前。
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, outOfScopePaid));
    }

    @Test
    void payAndUnpayFirstReadBlocksOnClaimRowLockWithForUpdate() throws Exception {
        // H2 是 READ COMMITTED，无法复现 InnoDB 旧 Read View；按住单头行锁钉住阻塞语句形态，
        // 防止 pay/unpay 首条查询退化成普通 getById（那样阻塞会落在 UPDATE 上）。
        long claimId = insertClaim(2L, 100L, "锁行付款", 2);

        ExpenseClaimVo paid = runUnderClaimRowLock(claimId,
                () -> ledgerService.pay(claimId, 1L, DataScope.unrestricted()));

        assertEquals(1, paid.getPayStatus());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));

        ExpenseClaimVo unpaid = runUnderClaimRowLock(claimId,
                () -> ledgerService.unpay(claimId, DataScope.unrestricted()));

        assertEquals(0, unpaid.getPayStatus());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT paid_time FROM expense_claim WHERE id = ?",
                java.sql.Timestamp.class, claimId));
    }

    @Test
    void concurrentPayCallsAreIdempotent() throws Exception {
        long claimId = insertClaim(2L, 100L, "并发付款", 2);

        List<Throwable> errors = runConcurrent(2, () -> {
            ExpenseClaimVo paid = ledgerService.pay(claimId, 1L, DataScope.unrestricted());
            assertEquals(1, paid.getPayStatus());
        });

        for (Throwable err : errors) {
            assertEquals(null, err, () -> "并发付款必须幂等成功: " + err);
        }
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT paid_by FROM expense_claim WHERE id = ?", Long.class, claimId));
    }

    @Test
    void concurrentUnpayCallsClearOnceAndSecondGetsUnpaidRejection() throws Exception {
        long claimId = insertClaim(2L, 100L, "并发撤销", 2);
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1, "
                + "paid_time = CURRENT_TIMESTAMP, paid_by = 1 WHERE id = ?", claimId);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger alreadyUnpaid = new AtomicInteger();

        List<Throwable> errors = runConcurrent(2, () -> {
            try {
                ExpenseClaimVo unpaid = ledgerService.unpay(claimId, DataScope.unrestricted());
                assertEquals(0, unpaid.getPayStatus());
                succeeded.incrementAndGet();
            } catch (BusinessException rejection) {
                assertEquals(201, rejection.getCode());
                assertEquals("只有已付款的报销单可以撤销付款", rejection.getMessage());
                alreadyUnpaid.incrementAndGet();
            }
        });

        for (Throwable err : errors) {
            assertEquals(null, err, () -> "并发撤销付款不能出现意外异常: " + err);
        }
        assertEquals(1, succeeded.get());
        assertEquals(1, alreadyUnpaid.get());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));
    }

    @Test
    void emptyScopeYieldsZeroRowsNotEverything() throws Exception {
        String lisiToken = loginToken("lisi");
        // 「本部门」档但本人无部门 → DataScope 解析为空集（零行，不是全部），页面授予仍在。
        jdbcTemplate.update("UPDATE sys_user SET dept_id = NULL WHERE username = 'lisi'");
        grant(lisiToken, 9206L, 3, "ledgerPage", "statPage");
        insertClaim(2L, 100L, "别人", 2);

        mockMvc.perform(get("/admin/expense/ledger/1/10").header("token", lisiToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records", hasSize(0)));
        mockMvc.perform(get("/admin/expense/stat/monthly").header("token", lisiToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private <T> T runUnderClaimRowLock(long claimId, Supplier<T> action) throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM expense_claim WHERE id = ? FOR UPDATE", Long.class, claimId);
                locked.countDown();
                await(release);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "报销单行锁未持有");
            Future<T> actor = pool.submit(action::get);
            String waiting = awaitBlockedStatement("EXPENSE_CLAIM");
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"), waiting);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return actor.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private List<Throwable> runConcurrent(int parties, Runnable action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(parties);
        CountDownLatch ready = new CountDownLatch(parties);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            for (int i = 0; i < parties; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        action.run();
                        return null;
                    } catch (Throwable ex) {
                        return ex;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "并发线程未就绪");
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
        throw new AssertionError("付款写路径未在 " + table + " 行锁上等待");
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

    /** 授页面/按钮：菜单行由真迁移种好；按 path / perms 反查 id。 */
    private void grant(String token, long roleId, Integer dataScope, String... keys) {
        String username = jdbcTemplate.queryForObject(
                "SELECT username FROM sys_user WHERE id = ?", String.class, userIdOf(token));
        if (count("SELECT COUNT(*) FROM sys_role WHERE id = " + roleId) == 0) {
            jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                    + "VALUES (?, ?, ?, ?, 0)", roleId, "expense-" + roleId, "expense_" + roleId,
                    dataScope);
            jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, userIdOf(token));
        }
        for (String key : keys) {
            long menuId = menuIdOf(key);
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, menuId);
        }
    }

    private long userIdOf(String token) {
        // TokenSessionService 签发时不带用户 id；用登录接口的用户名反查（测试里 token 由 username 生成）。
        return tokenUserIds.get(token);
    }

    private final java.util.Map<String, Long> tokenUserIds = new java.util.HashMap<>();

    private long menuIdOf(String key) {
        return switch (key) {
            case "ledgerPage" -> jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE path = '/business/expense/ledger' AND type = 1 "
                            + "AND is_deleted = 0", Long.class);
            case "statPage" -> jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE path = '/business/expense/stat' AND type = 1 "
                            + "AND is_deleted = 0", Long.class);
            case "payButton" -> jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE perms = 'expense:claim:pay' AND type = 2 "
                            + "AND is_deleted = 0", Long.class);
            default -> throw new IllegalArgumentException(key);
        };
    }

    private long insertClaim(long applicantId, long deptId, String reason, int status) {
        return insertClaim(applicantId, deptId, reason, status, "0.00");
    }

    /** 部门树夹具：id 一律走 9400 段，{@link #cleanFixtures()} 按区间回收。 */
    private void insertDept(long id, long parentId, String ancestors) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, "
                + "status, is_deleted) VALUES (?, ?, ?, ?, 0, 1, 0)", id, parentId, ancestors, "报销部门" + id);
    }

    private long insertClaim(long applicantId, long deptId, String reason, int status, String total) {
        jdbcTemplate.update("INSERT INTO expense_claim "
                        + "(applicant_id, dept_id, reason, total_amount, status, pay_status, "
                        + "submit_time, finish_time, is_deleted) VALUES (?, ?, ?, ?, ?, 0, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                applicantId, deptId, reason, new BigDecimal(total), status);
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM expense_claim", Long.class);
    }

    private void insertItem(long claimId, String expenseDate, String type, String amount) {
        jdbcTemplate.update("INSERT INTO expense_claim_item "
                        + "(claim_id, expense_date, expense_type, amount, sort_no, is_deleted) "
                        + "VALUES (?, ?, ?, ?, 0, 0)",
                claimId, java.time.LocalDate.parse(expenseDate), type, new BigDecimal(amount));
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
        String token = JsonPath.read(loginBody, "$.data.token");
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ?", Long.class, username);
        tokenUserIds.put(token, userId);
        return token;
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
