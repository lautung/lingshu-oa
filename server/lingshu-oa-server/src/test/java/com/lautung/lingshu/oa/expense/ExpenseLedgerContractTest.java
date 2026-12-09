package com.lautung.lingshu.oa.expense;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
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

import java.math.BigDecimal;

import static org.hamcrest.Matchers.hasSize;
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

    @BeforeEach
    void reset() {
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN ('alice', 'zhangsan', 'lisi')");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 101 WHERE username = 'eve'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id >= 9200");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id >= 9200");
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

        // 撤销与登记同前置（#398）：非「已通过」的单据即使 pay_status 被写成 1 也不能撤销。
        jdbcTemplate.update("UPDATE expense_claim SET pay_status = 1 WHERE id = ?", submittedId);
        mockMvc.perform(post("/admin/expense/ledger/" + submittedId + "/unpay").header("token", payerToken))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已通过的报销单可以撤销付款"));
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
