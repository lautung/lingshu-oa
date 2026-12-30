package com.lautung.lingshu.oa.expense;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #596 报销明细条件合同（ADR 0091/0092/0094）：
 * <ul>
 *   <li>服务端按明细计算数量、合计和单笔最高金额，支持任一明细费用类型满足条件；</li>
 *   <li>明细条件字段与模拟、真实 Flowable 分流一致，命中同一分支与审批人；</li>
 *   <li>受理时冻结条件快照，后续改明细不漂移，判断记录只记录实际参与判断的字段。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
class ExpenseDetailConditionContractTest {

    private static final Long FINANCE_ROLE_ID = 826L;
    private static final int 审批通过 = 2;

    private static final String DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"明细分流",
               "branches":[
                 {"id":"branch_item_count","name":"明细超过 2 条",
                  "groups":[{"conditions":[{"field":"itemCount","operator":"GT","value":"2"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"明细数量加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]},
                 {"id":"branch_expense_type","name":"任一明细为餐饮",
                  "groups":[{"conditions":[{"field":"expenseTypes","operator":"CONTAINS_ANY",
                    "value":"[\\"2\\"]"}]}],
                  "nodes":[{"id":"node_3","type":"APPROVAL","name":"费用类型加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]},
                 {"id":"branch_total","name":"合计超过 1000 元",
                  "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"1000"}]}],
                  "nodes":[{"id":"node_4","type":"APPROVAL","name":"合计金额加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]},
                 {"id":"branch_max_amount","name":"单笔超过 500 元",
                  "groups":[{"conditions":[{"field":"maxItemAmount","operator":"GT","value":"500"}]}],
                  "nodes":[{"id":"node_5","type":"APPROVAL","name":"单笔金额加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]},
                 {"id":"branch_attachment_count","name":"附件不少于 2 个",
                  "groups":[{"conditions":[{"field":"attachmentCount","operator":"GTE","value":"2"}]}],
                  "nodes":[{"id":"node_6","type":"APPROVAL","name":"附件数量加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]},
                 {"id":"branch_has_attachment","name":"发起时有附件",
                  "groups":[{"conditions":[{"field":"hasAttachment","operator":"IS_TRUE"}]}],
                  "nodes":[{"id":"node_7","type":"APPROVAL","name":"有附件加审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TestAttachmentObjectStore objectStore;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new InMemoryRedisTemplate();
        }

        @Bean
        @Primary
        public TestAttachmentObjectStore testAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }
    }

    @BeforeEach
    void setUp() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        objectStore.clear();
        jdbcTemplate.update("DELETE FROM oa_process_record");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task");
        jdbcTemplate.update("DELETE FROM oa_process_cc");
        jdbcTemplate.update("DELETE FROM oa_attachment");
        jdbcTemplate.update("DELETE FROM oa_process");
        jdbcTemplate.update("DELETE FROM oa_business_template");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (826, '财务负责人', 'finance_detail_596', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN "
                + "('alice', 'zhangsan', 'lisi', 'eve')");
        jdbcTemplate.update("UPDATE sys_dept SET leader_user_id = 3 WHERE id = 100");
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
    }

    @AfterEach
    void cleanup() {
        ContractFixtures.deleteAdHocRole(jdbcTemplate, FINANCE_ROLE_ID);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_business_template");
        jdbcTemplate.update("DELETE FROM oa_process");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
    }

    @Test
    void detailConditionsMatchSimulationAndRealFlowablePaths() throws Exception {
        publishBoundExpenseTemplate("报销明细条件审批", DESIGN);
        String aliceToken = loginToken("alice");

        // 3 条明细：数量超过 2 条命中 branch_item_count。
        assertScenario(aliceToken, "明细数量", "branch_item_count", "node_2",
                List.of(item("1", "100.00"), item("1", "100.00"), item("1", "100.00")),
                Map.of("totalAmount", "300.00", "itemCount", "3",
                        "maxItemAmount", "100.00", "expenseTypes", List.of("1"),
                        "hasAttachment", false, "attachmentCount", "0"));

        // 单条餐饮：任一明细费用类型满足命中 branch_expense_type。
        assertScenario(aliceToken, "任一费用类型", "branch_expense_type", "node_3",
                List.of(item("2", "100.00")),
                Map.of("totalAmount", "100.00", "itemCount", "1",
                        "maxItemAmount", "100.00", "expenseTypes", List.of("2"),
                        "hasAttachment", false, "attachmentCount", "0"));

        // 单条 1500：合计超过 1000 命中 branch_total。
        assertScenario(aliceToken, "报销合计", "branch_total", "node_4",
                List.of(item("1", "1500.00")),
                Map.of("totalAmount", "1500.00", "itemCount", "1",
                        "maxItemAmount", "1500.00", "expenseTypes", List.of("1"),
                        "hasAttachment", false, "attachmentCount", "0"));

        // 单条 600：合计未超 1000、单笔超过 500 命中 branch_max_amount。
        assertScenario(aliceToken, "单笔最高金额", "branch_max_amount", "node_5",
                List.of(item("1", "600.00")),
                Map.of("totalAmount", "600.00", "itemCount", "1",
                        "maxItemAmount", "600.00", "expenseTypes", List.of("1"),
                        "hasAttachment", false, "attachmentCount", "0"));

        // 单条 100 交通：全部未命中走默认分支。
        assertScenario(aliceToken, "默认分支", "cond_1_default", null,
                List.of(item("1", "100.00")),
                Map.of("totalAmount", "100.00", "itemCount", "1",
                        "maxItemAmount", "100.00", "expenseTypes", List.of("1"),
                        "hasAttachment", false, "attachmentCount", "0"));
    }

    @Test
    void attachmentConditionsCountInitiationAttachmentsAndFreezeAfterSupplement() throws Exception {
        publishBoundExpenseTemplate("报销附件条件审批", DESIGN);
        String aliceToken = loginToken("alice");

        // 1 个附件：发起时统计为有附件（1 个），命中 branch_has_attachment。
        long claimId = createClaim(aliceToken, "有附件报销",
                List.of(item("1", "100.00")),
                List.of(invoice("INV-596-A")));
        long invoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, claimId);
        uploadAttachment(aliceToken, "expense.invoice", invoiceId, null, "secret-invoice.pdf");
        long processId = submitClaim(aliceToken, claimId, "attachment-1");
        String snapshotJson = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        assertFalse(snapshotJson.contains("secret-invoice.pdf"),
                "条件快照不得包含附件文件名: " + snapshotJson);
        ConditionSnapshot snapshot = snapshotOf(processId);
        assertEquals(true, snapshot.field("hasAttachment").orElseThrow().value());
        assertEquals("1", snapshot.field("attachmentCount").orElseThrow().value());

        // 受理后向审批补传第二个附件：快照与后续分流仍按发起时 1 个附件，不改变原路径。
        uploadAttachment(aliceToken, null, null, processId, "supplement.pdf");
        ConditionSnapshot afterSupplement = snapshotOf(processId);
        assertEquals(true, afterSupplement.field("hasAttachment").orElseThrow().value());
        assertEquals("1", afterSupplement.field("attachmentCount").orElseThrow().value());

        approvePending(zhangsan(), processId);
        assertEquals(1, pendingOf(eve()).size(), "补传附件不得改变发起时快照与原路径");
        String body = mockMvc.perform(get("/admin/process/show/" + processId)
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals("branch_has_attachment", JsonPath.read(
                body, "$.data.conditionRecords[0].selectedBranchId"));
        List<Map<String, Object>> fields = JsonPath.read(
                body, "$.data.conditionRecords[0].fields");
        Map<String, Object> countField = fields.stream()
                .filter(field -> "attachmentCount".equals(field.get("field")))
                .findFirst().orElseThrow();
        assertEquals("1", String.valueOf(countField.get("value")));
        Map<String, Object> hasField = fields.stream()
                .filter(field -> "hasAttachment".equals(field.get("field")))
                .findFirst().orElseThrow();
        assertEquals(true, hasField.get("value"));
        assertFalse(body.contains("secret-invoice.pdf"), "判断记录与详情不得泄漏附件文件名: " + body);
        assertFalse(body.contains("supplement.pdf"), "判断记录与详情不得泄漏补传附件文件名: " + body);

        // 敏感值遵守可见范围：与审批无成员关系的用户不可读取详情与判断记录。
        mockMvc.perform(get("/admin/process/show/" + processId).header("token", loginToken("lisi")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data").doesNotExist());
        approvePending(eve(), processId);
        assertEquals(审批通过, claimStatus(claimId));

        // 2 个附件：命中 branch_attachment_count。
        long twoClaimId = createClaim(aliceToken, "两个附件报销",
                List.of(item("1", "100.00")),
                List.of(invoice("INV-596-B")));
        long twoInvoiceId = jdbcTemplate.queryForObject(
                "SELECT id FROM expense_invoice WHERE claim_id = ?", Long.class, twoClaimId);
        uploadAttachment(aliceToken, "expense.invoice", twoInvoiceId, null, "a.pdf");
        uploadAttachment(aliceToken, "expense.invoice", twoInvoiceId, null, "b.pdf");
        long twoProcessId = submitClaim(aliceToken, twoClaimId, "attachment-2");
        ConditionSnapshot twoSnapshot = snapshotOf(twoProcessId);
        assertEquals(true, twoSnapshot.field("hasAttachment").orElseThrow().value());
        assertEquals("2", twoSnapshot.field("attachmentCount").orElseThrow().value());
        approvePending(zhangsan(), twoProcessId);
        assertEquals(1, pendingOf(eve()).size(), "2 个附件应命中附件数量加审分支");
        approvePending(eve(), twoProcessId);
        assertEquals(审批通过, claimStatus(twoClaimId));

        // 只有发票号、没有附件文件：附件数量为 0，不能按发票行数计算。
        long noFileClaimId = createClaim(aliceToken, "仅发票号报销",
                List.of(item("1", "100.00")),
                List.of(invoice("INV-596-C")));
        long noFileProcessId = submitClaim(aliceToken, noFileClaimId, "attachment-0");
        ConditionSnapshot noFileSnapshot = snapshotOf(noFileProcessId);
        assertEquals(false, noFileSnapshot.field("hasAttachment").orElseThrow().value());
        assertEquals("0", noFileSnapshot.field("attachmentCount").orElseThrow().value());
        approvePending(zhangsan(), noFileProcessId);
        assertTrue(pendingOf(eve()).isEmpty(), "无附件不应触发附件加审分支");
        assertEquals(审批通过, claimStatus(noFileClaimId));
    }

    @Test
    void snapshotFreezesDetailValuesAndRecordsOnlyEvaluatedFields() throws Exception {
        publishBoundExpenseTemplate("报销明细快照审批", DESIGN);
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, "明细快照",
                List.of(item("1", "100.00"), item("2", "300.00")));
        long processId = submitClaim(aliceToken, claimId, "detail-snapshot");

        ConditionSnapshot snapshot = snapshotOf(processId);
        assertEquals("400.00", snapshot.field("totalAmount").orElseThrow().value());
        assertEquals("2", snapshot.field("itemCount").orElseThrow().value());
        assertEquals("300.00", snapshot.field("maxItemAmount").orElseThrow().value());
        assertEquals(List.of("1", "2"), snapshot.field("expenseTypes").orElseThrow().value());

        // 发起后篡改明细与单头金额：已冻结快照与判断记录不重算。
        jdbcTemplate.update("UPDATE expense_claim_item SET expense_type = '1', amount = 1.00 "
                + "WHERE claim_id = ?", claimId);
        jdbcTemplate.update("UPDATE expense_claim SET total_amount = 1.00 WHERE id = ?", claimId);

        ConditionSnapshot after = snapshotOf(processId);
        assertEquals("400.00", after.field("totalAmount").orElseThrow().value());
        assertEquals("2", after.field("itemCount").orElseThrow().value());
        assertEquals("300.00", after.field("maxItemAmount").orElseThrow().value());
        assertEquals(List.of("1", "2"), after.field("expenseTypes").orElseThrow().value());

        // 明细已篡改后审批通过部门负责人：条件分流仍按发起时冻结的快照判断。
        approvePending(zhangsan(), processId);
        assertEquals(1, pendingOf(eve()).size(), "费用类型分支加审应保留原路径");

        String body = mockMvc.perform(get("/admin/process/show/" + processId)
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals("branch_expense_type", JsonPath.read(
                body, "$.data.conditionRecords[0].selectedBranchId"));
        List<Map<String, Object>> fields = JsonPath.read(
                body, "$.data.conditionRecords[0].fields");
        assertEquals(List.of("itemCount", "expenseTypes"),
                fields.stream().map(field -> field.get("field")).toList());
        Map<String, Object> count = fields.get(0);
        assertEquals("2", String.valueOf(count.get("value")));
        assertEquals("明细数量", count.get("label"));
        assertEquals("NUMBER", count.get("type"));
        Map<String, Object> types = fields.get(1);
        assertEquals(List.of("1", "2"), types.get("value"));
        assertEquals("任一费用类型", types.get("label"));
        assertEquals("MULTI_OPTION", types.get("type"));

        approvePending(eve(), processId);
        assertEquals(审批通过, claimStatus(claimId));
    }

    @Test
    void restrictedExpenseTypeOperatorIsRejectedByPublishAndSimulation() throws Exception {
        String invalidDesign = DESIGN.replace(
                "{\"field\":\"expenseTypes\",\"operator\":\"CONTAINS_ANY\",",
                "{\"field\":\"expenseTypes\",\"operator\":\"CONTAINS_ALL\",");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "报销明细非法算子审批");
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", ExpenseBusinessTypes.CLAIM);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", invalidDesign);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class,
                "报销明细非法算子审批");

        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "applicantId", 2L,
                                "testData", Map.of("totalAmount", "100.00", "itemCount", "1",
                                        "maxItemAmount", "100.00", "expenseTypes", List.of("2"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode run = objectMapper.readTree(simulated).path("data");
        assertEquals(false, run.path("success").asBoolean(), run.toString());
        assertTrue(run.path("error").asText().contains("条件字段[任一费用类型]的比较方式无效"),
                run.toString());

        String check = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        String blocking = JsonPath.read(check, "$.data.blocking[*].message").toString();
        assertTrue(blocking.contains("条件字段[任一费用类型]的比较方式无效"), blocking);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private void assertScenario(String token, String label, String expectedBranch, String branchNode,
                                List<Map<String, Object>> items,
                                Map<String, Object> testData) throws Exception {
        long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = '报销明细条件审批'",
                Long.class);
        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "applicantId", 2L, "testData", testData))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode run = objectMapper.readTree(simulated).path("data");
        assertTrue(run.path("success").asBoolean(), label + " 模拟应成功: " + run);
        JsonNode conditionStep = run.path("steps").get(1);
        assertEquals(expectedBranch, conditionStep.path("selectedBranchId").asText(),
                label + " 模拟分支: " + run);
        List<String> stepNodes = new ArrayList<>();
        for (JsonNode step : run.path("steps")) {
            stepNodes.add(step.path("nodeId").asText());
        }
        assertTrue(stepNodes.contains("node_1"), label + " 模拟路径: " + run);
        if (branchNode != null) {
            assertTrue(stepNodes.contains(branchNode), label + " 模拟路径: " + run);
        } else {
            assertEquals(2, stepNodes.size(), label + " 默认分支不应加审: " + run);
        }

        long claimId = createClaim(token, label + "报销", items);
        long processId = submitClaim(token, claimId, "detail-" + expectedBranch + "-" + claimId);
        ConditionSnapshot snapshot = snapshotOf(processId);
        assertEquals(testData.get("totalAmount"), snapshot.field("totalAmount").orElseThrow().value());
        assertEquals(testData.get("itemCount"), snapshot.field("itemCount").orElseThrow().value());
        assertEquals(testData.get("maxItemAmount"), snapshot.field("maxItemAmount").orElseThrow().value());
        assertEquals(testData.get("expenseTypes"), snapshot.field("expenseTypes").orElseThrow().value());
        assertEquals(testData.get("hasAttachment"), snapshot.field("hasAttachment").orElseThrow().value());
        assertEquals(testData.get("attachmentCount"), snapshot.field("attachmentCount").orElseThrow().value());
        assertEquals(1, pendingOf(zhangsan()).size(), label + " 应先由部门负责人审批");
        approvePending(zhangsan(), processId);
        if (branchNode == null) {
            assertTrue(pendingOf(eve()).isEmpty(), label + " 默认分支不应加审");
            assertEquals(审批通过, claimStatus(claimId));
        } else {
            assertEquals(1, pendingOf(eve()).size(), label + " 应命中加审分支");
            approvePending(eve(), processId);
            assertEquals(审批通过, claimStatus(claimId));
        }
    }

    private long publishBoundExpenseTemplate(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", ExpenseBusinessTypes.CLAIM);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
        Long templateId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, versionId);
        jdbcTemplate.update("INSERT INTO oa_business_template "
                + "(business_type, process_template_id, is_deleted) VALUES (?, ?, 0)",
                ExpenseBusinessTypes.CLAIM, templateId);
        return versionId;
    }

    private static Map<String, Object> invoice(String invoiceNo) {
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("invoiceNo", invoiceNo);
        invoice.put("amount", new BigDecimal("100.00"));
        return invoice;
    }

    private static Map<String, Object> item(String type, String amount) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("expenseDate", LocalDate.now().toString());
        item.put("expenseType", type);
        item.put("amount", new BigDecimal(amount));
        return item;
    }

    private long createClaim(String token, String reason, List<Map<String, Object>> items)
            throws Exception {
        return createClaim(token, reason, items, List.of());
    }

    private long createClaim(String token, String reason, List<Map<String, Object>> items,
                             List<Map<String, Object>> invoices) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", reason);
        body.put("items", items);
        body.put("invoices", invoices);
        String response = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.data.id")).longValue();
    }

    private long submitClaim(String token, long claimId, String idempotencyKey) throws Exception {
        mockMvc.perform(post("/admin/expense/my/" + claimId + "/submit")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"" + idempotencyKey + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        Long processId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process WHERE business_type = 'expense.claim' "
                        + "AND business_id = ?", Long.class, claimId);
        assertNotNull(processId);
        return processId;
    }

    private long uploadAttachment(String token, String businessType, Long businessId,
                                  Long processId, String fileName) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        if (processId != null) {
            body.put("processId", processId);
        } else {
            body.put("businessType", businessType);
            body.put("businessId", businessId);
        }
        body.put("fileName", fileName);
        body.put("contentType", "application/pdf");
        body.put("sizeBytes", 42);
        String response = mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        long attachmentId = ((Number) JsonPath.read(response, "$.data.attachmentId")).longValue();
        String objectKey = jdbcTemplate.queryForObject(
                "SELECT object_key FROM oa_attachment WHERE id = ?", String.class, attachmentId);
        objectStore.put(objectKey, 42, "application/pdf");
        mockMvc.perform(post("/admin/attachments/" + attachmentId + "/complete")
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return attachmentId;
    }

    private ConditionSnapshot snapshotOf(long processId) {
        String json = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        return ConditionSnapshot.parse(json);
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 20), user).getRecords();
    }

    private void approvePending(SysUser approver, long processId) {
        ProcessVo task = pendingOf(approver).stream()
                .filter(item -> item.getId() != null && item.getId() == processId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到审批 " + processId + " 的待处理任务"));
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(processId);
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(approver, decision);
    }

    private int claimStatus(long claimId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM expense_claim WHERE id = ?", Integer.class, claimId);
        return status == null ? -99 : status;
    }

    private String loginToken(String username) throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(loginBody, "$.data.token");
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private static SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private static SysUser eve() {
        return user(5L, "eve", "小叶");
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
