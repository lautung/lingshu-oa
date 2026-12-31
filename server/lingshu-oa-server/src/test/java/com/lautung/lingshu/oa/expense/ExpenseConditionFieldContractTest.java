package com.lautung.lingshu.oa.expense;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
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
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #577 真实报销单金额与组织字段条件合同（A01/A02/A08）：
 * <ul>
 *   <li>报销域条件字段提供方声明报销合计/申请部门/申请人，并暴露条件字段目录；</li>
 *   <li>5000 元临界三笔金额：4999.99/5000.00 仅部门负责人，5000.01 增加财务审批；</li>
 *   <li>报销合计由服务端按费用明细重算，客户端改单头金额无效；发起时冻结快照，后续改明细不漂移；</li>
 *   <li>申请部门与申请人条件按服务端可信值判断；映射失败 201 阻止，不走默认分支；</li>
 *   <li>保留既有终态回写与付款流程，业务模板不能从通用入口发起（A08）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
class ExpenseConditionFieldContractTest {

    private static final Long FINANCE_ROLE_ID = 826L;
    private static final int 审批通过 = 2;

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
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private BusinessApprovalStarter businessApprovalStarter;

    @Autowired
    private ExpenseLedgerService expenseLedgerService;

    @Autowired
    private TestAuthTokens authTokens;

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
            return new InMemoryRedisTemplate();
        }
    }

    @BeforeEach
    void setUp() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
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
                + "VALUES (826, '财务负责人', 'finance_conditional', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
        jdbcTemplate.update("UPDATE sys_user SET dept_id = 100 WHERE username IN "
                + "('alice', 'zhangsan', 'lisi', 'eve')");
        // 演示部门 100 的负责人是 zhangsan（部门负责人审批节点按当前组织解析）。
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
    void exposesExpenseConditionFieldsCatalogForBusinessType() throws Exception {
        mockMvc.perform(get("/admin/process/processTemplate/conditionFields")
                        .param("businessType", ExpenseBusinessTypes.CLAIM)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(8))
                .andExpect(jsonPath("$.data[0].field").value("totalAmount"))
                .andExpect(jsonPath("$.data[0].label").value("报销合计"))
                .andExpect(jsonPath("$.data[0].type").value("AMOUNT"))
                .andExpect(jsonPath("$.data[0].operators.length()").value(7))
                .andExpect(jsonPath("$.data[1].field").value("applicantDeptId"))
                .andExpect(jsonPath("$.data[1].label").value("申请部门"))
                .andExpect(jsonPath("$.data[1].type").value("DEPT"))
                .andExpect(jsonPath("$.data[1].operators[0]").value("IN"))
                .andExpect(jsonPath("$.data[1].operators[1]").value("NOT_IN"))
                .andExpect(jsonPath("$.data[2].field").value("applicantId"))
                .andExpect(jsonPath("$.data[2].label").value("申请人"))
                .andExpect(jsonPath("$.data[2].type").value("USER"))
                .andExpect(jsonPath("$.data[2].operators[0]").value("IN"))
                .andExpect(jsonPath("$.data[3].field").value("itemCount"))
                .andExpect(jsonPath("$.data[3].label").value("明细数量"))
                .andExpect(jsonPath("$.data[3].type").value("NUMBER"))
                .andExpect(jsonPath("$.data[3].operators.length()").value(7))
                .andExpect(jsonPath("$.data[4].field").value("maxItemAmount"))
                .andExpect(jsonPath("$.data[4].label").value("单笔最高金额"))
                .andExpect(jsonPath("$.data[4].type").value("AMOUNT"))
                .andExpect(jsonPath("$.data[5].field").value("expenseTypes"))
                .andExpect(jsonPath("$.data[5].label").value("任一费用类型"))
                .andExpect(jsonPath("$.data[5].type").value("MULTI_OPTION"))
                .andExpect(jsonPath("$.data[5].operators.length()").value(1))
                .andExpect(jsonPath("$.data[5].operators[0]").value("CONTAINS_ANY"))
                .andExpect(jsonPath("$.data[5].options[0].label").value("交通"))
                .andExpect(jsonPath("$.data[5].options[0].value").value("1"))
                .andExpect(jsonPath("$.data[6].field").value("hasAttachment"))
                .andExpect(jsonPath("$.data[6].label").value("是否有附件"))
                .andExpect(jsonPath("$.data[6].type").value("BOOLEAN"))
                .andExpect(jsonPath("$.data[6].operators[0]").value("IS_TRUE"))
                .andExpect(jsonPath("$.data[6].operators[1]").value("IS_FALSE"))
                .andExpect(jsonPath("$.data[7].field").value("attachmentCount"))
                .andExpect(jsonPath("$.data[7].label").value("附件数量"))
                .andExpect(jsonPath("$.data[7].type").value("NUMBER"))
                .andExpect(jsonPath("$.data[7].operators.length()").value(7));

        mockMvc.perform(get("/admin/process/processTemplate/conditionFields")
                        .param("businessType", "no.such")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void businessPurposeDropsLegacyGenericFieldsAndAcceptsProviderFields() throws Exception {
        String formProps = """
                [{"type":"inputNumber","field":"amount","title":"表单金额","$required":true,
                  "props":{"precision":2}}]
                """;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "改用途报销审批");
        body.put("processTypeId", 1);
        body.put("purpose", "GENERAL");
        body.put("processSource", "VISUAL");
        body.put("designDefinition", amountConditionDesign("amount", "GT", "5000"));
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE name = '改用途报销审批' ORDER BY id DESC LIMIT 1",
                Long.class);
        long templateId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
        processTemplateService.updatePurpose(templateId, "BUSINESS", ExpenseBusinessTypes.CLAIM);

        // 旧通用字段 amount 在业务用途下不再可用：模拟失败，发布检查阻断且发布 201 拒绝。
        Map<String, Object> simulationBody = new LinkedHashMap<>();
        simulationBody.put("applicantId", 2L);
        simulationBody.put("testData", Map.of("amount", "5000.01"));
        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode run = objectMapper.readTree(simulated).path("data");
        assertEquals(false, run.path("success").asBoolean(), run.toString());
        assertTrue(run.path("error").asText().contains("条件字段[amount]"),
                run.toString());
        String check = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        String blocking = JsonPath.read(check, "$.data.blocking[*].message").toString();
        assertTrue(blocking.contains("条件字段[amount]不存在"), blocking);
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":" + revision + ",\"releaseNote\":\"发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件字段[amount]不存在"));

        // 改用业务提供方字段 totalAmount 后：模拟、发布与真实报销发起一致命中分支。
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("id", versionId);
        update.put("revision", revision);
        update.put("name", "改用途报销审批");
        update.put("processTypeId", 1);
        update.put("processSource", "VISUAL");
        update.put("designDefinition", amountConditionDesign("totalAmount", "GT", "5000"));
        update.put("formProps", formProps);
        update.put("formOptions", "{}");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        simulationBody.put("testData", Map.of("totalAmount", "5000.01"));
        String providerSimulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode providerRun =
                objectMapper.readTree(providerSimulated).path("data");
        assertTrue(providerRun.path("success").asBoolean(), providerRun.toString());
        assertEquals("branch_1",
                providerRun.path("steps").get(1).path("selectedBranchId").asText(),
                providerRun.toString());

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, versionId);
        jdbcTemplate.update("INSERT INTO oa_business_template "
                + "(business_type, process_template_id, is_deleted) VALUES (?, ?, 0)",
                ExpenseBusinessTypes.CLAIM, templateId);
        String aliceToken = loginToken("alice");
        long claimId = createClaim(aliceToken, "改用途报销 5000.01", "5000.01");
        long processId = submitClaim(aliceToken, claimId, "changed-purpose-5000.01");
        assertEquals("5000.01", snapshotFieldValue(processId, "totalAmount"));
        ConditionSnapshot snapshot = ConditionSnapshot.parse(jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId));
        assertTrue(snapshot.field("amount").isEmpty(), "业务快照不得包含旧通用表单字段");
        assertEquals(1, pendingOf(zhangsan()).size());
        approvePending(zhangsan(), processId);
        assertEquals(1, pendingOf(eve()).size(), "5000.01 应命中 provider 字段条件分支");
    }

    @Test
    void boundaryAmountsUseServerRecomputedTotalFreezeSnapshotAndKeepWritebackAndPayment()
            throws Exception {
        publishBoundExpenseTemplate(
                "金额条件报销审批", amountConditionDesign("totalAmount", "GT", "5000"));
        String aliceToken = loginToken("alice");

        for (String amount : List.of("4999.99", "5000.00")) {
            long claimId = createClaim(aliceToken, "临界金额 " + amount, amount);
            // 篡改单头合计为 1.00：提交必须按费用明细重算合计，条件快照不信任客户端/旧单头。
            jdbcTemplate.update("UPDATE expense_claim SET total_amount = 1.00 WHERE id = ?", claimId);
            long processId = submitClaim(aliceToken, claimId, "boundary-" + amount);
            assertEquals(amount, snapshotFieldValue(processId, "totalAmount"));
            assertEquals(0, new java.math.BigDecimal(amount).compareTo(new java.math.BigDecimal(
                    String.valueOf(jdbcTemplate.queryForObject(
                            "SELECT total_amount FROM expense_claim WHERE id = ?",
                            java.math.BigDecimal.class, claimId)))));
            assertEquals("100", snapshotFieldValue(processId, "applicantDeptId"));
            assertEquals("2", snapshotFieldValue(processId, "applicantId"));

            assertEquals(1, pendingOf(zhangsan()).size(), amount + " 应先由部门负责人审批");
            assertTrue(pendingOf(eve()).isEmpty(), amount + " 不应触发财务审批");
            approvePending(zhangsan(), processId);
            assertTrue(pendingOf(eve()).isEmpty(), amount + " 部门负责人通过后流程应结束");
            assertEquals(审批通过, claimStatus(claimId));
            assertEquals(processEnded(processId), true);
        }

        // 5000.01：部门负责人审批后增加财务审批；发起后改明细金额不改变已冻结快照。
        long largeClaimId = createClaim(aliceToken, "临界金额 5000.01", "5000.01");
        long largeProcessId = submitClaim(aliceToken, largeClaimId, "boundary-5000.01");
        assertEquals("5000.01", snapshotFieldValue(largeProcessId, "totalAmount"));
        jdbcTemplate.update("UPDATE expense_claim_item SET amount = 1.00 WHERE claim_id = ?",
                largeClaimId);
        jdbcTemplate.update("UPDATE expense_claim SET total_amount = 1.00 WHERE id = ?",
                largeClaimId);
        assertEquals(1, pendingOf(zhangsan()).size());
        approvePending(zhangsan(), largeProcessId);
        assertEquals(1, pendingOf(eve()).size(), "超过 5000 元应增加财务审批");
        assertEquals(1, claimStatus(largeClaimId), "财务审批未处理前单据保持审批中");
        approvePending(eve(), largeProcessId);
        assertEquals(审批通过, claimStatus(largeClaimId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());

        // 保留既有付款流程：通过后的报销单可登记付款。
        ExpenseClaimVo paid = expenseLedgerService.pay(largeClaimId, 1L, DataScope.unrestricted());
        assertEquals(1, paid.getPayStatus());
    }

    @Test
    void deptAndApplicantConditionsUseTrustedSnapshotValues() throws Exception {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"组织分流",
                   "branches":[
                     {"id":"branch_1","name":"演示部门指定人员加审",
                      "groups":[{"conditions":[
                        {"field":"applicantDeptId","operator":"IN","value":"100"},
                        {"field":"applicantId","operator":"IN","value":"4"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]},
                     {"id":"branch_2","name":"非演示部门加审",
                      "groups":[{"conditions":[
                        {"field":"applicantDeptId","operator":"NOT_IN","value":"100"}]}],
                      "nodes":[]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        publishBoundExpenseTemplate("报销组织条件审批", design);

        // alice（id=2，部门 100）：人员 IN 4 不命中、部门 NOT_IN 100 不命中 → 默认分支，仅部门负责人。
        String aliceToken = loginToken("alice");
        long aliceClaim = createClaim(aliceToken, "组织条件 alice", "10.00");
        long aliceProcess = submitClaim(aliceToken, aliceClaim, "org-alice");
        assertEquals("100", snapshotFieldValue(aliceProcess, "applicantDeptId"));
        assertEquals("2", snapshotFieldValue(aliceProcess, "applicantId"));
        approvePending(zhangsan(), aliceProcess);
        assertTrue(pendingOf(eve()).isEmpty(), "alice 不应命中指定人员加审分支");
        assertEquals(审批通过, claimStatus(aliceClaim));

        // lisi（id=4，部门 100）：部门 IN 100 且人员 IN 4 同时满足 → 加财务审批。
        String lisiToken = loginToken("lisi");
        long lisiClaim = createClaim(lisiToken, "组织条件 lisi", "10.00");
        long lisiProcess = submitClaim(lisiToken, lisiClaim, "org-lisi");
        assertEquals("100", snapshotFieldValue(lisiProcess, "applicantDeptId"));
        assertEquals("4", snapshotFieldValue(lisiProcess, "applicantId"));
        approvePending(zhangsan(), lisiProcess);
        assertEquals(1, pendingOf(eve()).size(), "lisi 应命中指定部门与人员分支");
        approvePending(eve(), lisiProcess);
        assertEquals(审批通过, claimStatus(lisiClaim));
    }

    @Test
    void mappingFailureBlocksExplicitlyInsteadOfDefaultBranchAndBusinessTemplateStaysOffGenericEntry()
            throws Exception {
        long templateId = publishBoundExpenseTemplate(
                "映射失败与入口隔离审批", amountConditionDesign("totalAmount", "GT", "5000"));
        String templateName = "映射失败与入口隔离审批";
        String aliceToken = loginToken("alice");

        // 映射失败（报销单不存在）：条件字段提供方抛 201，不落审批行、不走默认分支。
        SysUser alice = user(2L, "alice", "小艾");
        BusinessApprovalStart command = new BusinessApprovalStart(
                alice, ExpenseBusinessTypes.CLAIM, 999999L, "missing-claim",
                "报销单号：999999", List.of(), List.of());
        BusinessException failure = assertThrows(BusinessException.class,
                () -> businessApprovalStarter.start(command));
        assertEquals(201, failure.getCode());
        assertEquals("条件字段映射失败：报销单不存在", failure.getMessage());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE business_type = 'expense.claim' "
                        + "AND business_id = 999999", Long.class));
        assertTrue(pendingOf(zhangsan()).isEmpty());

        // A08：业务模板不进入通用发起清单，旧链接/直接 startUp 不能绕过用途限制。
        String startable = mockMvc.perform(get("/admin/process/findStartable")
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(startable, "$.data[*].processTemplateList[*].name");
        assertTrue(names == null || !names.contains(templateName),
                "业务模板不得进入通用发起清单");
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":" + templateId + ",\"processTypeId\":1,"
                                + "\"formValues\":\"{\\\"formData\\\":{},\\\"formShowData\\\":{}}\","
                                + "\"idempotencyKey\":\"generic-expense-entry\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("业务单据请从业务页发起"));
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", Long.class, templateId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private String amountConditionDesign(String field, String operator, String value) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"报销金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"%s","operator":"%s","value":"%s"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """.formatted(field, operator, value);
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

    private long createClaim(String token, String reason, String amount) throws Exception {
        String body = "{\"reason\":\"" + reason + "\",\"items\":[{\"expenseDate\":\""
                + java.time.LocalDate.now() + "\",\"expenseType\":\"1\",\"amount\":" + amount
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

    private String snapshotFieldValue(long processId, String field) {
        String json = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        Object value = snapshot.field(field).orElseThrow().value();
        return value == null ? null : String.valueOf(value);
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

    private boolean processEnded(long processId) {
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
        return runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count() == 0;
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
