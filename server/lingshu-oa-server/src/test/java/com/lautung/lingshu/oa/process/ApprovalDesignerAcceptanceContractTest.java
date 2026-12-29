package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 20/20（#585，A01/A02/A03/A10/A12）：跨模块全链路验收合同。
 *
 * <p>覆盖两条主验收路径：
 * <ul>
 *   <li>A01：从空白可视化设计分别配置、保存、模拟、发布并发起通用审批与真实报销审批，
 *       无需上传流程 zip 或编写表达式；报销合计由服务端按明细重算并冻结快照。</li>
 *   <li>A02/A03/A10/A12：相同组织状态下，报销 4999.99、5000.00、5000.01 元的只读模拟与
 *       真实 Flowable 执行在分支、节点、审批人、待办、条件判断记录、业务终态与付款回写
 *       上逐项一致；模拟本身不产生真实审批或判断记录。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ApprovalDesignerAcceptanceContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;
    private static final long FINANCE_ROLE_ID = 826L;

    private static final String GENERIC_FORM_PROPS = """
            [{"type":"input","field":"reason","title":"事由","$required":true}]
            """;

    private static final String GENERIC_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}}
            ]}
            """;

    private static final String EXPENSE_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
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
    private TestAuthTokens authTokens;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private ExpenseLedgerService expenseLedgerService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE id IN (2, 3, 4, 5)");
        // 演示部门（100）负责人为 zhangsan（3）；财务角色 826 的启用成员是 eve（5）。
        jdbcTemplate.update("UPDATE sys_dept SET leader_user_id = 3 WHERE id = 100");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (826, '财务负责人', 'finance_acceptance', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
        jdbcTemplate.update("UPDATE sys_dict_data SET status = 1 WHERE dict_type = 'expense_type'");
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        ContractFixtures.deleteAdHocRole(jdbcTemplate, FINANCE_ROLE_ID);
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        jdbcTemplate.update("DELETE FROM oa_process_condition_record");
        jdbcTemplate.update("DELETE FROM oa_process_record");
        jdbcTemplate.update("DELETE FROM oa_process");
        jdbcTemplate.update("DELETE FROM oa_business_template");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM expense_claim_item");
        jdbcTemplate.update("DELETE FROM expense_invoice");
        jdbcTemplate.update("DELETE FROM expense_claim");
    }

    // ------------------------------------------------------------------
    // A01：从空白配置、保存、模拟、发布并发起通用审批与真实报销审批
    // ------------------------------------------------------------------

    @Test
    void a01BlankVisualDesignsSaveSimulatePublishAndStartGenericAndRealExpense() throws Exception {
        // ---------- 通用审批：从空白设计开始，无需流程 zip 或表达式 ----------
        long genericId = saveVisual("验收通用审批", "{\"version\":1,\"nodes\":[]}",
                GENERIC_FORM_PROPS, "GENERAL", null);
        assertEquals(0, statusOf(genericId));
        assertEquals("VISUAL", jdbcTemplate.queryForObject(
                "SELECT process_source FROM oa_process_template WHERE id = ?", String.class, genericId));
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT process_definition_path FROM oa_process_template WHERE id = ?",
                String.class, genericId) == null);
        expectPublishRejected(genericId, "流程至少需要一个审批节点");

        updateVisual(genericId, "验收通用审批", GENERIC_DESIGN, GENERIC_FORM_PROPS,
                "GENERAL", null);
        JsonNode genericRun = simulate(genericId, 4L, Map.of("reason", "验收通用"));
        assertTrue(genericRun.path("success").asBoolean(), genericRun.toString());
        assertNotNull(genericRun.path("contentFingerprint").asText(null));
        List<JsonNode> genericSteps = steps(genericRun);
        assertEquals(1, genericSteps.size(), genericRun.toString());
        assertEquals("node_1", genericSteps.get(0).path("nodeId").asText());
        assertEquals(List.of("zhangsan"), usernames(genericSteps.get(0)));
        assertEquals(0L, processCountForTemplate(genericId), "模拟不得产生真实审批");

        publish(genericId, "验收发布：通用审批");
        assertEquals(1, statusOf(genericId));
        assertEquals(genericId, templateDefCurrentVersionId(genericId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication "
                        + "WHERE process_template_id = ?", String.class, genericId));

        long genericProcessId = startUpHttp(lisiToken(), genericId,
                "{\"formData\":{\"reason\":\"验收通用发起\"},\"formShowData\":{\"事由\":\"验收通用发起\"}}",
                "accept-generic-1");
        assertEquals(1, pendingCountFor(zhangsan(), genericProcessId));
        approvePending(zhangsan(), genericProcessId);
        assertEquals(审批通过, processStatus(genericProcessId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceIdOf(genericProcessId)).count());

        // ---------- 真实报销审批：从空白设计开始，合计由服务端按明细重算 ----------
        long expenseId = saveVisual("验收报销审批", "{\"version\":1,\"nodes\":[]}",
                "[]", "BUSINESS", ExpenseBusinessTypes.CLAIM);
        expectPublishRejected(expenseId, "流程至少需要一个审批节点");
        updateVisual(expenseId, "验收报销审批", EXPENSE_DESIGN, "[]",
                "BUSINESS", ExpenseBusinessTypes.CLAIM);

        JsonNode expenseRun = simulate(expenseId, 2L, Map.of("totalAmount", "5000.01"));
        assertTrue(expenseRun.path("success").asBoolean(), expenseRun.toString());
        List<JsonNode> expenseSteps = steps(expenseRun);
        assertEquals(3, expenseSteps.size(), expenseRun.toString());
        assertEquals("node_1", expenseSteps.get(0).path("nodeId").asText());
        assertEquals(List.of("zhangsan"), usernames(expenseSteps.get(0)));
        assertEquals("branch_1", expenseSteps.get(1).path("selectedBranchId").asText());
        assertEquals("node_2", expenseSteps.get(2).path("nodeId").asText());
        assertEquals(List.of("eve"), usernames(expenseSteps.get(2)));

        publish(expenseId, "验收发布：报销金额分流");
        assertEquals(1, statusOf(expenseId));
        long expenseTemplateId = templateDefIdOf(expenseId);
        bindExpense(expenseTemplateId);

        // 业务模板不进入通用发起清单（A08 的入口隔离）。
        String startable = mockMvc.perform(get("/admin/process/findStartable")
                        .header("token", lisiToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(startable, "$.data[*].processTemplateList[*].name");
        assertTrue(names == null || !names.contains("验收报销审批"),
                "业务报销模板不得进入通用发起清单");

        String aliceToken = aliceToken();
        long claimId = createClaim(aliceToken, "验收报销 5000.01", "5000.01");
        // 篡改单头合计：提交必须按费用明细重算，条件快照不信任客户端或旧单头。
        jdbcTemplate.update("UPDATE expense_claim SET total_amount = 1.00 WHERE id = ?", claimId);
        long expenseProcessId = submitClaim(aliceToken, claimId, "accept-expense-1");
        assertEquals("5000.01", snapshotFieldValue(expenseProcessId, "totalAmount"));
        assertEquals("100", snapshotFieldValue(expenseProcessId, "applicantDeptId"));
        assertEquals("2", snapshotFieldValue(expenseProcessId, "applicantId"));
        assertEquals(审批中, claimStatus(claimId));
        assertEquals(1, pendingCountFor(zhangsan(), expenseProcessId));
        assertEquals(0, pendingCountFor(eve(), expenseProcessId));

        approvePending(zhangsan(), expenseProcessId);
        assertEquals(1, pendingCountFor(eve(), expenseProcessId));
        assertEquals(审批中, claimStatus(claimId));
        approvePending(eve(), expenseProcessId);
        assertEquals(审批通过, claimStatus(claimId));
        assertEquals(审批通过, processStatus(expenseProcessId));
        assertExpenseConditionRecord(expenseProcessId, expenseId, "5000.01", true);

        ExpenseClaimVo paid = expenseLedgerService.pay(claimId, 1L, DataScope.unrestricted());
        assertEquals(1, paid.getPayStatus(), "审批通过后的报销单可登记付款");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));
    }

    // ------------------------------------------------------------------
    // A02/A03/A10/A12：模拟与真实 Flowable 在临界金额上逐项一致
    // ------------------------------------------------------------------

    @Test
    void a02A10ExpenseSimulationMatchesRealFlowableAtBoundaryAmounts() throws Exception {
        long versionId = publishBoundExpenseTemplate("验收临界金额报销审批");
        String aliceToken = aliceToken();
        // 相同组织状态：演示部门负责人 zhangsan，财务角色 826 的启用成员只有 eve。
        assertEquals(3L, jdbcTemplate.queryForObject(
                "SELECT leader_user_id FROM sys_dept WHERE id = 100", Long.class));
        assertEquals(List.of(5L), jdbcTemplate.queryForList(
                "SELECT user_id FROM sys_user_role WHERE role_id = 826 AND is_deleted = 0",
                Long.class));

        for (String amount : List.of("4999.99", "5000.00", "5000.01")) {
            boolean over = "5000.01".equals(amount);
            long processesBeforeSimulation = processCountForTemplate(versionId);
            long recordsBeforeSimulation = conditionRecordCount();

            // 只读模拟：与真实执行同一申请人、同一组织状态、同一金额。
            JsonNode run = simulate(versionId, 2L, Map.of("totalAmount", amount));
            assertTrue(run.path("success").asBoolean(), amount + " 模拟应成功: " + run);
            assertNotNull(run.path("contentFingerprint").asText(null));
            assertEquals(64, run.path("contentFingerprint").asText().length());
            List<JsonNode> simSteps = steps(run);
            assertEquals(over ? 3 : 2, simSteps.size(), amount + " 模拟路径步骤: " + run);
            JsonNode deptStep = simSteps.get(0);
            assertEquals("node_1", deptStep.path("nodeId").asText());
            assertEquals("APPROVAL", deptStep.path("nodeType").asText());
            assertEquals(List.of("zhangsan"), usernames(deptStep));
            JsonNode conditionStep = simSteps.get(1);
            assertEquals("CONDITION", conditionStep.path("nodeType").asText());
            assertEquals("cond_1", conditionStep.path("nodeId").asText());
            assertEquals(over ? "branch_1" : "cond_1_default",
                    conditionStep.path("selectedBranchId").asText());
            assertEquals(over ? "超过 5000 元加审" : "默认分支",
                    conditionStep.path("selectedBranchName").asText());
            assertEquals(!over, conditionStep.path("defaultBranchSelected").asBoolean());
            boolean branchMatched = false;
            for (JsonNode branch : conditionStep.path("branches")) {
                if ("branch_1".equals(branch.path("branchId").asText())) {
                    branchMatched = branch.path("matched").asBoolean();
                }
            }
            assertEquals(over, branchMatched, amount + " 模拟条件分支命中: " + conditionStep);
            if (over) {
                JsonNode financeStep = simSteps.get(2);
                assertEquals("node_2", financeStep.path("nodeId").asText());
                assertEquals("APPROVAL", financeStep.path("nodeType").asText());
                assertEquals(List.of("eve"), usernames(financeStep));
            }
            Map<String, String> simFields = new LinkedHashMap<>();
            for (JsonNode field : run.path("fields")) {
                simFields.put(field.path("field").asText(), field.path("value").asText());
            }
            assertEquals(amount, simFields.get("totalAmount"));
            assertEquals("100", simFields.get("applicantDeptId"));
            assertEquals("2", simFields.get("applicantId"));
            assertEquals(processesBeforeSimulation, processCountForTemplate(versionId),
                    "模拟不得产生真实审批");
            assertEquals(recordsBeforeSimulation, conditionRecordCount(),
                    "模拟不得写真实判断记录");

            // 真实 Flowable：路径、审批人、待办、判断记录与业务终态/付款逐项对照。
            long claimId = createClaim(aliceToken, "验收临界 " + amount, amount);
            long processId = submitClaim(aliceToken, claimId, "accept-boundary-" + amount);
            assertEquals(amount, snapshotFieldValue(processId, "totalAmount"));
            assertEquals("100", snapshotFieldValue(processId, "applicantDeptId"));
            assertEquals("2", snapshotFieldValue(processId, "applicantId"));
            assertEquals(审批中, claimStatus(claimId));
            assertEquals(1, pendingCountFor(zhangsan(), processId),
                    amount + " 真实应先由部门负责人处理");
            assertEquals(0, pendingCountFor(eve(), processId),
                    amount + " 此时不应有财务待办");

            approvePending(zhangsan(), processId);
            if (over) {
                assertEquals(1, pendingCountFor(eve(), processId),
                        amount + " 真实应增加财务审批");
                assertEquals(审批中, claimStatus(claimId));
                approvePending(eve(), processId);
            } else {
                assertEquals(0, pendingCountFor(eve(), processId),
                        amount + " 真实不应增加财务审批");
            }
            assertEquals(审批通过, claimStatus(claimId));
            assertEquals(审批通过, processStatus(processId));
            assertEquals(0L, runtimeService.createProcessInstanceQuery()
                            .processInstanceId(instanceIdOf(processId)).count(),
                    amount + " 流程实例应结束");
            assertExpenseConditionRecord(processId, versionId, amount, over);

            ExpenseClaimVo paid = expenseLedgerService.pay(claimId, 1L, DataScope.unrestricted());
            assertEquals(1, paid.getPayStatus());
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT pay_status FROM expense_claim WHERE id = ?", Integer.class, claimId));
        }
        assertEquals(3L, processCountForTemplate(versionId));
        assertEquals(3L, conditionRecordCount());
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private long publishBoundExpenseTemplate(String name) throws Exception {
        long versionId = saveVisual(name, EXPENSE_DESIGN, "[]",
                "BUSINESS", ExpenseBusinessTypes.CLAIM);
        JsonNode run = simulate(versionId, 2L, Map.of("totalAmount", "5000.01"));
        assertTrue(run.path("success").asBoolean(), run.toString());
        publish(versionId, "验收发布：" + name);
        bindExpense(templateDefIdOf(versionId));
        return versionId;
    }

    private void assertExpenseConditionRecord(long processId, long versionId,
                                              String amount, boolean over) throws Exception {
        String body = showBody(aliceToken(), processId);
        assertEquals(1, ((List<?>) JsonPath.read(body, "$.data.conditionRecords")).size(), body);
        assertEquals("cond_1", JsonPath.read(body, "$.data.conditionRecords[0].conditionNodeId"));
        assertEquals("金额分流", JsonPath.read(body, "$.data.conditionRecords[0].conditionNodeName"));
        assertEquals(versionId, ((Number) JsonPath.read(
                body, "$.data.conditionRecords[0].templateVersionId")).longValue());
        assertEquals(1, ((Number) JsonPath.read(
                body, "$.data.conditionRecords[0].templateVersionNo")).intValue());
        assertEquals("CURRENT", JsonPath.read(body, "$.data.conditionRecords[0].versionState"));
        assertEquals(over ? "branch_1" : "cond_1_default",
                JsonPath.read(body, "$.data.conditionRecords[0].selectedBranchId"));
        assertEquals(over ? "超过 5000 元加审" : "默认分支",
                JsonPath.read(body, "$.data.conditionRecords[0].selectedBranchName"));
        assertEquals(!over, JsonPath.read(body, "$.data.conditionRecords[0].defaultBranch"));
        List<Map<String, Object>> fields = JsonPath.read(body, "$.data.conditionRecords[0].fields");
        assertEquals(1, fields.size(), "只记录实际参与判断的字段: " + fields);
        assertEquals("totalAmount", fields.get(0).get("field"));
        assertEquals("报销合计", fields.get(0).get("label"));
        assertEquals("AMOUNT", fields.get(0).get("type"));
        assertEquals(amount, String.valueOf(fields.get(0).get("value")));
        List<Map<String, Object>> evaluations = JsonPath.read(
                body, "$.data.conditionRecords[0].evaluations");
        assertEquals(1, evaluations.size());
        assertEquals("branch_1", evaluations.get(0).get("branchId"));
        assertEquals(over, evaluations.get(0).get("matched"));
    }

    private void expectPublishRejected(long versionId, String message) throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":" + revisionOf(versionId)
                                + ",\"releaseNote\":\"验收发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private long saveVisual(String name, String design, String formProps,
                            String purpose, String businessType) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        if (purpose != null) {
            body.put("purpose", purpose);
        }
        if (businessType != null) {
            body.put("businessType", businessType);
        }
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE name = ? ORDER BY id DESC LIMIT 1",
                Long.class, name);
    }

    private void updateVisual(long id, String name, String design, String formProps,
                              String purpose, String businessType) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        body.put("revision", revisionOf(id));
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        if (purpose != null) {
            body.put("purpose", purpose);
        }
        if (businessType != null) {
            body.put("businessType", businessType);
        }
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private JsonNode simulate(long versionId, long applicantId,
                              Map<String, Object> testData) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(
                        post("/admin/process/processTemplate/simulate/" + versionId)
                                .header("token", adminToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(response);
        assertEquals(200, root.path("code").asInt(), response);
        return root.path("data");
    }

    private JsonNode publishCheck(long versionId) throws Exception {
        String response = mockMvc.perform(
                        get("/admin/process/processTemplate/publishCheck/" + versionId)
                                .header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(response);
        assertEquals(200, root.path("code").asInt(), response);
        return root.path("data");
    }

    private void publish(long versionId, String releaseNote) throws Exception {
        JsonNode check = publishCheck(versionId);
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            String code = warning.path("code").asText("");
            if (!code.isEmpty()) {
                warnings.add(code);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revisionOf(versionId));
        body.put("releaseNote", releaseNote);
        if (!warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void bindExpense(long templateId) throws Exception {
        mockMvc.perform(put("/admin/process/processTemplate/businessBindings/"
                        + ExpenseBusinessTypes.CLAIM)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private long startUpHttp(String token, long versionId, String formValues,
                             String idempotencyKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processTemplateId", versionId);
        body.put("processTypeId", 1);
        body.put("formValues", formValues);
        body.put("idempotencyKey", idempotencyKey);
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long processId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process WHERE process_template_id = ?",
                Long.class, versionId);
        assertNotNull(processId);
        return processId;
    }

    private long createClaim(String token, String reason, String amount) throws Exception {
        String body = "{\"reason\":\"" + reason + "\",\"items\":[{\"expenseDate\":\""
                + LocalDate.now() + "\",\"expenseType\":\"1\",\"amount\":" + amount
                + "}],\"invoices\":[]}";
        String response = mockMvc.perform(post("/admin/expense/my/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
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

    private String showBody(String token, long processId) throws Exception {
        return mockMvc.perform(get("/admin/process/show/" + processId).header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String snapshotFieldValue(long processId, String field) {
        String json = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        Object value = snapshot.field(field).orElseThrow().value();
        return value == null ? null : String.valueOf(value);
    }

    private int revisionOf(long versionId) {
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        return revision == null ? 0 : revision;
    }

    private int statusOf(long versionId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        return status == null ? -1 : status;
    }

    private long templateDefIdOf(long versionId) {
        Long templateId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
        assertNotNull(templateId);
        return templateId;
    }

    private long templateDefCurrentVersionId(long versionId) {
        Long current = jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateDefIdOf(versionId));
        assertNotNull(current);
        return current;
    }

    private long processCountForTemplate(long versionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?",
                Long.class, versionId);
        return count == null ? 0L : count;
    }

    private long conditionRecordCount() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record", Long.class);
        return count == null ? 0L : count;
    }

    private int claimStatus(long claimId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM expense_claim WHERE id = ?", Integer.class, claimId);
        return status == null ? -99 : status;
    }

    private int processStatus(long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private String instanceIdOf(long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?",
                String.class, processId);
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 20), user).getRecords();
    }

    private int pendingCountFor(SysUser user, long processId) {
        return (int) pendingOf(user).stream()
                .filter(item -> item.getId() != null && item.getId() == processId)
                .count();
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

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private String aliceToken() {
        return authTokens.token(2L, "alice");
    }

    private String lisiToken() {
        return authTokens.token(4L, "lisi");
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

    private static List<JsonNode> steps(JsonNode run) {
        List<JsonNode> result = new ArrayList<>();
        JsonNode steps = run.path("steps");
        if (steps.isArray()) {
            steps.forEach(result::add);
        }
        return result;
    }

    private static List<String> usernames(JsonNode step) {
        List<String> names = new ArrayList<>();
        JsonNode approvers = step.path("approvers");
        if (approvers.isArray()) {
            for (JsonNode approver : approvers) {
                if (!approver.path("username").isMissingNode()
                        && !approver.path("username").isNull()) {
                    names.add(approver.path("username").asText());
                }
            }
        }
        return names;
    }
}
