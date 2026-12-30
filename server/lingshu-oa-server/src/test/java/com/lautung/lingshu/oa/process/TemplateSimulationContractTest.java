package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulation;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.simulation.ProcessTemplateSimulationService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器只读模拟运行与人员权限控制合同（#581，ADR 0094/0095，A04/A05/A12）：
 * <ul>
 *   <li>相同数据与组织状态下，模拟与真实 Flowable 的分支、节点与审批人一致；</li>
 *   <li>复用服务端条件判断、优先级、当前组织解析与三种自审策略，展示连续同人与无人异常；</li>
 *   <li>设计、模拟、发布分别授权；申请人选择与审批人展示受数据范围限制；</li>
 *   <li>模拟不读真实业务记录、不产生真实实例/待办/通知/历史/业务回写，只留必要操作审计；</li>
 *   <li>结果关联已保存版本与内容指纹，内容修改后旧结果失效。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateSimulationContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;
    private static final String TEST_BUSINESS_TYPE = "test.simulation";
    private static final long SIM_ROLE_SCOPE = 520L;
    private static final long SIM_USER_SCOPED = 521L;
    private static final long SIM_ROLE_PAGE_ONLY = 526L;
    private static final long SIM_ROLE_SIMULATE_ONLY = 527L;
    private static final long SIM_ROLE_EDIT_ONLY = 528L;
    private static final long SIM_ROLE_PUBLISH_ONLY = 529L;
    private static final long SIM_ROLE_SIM_OPERATOR = 520L;
    private static final long SIM_USER_PAGE_ONLY = 531L;
    private static final long SIM_USER_SIMULATE_ONLY = 532L;
    private static final long SIM_USER_EDIT_ONLY = 533L;
    private static final long SIM_USER_PUBLISH_ONLY = 534L;
    private static final List<Long> SIM_ROLES = List.of(
            SIM_ROLE_SCOPE, SIM_ROLE_PAGE_ONLY, SIM_ROLE_SIMULATE_ONLY,
            SIM_ROLE_EDIT_ONLY, SIM_ROLE_PUBLISH_ONLY);
    private static final List<Long> SIM_USERS = List.of(
            SIM_USER_SCOPED, SIM_USER_PAGE_ONLY, SIM_USER_SIMULATE_ONLY,
            SIM_USER_EDIT_ONLY, SIM_USER_PUBLISH_ONLY);
    private static final AtomicInteger TEST_PROVIDER_VALUES_CALLS = new AtomicInteger();

    private static final String AMOUNT_FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}},
             {"type":"input","field":"reason","title":"事由"}]
            """;

    private static final String AMOUNT_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                            "approver":{"sourceType":"USER","targetId":5}}]}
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
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private ProcessTemplateSimulationService simulationService;

    @TestConfiguration
    static class InMemoryRedisAndSimulationProviderConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }

        /** 模拟不得读取业务提供方取值：一旦 values 被调用就计数（测试断言为 0）。 */
        @Bean
        public ConditionFieldProvider simulationBusinessProvider() {
            return new ConditionFieldProvider() {
                @Override
                public String businessType() {
                    return TEST_BUSINESS_TYPE;
                }

                @Override
                public List<ConditionFieldDefinition> fields() {
                    return List.of(
                            ConditionFieldDefinition.of("totalAmount", "测试合计", ConditionFieldType.AMOUNT),
                            ConditionFieldDefinition.of("applicantDeptId", "申请部门", ConditionFieldType.DEPT),
                            ConditionFieldDefinition.of("applicantId", "申请人", ConditionFieldType.USER));
                }

                @Override
                public Map<String, Object> values(BusinessConditionContext context) {
                    TEST_PROVIDER_VALUES_CALLS.incrementAndGet();
                    return Map.of();
                }
            };
        }

        @Bean
        public BusinessApprovalCallback simulationBusinessCallback() {
            return new BusinessApprovalCallback() {
                @Override
                public String businessType() {
                    return TEST_BUSINESS_TYPE;
                }

                @Override
                public void onTerminal(Long businessId, BusinessApprovalOutcome outcome) {
                    // 测试业务类型无领域回写。
                }
            };
        }
    }

    @BeforeEach
    void resetCounters() {
        TEST_PROVIDER_VALUES_CALLS.set(0);
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        cleanSimulationRoles();
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    // ------------------------------------------------------------------
    // A02/A03：模拟与真实 Flowable 的分支/节点/审批人一致
    // ------------------------------------------------------------------

    @Test
    void amountBranchSimulationMatchesRealFlowableAcrossBoundaryAmounts() throws Exception {
        long templateId = publishVisual("模拟金额分流审批", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);

        for (String amount : List.of("4999.99", "5000.00", "5000.01")) {
            boolean over = "5000.01".equals(amount);
            JsonNode data = simulate(templateId, 4L, Map.of("amount", amount), adminToken());
            assertEquals(200, data.path("code").asInt(), data.toString());
            JsonNode run = data.path("data");
            assertTrue(run.path("success").asBoolean(), amount + " 模拟应成功: " + run);
            assertNotNull(run.path("contentFingerprint").asText(null));
            assertEquals(64, run.path("contentFingerprint").asText().length());

            List<JsonNode> steps = steps(run);
            assertEquals(over ? 3 : 2, steps.size(), amount + " 路径步骤数: " + run);
            assertEquals("node_1", steps.get(0).path("nodeId").asText());
            assertEquals(List.of("zhangsan"), usernames(steps.get(0)));
            JsonNode condition = steps.get(1);
            assertEquals("CONDITION", condition.path("nodeType").asText());
            assertEquals(over ? "branch_1" : "cond_1_default", condition.path("selectedBranchId").asText());
            if (over) {
                JsonNode finance = steps.get(2);
                assertEquals("node_2", finance.path("nodeId").asText());
                assertEquals(List.of("eve"), usernames(finance));
            }

            // 真实 Flowable：相同申请人与数据，走同一分支与审批人。
            approval.startUp(lisi(), form(templateId, "{\"amount\":\"" + amount + "\"}"));
            Long processId = latestProcessId();
            assertEquals(1, pendingOf(zhangsan()).size(), amount + " 真实执行应先由部门负责人处理");
            assertTrue(pendingOf(eve()).isEmpty(), amount + " 真实执行此时不应有财务待办");
            approve(zhangsan());
            if (over) {
                assertEquals(1, pendingOf(eve()).size(), amount + " 真实执行应增加财务审批");
                approve(eve());
            } else {
                assertTrue(pendingOf(eve()).isEmpty(), amount + " 真实执行不应增加财务审批");
            }
            assertEquals(审批通过, processStatus(processId));
            jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", processId);
        }
    }

    @Test
    void orSignCandidatesAndConsecutiveSameApproverMatchRealExecution() throws Exception {
        long roleTemplate = publishVisual("模拟或签审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"三人或签",
                   "approver":{"sourceType":"ROLE","targetId":823}}
                ]}
                """, "[]", null, null);

        JsonNode roleRun = simulate(roleTemplate, 2L, Map.of(), adminToken()).path("data");
        assertTrue(roleRun.path("success").asBoolean(), roleRun.toString());
        JsonNode roleStep = steps(roleRun).get(0);
        assertTrue(roleStep.path("candidate").asBoolean(), "多人候选应为或签");
        assertEquals(Set.of("zhangsan", "lisi", "eve"), new LinkedHashSet<>(usernames(roleStep)));

        // 真实 Flowable 或签：三个候选人都有待办，一人处理即结束。
        approval.startUp(alice(), form(roleTemplate, "{}"));
        assertEquals(1, pendingOf(zhangsan()).size());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(1, pendingOf(eve()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        // 连续同人：两个节点都由 zhangsan 处理，模拟提示重复，真实逐节点留两次记录。
        long consecutiveTemplate = publishVisual("模拟连续同人审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """, "[]", null, null);

        JsonNode consecutive = simulate(consecutiveTemplate, 2L, Map.of(), adminToken()).path("data");
        assertTrue(consecutive.path("success").asBoolean(), consecutive.toString());
        List<JsonNode> consecutiveSteps = steps(consecutive);
        assertEquals(2, consecutiveSteps.size());
        assertFalse(consecutiveSteps.get(0).path("consecutiveSameApprover").asBoolean());
        assertTrue(consecutiveSteps.get(1).path("consecutiveSameApprover").asBoolean());
        assertEquals("node_1", consecutiveSteps.get(1).path("consecutiveWithNodeId").asText());
        List<String> warnings = texts(consecutive.path("warnings"));
        assertTrue(warnings.stream().anyMatch(text -> text.contains("连续同人审批")
                        && text.contains("二审") && text.contains("一审") && text.contains("张三")),
                warnings.toString());

        approval.startUp(alice(), form(consecutiveTemplate, "{}"));
        Long consecutiveProcess = latestProcessId();
        approve(zhangsan());
        assertEquals(审批中, processStatus(consecutiveProcess));
        approve(zhangsan());
        assertEquals(审批通过, processStatus(consecutiveProcess));
        assertEquals(2L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, consecutiveProcess));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", consecutiveProcess);
    }

    // ------------------------------------------------------------------
    // A05：三种自审策略
    // ------------------------------------------------------------------

    @Test
    void selfApprovalModesMatchRealExecution() throws Exception {
        long deny = publishVisual("模拟禁止自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """, "[]", null, null);
        JsonNode denied = simulate(deny, 2L, Map.of(), adminToken()).path("data");
        assertFalse(denied.path("success").asBoolean());
        assertEquals("node_1", denied.path("errorNodeId").asText());
        assertEquals("START", denied.path("errorPhase").asText());
        assertEquals("第 1 步审批人无法解析（部门负责人）", denied.path("error").asText());
        BusinessException deniedReal = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(deny, "{}")));
        assertEquals(denied.path("error").asText(), deniedReal.getMessage());
        assertEquals(0L, processCountForTemplate(deny));

        long allow = publishVisual("模拟允许自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"ALLOW"}}
                ]}
                """, "[]", null, null);
        JsonNode allowed = simulate(allow, 2L, Map.of(), adminToken()).path("data");
        assertTrue(allowed.path("success").asBoolean(), allowed.toString());
        assertEquals(List.of("alice"), usernames(steps(allowed).get(0)));
        approval.startUp(alice(), form(allow, "{}"));
        assertEquals(1, pendingOf(alice()).size());
        approve(alice());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        long transfer = publishVisual("模拟自审转交", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":3}}
                ]}
                """, "[]", null, null);
        JsonNode transferred = simulate(transfer, 2L, Map.of(), adminToken()).path("data");
        assertTrue(transferred.path("success").asBoolean(), transferred.toString());
        assertEquals(List.of("zhangsan"), usernames(steps(transferred).get(0)));
        approval.startUp(alice(), form(transfer, "{}"));
        assertTrue(pendingOf(alice()).isEmpty());
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());
    }

    @Test
    void largeSimulationInputPersistsWhileOversizedRunIsRejectedWithoutDirtyRows() throws Exception {
        long id = saveVisual("大测试数据模拟", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """, "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"事由\"}]", null, null);
        String large = "a".repeat(70_000);
        JsonNode ok = simulate(id, 4L, Map.of("reason", large), adminToken());
        assertTrue(ok.path("data").path("success").asBoolean(), ok.toString());
        String storedTestData = jdbcTemplate.queryForObject(
                "SELECT test_data FROM oa_process_template_simulation WHERE process_template_id = ?",
                String.class, id);
        String storedResult = jdbcTemplate.queryForObject(
                "SELECT result FROM oa_process_template_simulation WHERE process_template_id = ?",
                String.class, id);
        assertTrue(storedTestData.length() > 65_535, "测试数据应能超过 TEXT 上限落库");
        assertTrue(storedResult.length() > 65_535, "模拟结果应能超过 TEXT 上限落库");

        long before = count("SELECT COUNT(*) FROM oa_process_template_simulation");
        String oversized = "b".repeat(1_200_000);
        JsonNode rejected = simulateWithRaw(id, 4L, Map.of("reason", oversized), adminToken());
        assertEquals(201, rejected.path("code").asInt(), rejected.toString());
        assertTrue(rejected.path("message").asText().contains("超过大小上限"),
                rejected.path("message").asText());
        assertEquals(before, count("SELECT COUNT(*) FROM oa_process_template_simulation"));
    }

    // ------------------------------------------------------------------
    // A04：首节点/中途无人可审、修复重试
    // ------------------------------------------------------------------

    @Test
    void noOneCanApproveFailsAtFirstOrMidwayAndRetrySucceedsAfterFix() throws Exception {
        long firstNode = publishVisual("模拟首节点无人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """, "[]", null, null);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        JsonNode firstFailure = simulate(firstNode, 2L, Map.of(), adminToken()).path("data");
        assertFalse(firstFailure.path("success").asBoolean());
        assertEquals("node_1", firstFailure.path("errorNodeId").asText());
        assertEquals("START", firstFailure.path("errorPhase").asText());
        assertEquals("第 1 步审批人无法解析（指定人员）", firstFailure.path("error").asText());
        BusinessException realFirst = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(firstNode, "{}")));
        assertEquals(firstFailure.path("error").asText(), realFirst.getMessage());
        assertEquals(0L, processCountForTemplate(firstNode));

        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        JsonNode firstFixed = simulate(firstNode, 2L, Map.of(), adminToken()).path("data");
        assertTrue(firstFixed.path("success").asBoolean(), firstFixed.toString());
        assertEquals(List.of("lisi"), usernames(steps(firstFixed).get(0)));
        approval.startUp(alice(), form(firstNode, "{}"));
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        long midway = publishVisual("模拟中途无人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """, "[]", null, null);
        approval.startUp(alice(), form(midway, "{}"));
        Long processId = latestProcessId();
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");

        JsonNode midwayFailure = simulate(midway, 2L, Map.of(), adminToken()).path("data");
        assertFalse(midwayFailure.path("success").asBoolean());
        assertEquals("node_2", midwayFailure.path("errorNodeId").asText());
        assertEquals("MIDWAY", midwayFailure.path("errorPhase").asText());
        assertEquals("第 2 步审批人无法解析（指定人员）", midwayFailure.path("error").asText());
        List<JsonNode> midwaySteps = steps(midwayFailure);
        assertEquals(2, midwaySteps.size());
        assertNull(midwaySteps.get(0).path("error").asText(null));

        BusinessException realMidway = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals(midwayFailure.path("error").asText(), realMidway.getMessage());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size(), "失败的处理不销毁原待办，可修复后重试");

        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        JsonNode fixedRun = simulate(midway, 2L, Map.of(), adminToken()).path("data");
        assertTrue(fixedRun.path("success").asBoolean(), fixedRun.toString());
        assertEquals(2, steps(fixedRun).size());
        approve(zhangsan());
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", processId);

        // 角色排除申请人后无人可审：申请人是角色唯一成员时明确标注角色解析失败。
        long roleSelf = publishVisual("模拟角色排除申请人无人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":825}}
                ]}
                """, "[]", null, null);
        JsonNode roleFailure = simulate(roleSelf, 2L, Map.of(), adminToken()).path("data");
        assertFalse(roleFailure.path("success").asBoolean());
        assertEquals("node_1", roleFailure.path("errorNodeId").asText());
        assertEquals("第 1 步审批人无法解析（角色）", roleFailure.path("error").asText());
        assertThrows(BusinessException.class, () -> approval.startUp(alice(), form(roleSelf, "{}")));
    }

    // ------------------------------------------------------------------
    // A12：只读、不读真实业务记录、无真实副作用、审计不落测试输入
    // ------------------------------------------------------------------

    @Test
    void simulationIsReadOnlyNeverReadsBusinessRecordsAndAuditsWithoutTestInput() throws Exception {
        long generic = publishVisual("模拟只读审批", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);
        long simRowsAfterPublish = count("SELECT COUNT(*) FROM oa_process_template_simulation");
        long beforeProcess = count("SELECT COUNT(*) FROM oa_process");
        long beforeRecords = count("SELECT COUNT(*) FROM oa_process_record");
        long beforeCc = count("SELECT COUNT(*) FROM oa_process_cc");
        long beforeAttachments = count("SELECT COUNT(*) FROM oa_attachment");
        long beforeNotice = count("SELECT COUNT(*) FROM oa_notice");
        long beforeOperLog = count("SELECT COUNT(*) FROM sys_oper_log");

        String secretInput = "秘密测试输入-甲";
        JsonNode run = simulate(generic, 4L,
                Map.of("amount", "5000.01", "reason", secretInput), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());

        // 失败运行也不产生真实副作用，且同样落一条模拟记录。
        JsonNode failed = simulate(generic, 4L, Map.of("amount", "abc"), adminToken()).path("data");
        assertFalse(failed.path("success").asBoolean());
        assertEquals("金额格式异常：字段[报销金额]", failed.path("error").asText());

        assertEquals(beforeProcess, count("SELECT COUNT(*) FROM oa_process"));
        assertEquals(beforeRecords, count("SELECT COUNT(*) FROM oa_process_record"));
        assertEquals(beforeCc, count("SELECT COUNT(*) FROM oa_process_cc"));
        assertEquals(beforeAttachments, count("SELECT COUNT(*) FROM oa_attachment"));
        assertEquals(beforeNotice, count("SELECT COUNT(*) FROM oa_notice"));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count(), "模拟不得启动真实实例");
        assertEquals(0L, taskService.createTaskQuery().count(), "模拟不得产生待办");
        assertEquals(0L, historyService.createHistoricProcessInstanceQuery().count(), "模拟不得写审批历史");
        assertEquals(simRowsAfterPublish + 2, count("SELECT COUNT(*) FROM oa_process_template_simulation"),
                "成功与失败运行都应记录");

        // 必要操作审计：每次模拟一行，但不把测试数据写进日志参数。
        assertEquals(beforeOperLog + 2, count("SELECT COUNT(*) FROM sys_oper_log"));
        List<Map<String, Object>> logs = jdbcTemplate.queryForList(
                "SELECT title, oper_param FROM sys_oper_log ORDER BY id DESC LIMIT 2");
        for (Map<String, Object> log : logs) {
            assertEquals("审批模板·模拟运行", String.valueOf(log.get("title")));
            String operParam = String.valueOf(log.get("oper_param"));
            assertFalse(operParam.contains(secretInput), "操作日志不得记录测试输入: " + operParam);
            assertFalse(operParam.contains("5000.01"), "操作日志不得记录测试输入: " + operParam);
        }

        // 业务字段（含真实报销单）只取手填测试值，不调用业务提供方、不读 expense_claim。
        long business = publishVisual("模拟业务字段审批", """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"加审",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"默认复核",
                      "approver":{"sourceType":"USER","targetId":5}}
                   ]}}
                ]}
                """, "[]", "BUSINESS", TEST_BUSINESS_TYPE);
        long beforeSimRows = count("SELECT COUNT(*) FROM oa_process_template_simulation");
        JsonNode bizRun = simulate(business, 4L, Map.of("totalAmount", "5000.01"), adminToken()).path("data");
        assertTrue(bizRun.path("success").asBoolean(), bizRun.toString());
        assertEquals("branch_1", steps(bizRun).get(0).path("selectedBranchId").asText());
        assertEquals(0, TEST_PROVIDER_VALUES_CALLS.get(), "模拟不得调用业务字段提供方读取真实记录");
        assertEquals(beforeSimRows + 1, count("SELECT COUNT(*) FROM oa_process_template_simulation"));

        // 真实报销单业务类型在没有报销记录时也能按手填值模拟，证明不读取 expense_claim。
        long expenseTemplate = publishVisual("模拟报销单字段审批", """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"报销金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"默认复核",
                      "approver":{"sourceType":"USER","targetId":5}}
                   ]}}
                ]}
                """, "[]", "BUSINESS", "expense.claim");
        long beforeExpense = count("SELECT COUNT(*) FROM expense_claim");
        JsonNode expenseRun = simulate(expenseTemplate, 4L,
                Map.of("totalAmount", "5000.01"), adminToken()).path("data");
        assertTrue(expenseRun.path("success").asBoolean(), expenseRun.toString());
        assertEquals("branch_1", steps(expenseRun).get(0).path("selectedBranchId").asText());
        assertEquals(List.of("eve"), usernames(steps(expenseRun).get(1)));
        assertEquals(beforeExpense, count("SELECT COUNT(*) FROM expense_claim"));
    }

    // ------------------------------------------------------------------
    // A12：设计/模拟/发布权限分离；申请人选择与审批人展示范围
    // ------------------------------------------------------------------

    @Test
    void designSimulateAndPublishPermissionsAreAuthorizedSeparately() throws Exception {
        grantBackoffice(SIM_ROLE_SIMULATE_ONLY, SIM_USER_SIMULATE_ONLY, "sim-simulate-only",
                "/system/processSet/processTemplate", "process:template:simulate");
        grantBackoffice(SIM_ROLE_EDIT_ONLY, SIM_USER_EDIT_ONLY, "sim-edit-only",
                "/system/processSet/processTemplate", "process:template:edit");
        grantBackoffice(SIM_ROLE_PUBLISH_ONLY, SIM_USER_PUBLISH_ONLY, "sim-publish-only",
                "/system/processSet/processTemplate", "process:template:publish");
        grantBackoffice(SIM_ROLE_PAGE_ONLY, SIM_USER_PAGE_ONLY, "sim-page-only",
                "/system/processSet/processTemplate", null);

        long templateId = saveVisual("模拟权限分离模板", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);
        String simulateOnly = authTokens.token(SIM_USER_SIMULATE_ONLY, "sim-simulate-only");
        String editOnly = authTokens.token(SIM_USER_EDIT_ONLY, "sim-edit-only");
        String publishOnly = authTokens.token(SIM_USER_PUBLISH_ONLY, "sim-publish-only");
        String pageOnly = authTokens.token(SIM_USER_PAGE_ONLY, "sim-page-only");

        // 模拟权：可列申请人、可运行模拟；不能改设计、不能发布。
        mockMvc.perform(get("/admin/process/processTemplate/simulate/applicants")
                        .header("token", simulateOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        JsonNode allowed = simulateWithRaw(templateId, 4L, Map.of("amount", "5000.01"), simulateOnly);
        assertEquals(200, allowed.path("code").asInt());
        assertTrue(allowed.path("data").path("success").asBoolean());
        expectCode(put("/admin/process/processTemplate/update")
                .header("token", simulateOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateBody(templateId, null, AMOUNT_FORM_PROPS, null))), 205);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", simulateOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 设计权：可保存设计；不能模拟、不能发布。
        expectCode(put("/admin/process/processTemplate/update")
                .header("token", editOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateBody(templateId, AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null))), 200);
        expectCode(post("/admin/process/processTemplate/simulate/" + templateId)
                .header("token", editOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(simulationBody(4L, Map.of("amount", "5000.01")))), 205);
        mockMvc.perform(get("/admin/process/processTemplate/simulate/applicants")
                        .header("token", editOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", editOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 发布权：可发布（先由有模拟权的管理员留下成功模拟依据）；不能模拟、不能改设计。
        long publishTemplate = saveVisual("模拟权限发布模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """, "[]", null, null);
        JsonNode publishEvidence = simulate(publishTemplate, 4L, Map.of(), adminToken());
        assertTrue(publishEvidence.path("data").path("success").asBoolean(),
                publishEvidence.toString());
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + publishTemplate)
                        .header("token", publishOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        expectCode(put("/admin/process/processTemplate/update")
                .header("token", publishOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateBody(publishTemplate, AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null))), 205);
        expectCode(post("/admin/process/processTemplate/simulate/" + publishTemplate)
                .header("token", publishOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(simulationBody(4L, Map.of("amount", "5000.01")))), 205);

        // 仅页面读权：模拟端点仍被拒绝（不凭模板读权限放行）。
        mockMvc.perform(get("/admin/process/processTemplate/get/" + templateId)
                        .header("token", pageOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/process/processTemplate/simulate/applicants")
                        .header("token", pageOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
        expectCode(post("/admin/process/processTemplate/simulate/" + templateId)
                .header("token", pageOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(simulationBody(4L, Map.of("amount", "5000.01")))), 205);

        // 未登录仍走认证拒绝（401/208）。
        mockMvc.perform(post("/admin/process/processTemplate/simulate/" + templateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody(4L, Map.of()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void applicantSelectionAndApproverDisplayRespectOperatorDataScope() throws Exception {
        insertSimUser(SIM_USER_SCOPED, "sim-scoped", "范围模拟员", 801L);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, '模拟范围角色', 'sim_scope_role', 3, 0)", SIM_ROLE_SCOPE);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                SIM_ROLE_SCOPE, SIM_USER_SCOPED);
        grantMenu(SIM_ROLE_SCOPE, "/system/processSet/processTemplate");
        grantMenu(SIM_ROLE_SCOPE, "process:template:simulate");
        String scopedToken = authTokens.token(SIM_USER_SCOPED, "sim-scoped");

        // 可选 applicant：部门 801 的启用用户（含本人/张三/李四），不含 804 的 alice 与 802 的 eve。
        String applicantsBody = mockMvc.perform(get("/admin/process/processTemplate/simulate/applicants")
                        .header("token", scopedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<String> applicantUsernames = new ArrayList<>();
        for (JsonNode row : objectMapper.readTree(applicantsBody).path("data")) {
            applicantUsernames.add(row.path("username").asText());
        }
        assertTrue(applicantUsernames.containsAll(List.of("sim-scoped", "zhangsan", "lisi")),
                applicantUsernames.toString());
        assertFalse(applicantUsernames.contains("alice"), applicantUsernames.toString());
        assertFalse(applicantUsernames.contains("eve"), applicantUsernames.toString());

        // 选择范围外申请人被拒绝。
        long scopeTemplate = publishVisual("范围申请人审批", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);
        JsonNode outOfScope = simulateWithRaw(scopeTemplate, 2L, Map.of(), scopedToken);
        assertEquals(201, outOfScope.path("code").asInt());
        assertEquals("无权选择该申请人", outOfScope.path("message").asText());

        // 审批人可见范围：部门内 zhangsan 可见，部门外 alice 隐藏身份信息。
        long templateId = publishVisual("范围审批人展示模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门内审批",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"部门外审批",
                   "approver":{"sourceType":"USER","targetId":2}}
                ]}
                """, "[]", null, null);
        JsonNode scopedRun = simulateWithRaw(templateId, 4L, Map.of(), scopedToken).path("data");
        assertTrue(scopedRun.path("success").asBoolean(), scopedRun.toString());
        List<JsonNode> scopedSteps = steps(scopedRun);
        JsonNode visibleApprover = scopedSteps.get(0).path("approvers").get(0);
        assertTrue(visibleApprover.path("visible").asBoolean());
        assertEquals("zhangsan", visibleApprover.path("username").asText());
        assertEquals("张三", visibleApprover.path("name").asText());
        JsonNode hiddenApprover = scopedSteps.get(1).path("approvers").get(0);
        assertFalse(hiddenApprover.path("visible").asBoolean());
        assertTrue(hiddenApprover.path("id").isMissingNode() || hiddenApprover.path("id").isNull());
        assertTrue(hiddenApprover.path("username").isMissingNode() || hiddenApprover.path("username").isNull());
        assertTrue(hiddenApprover.path("name").isMissingNode() || hiddenApprover.path("name").isNull());

        // 无数据范围限制的管理员可以看到同一审批人信息。
        JsonNode adminRun = simulate(templateId, 4L, Map.of(), adminToken()).path("data");
        JsonNode adminHidden = steps(adminRun).get(1).path("approvers").get(0);
        assertTrue(adminHidden.path("visible").asBoolean());
        assertEquals("alice", adminHidden.path("username").asText());
        assertEquals("小艾", adminHidden.path("name").asText());
    }

    // ------------------------------------------------------------------
    // 结果关联已保存内容与内容指纹失效
    // ------------------------------------------------------------------

    @Test
    void simulationResultTracksSavedContentFingerprintAndInvalidatesAfterChanges() throws Exception {
        long templateId = saveVisual("模拟指纹模板", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);
        JsonNode first = simulate(templateId, 4L, Map.of("amount", "5000.01"), adminToken()).path("data");
        assertTrue(first.path("success").asBoolean(), first.toString());
        String firstFingerprint = first.path("contentFingerprint").asText();
        assertEquals(64, firstFingerprint.length());
        assertTrue(simulationService.hasCurrentSuccessfulSimulation(templateId));

        ProcessTemplateSimulation stored = simulationService.latestRun(templateId).orElseThrow();
        assertEquals(templateId, stored.getProcessTemplateId());
        assertEquals(firstFingerprint, stored.getContentFingerprint());
        assertEquals(1, stored.getSuccess());
        assertNotNull(stored.getResult());
        assertNotNull(stored.getTestData());
        assertTrue(stored.getTestData().contains("5000.01"));
        assertTrue(stored.getResult().contains("steps"));

        // 修改流程/条件：阈值改为 5001，旧指纹失效。
        String changedDesign = AMOUNT_DESIGN.replace("\"value\":\"5000\"", "\"value\":\"5001\"");
        putExtra(updateBody(templateId, changedDesign, AMOUNT_FORM_PROPS, null), adminToken(), 200);
        assertFalse(simulationService.hasCurrentSuccessfulSimulation(templateId),
                "流程/条件变更后旧模拟结果不得继续有效");
        JsonNode second = simulate(templateId, 4L, Map.of("amount", "5000.01"), adminToken()).path("data");
        assertTrue(second.path("success").asBoolean(), second.toString());
        String secondFingerprint = second.path("contentFingerprint").asText();
        assertNotEquals(firstFingerprint, secondFingerprint);
        assertEquals("cond_1_default", steps(second).get(1).path("selectedBranchId").asText());
        assertTrue(simulationService.hasCurrentSuccessfulSimulation(templateId));

        // 修改相关表单字段（标题变化）同样使旧结果失效。
        String renamedForm = AMOUNT_FORM_PROPS.replace("\"title\":\"报销金额\"", "\"title\":\"新金额名称\"");
        putExtra(updateBody(templateId, changedDesign, renamedForm, null), adminToken(), 200);
        assertFalse(simulationService.hasCurrentSuccessfulSimulation(templateId),
                "表单字段变更后旧模拟结果不得继续有效");
        JsonNode third = simulate(templateId, 4L, Map.of("amount", "5001.01"), adminToken()).path("data");
        assertTrue(third.path("success").asBoolean(), third.toString());
        assertNotEquals(secondFingerprint, third.path("contentFingerprint").asText());

        // 修改审批人/自审策略也在指纹覆盖范围内。
        String changedApprover = AMOUNT_DESIGN.replace("\"targetId\":5", "\"targetId\":4");
        putExtra(updateBody(templateId, changedApprover, AMOUNT_FORM_PROPS, null), adminToken(), 200);
        assertFalse(simulationService.hasCurrentSuccessfulSimulation(templateId));

        // 内容恢复到与第二次模拟完全一致时，该指纹的成功证据重新对应已保存内容。
        putExtra(updateBody(templateId, changedDesign, AMOUNT_FORM_PROPS, null), adminToken(), 200);
        assertTrue(simulationService.hasCurrentSuccessfulSimulation(templateId));
    }

    @Test
    void simulationRejectsUploadTemplatesUnknownFieldsAndStopsOnInvalidCondition() throws Exception {
        Map<String, Object> uploadBody = new LinkedHashMap<>();
        uploadBody.put("name", "模拟上传模板");
        uploadBody.put("processTypeId", 1);
        uploadBody.put("processSource", "UPLOAD");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(uploadBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long uploadId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, "模拟上传模板");
        JsonNode uploadRun = simulateWithRaw(uploadId, 4L, Map.of(), adminToken());
        assertEquals(201, uploadRun.path("code").asInt());
        assertEquals("流程 zip 模板不提供模拟运行", uploadRun.path("message").asText());

        long templateId = publishVisual("模拟异常条件模板", AMOUNT_DESIGN, AMOUNT_FORM_PROPS, null, null);
        // 必填缺失：与真实发起同一文案。
        JsonNode missing = simulate(templateId, 4L, Map.of(), adminToken()).path("data");
        assertFalse(missing.path("success").asBoolean());
        assertEquals("报销金额不能为空", missing.path("error").asText());

        // 必填缺失在真实发起同样被拒。
        BusinessException requiredReal = assertThrows(BusinessException.class,
                () -> approval.startUp(lisi(), form(templateId, "{}")));
        assertEquals(missing.path("error").asText(), requiredReal.getMessage());

        // 未知测试字段：显式报错。
        JsonNode unknown = simulate(templateId, 4L, Map.of("amount", "5000", "ghost", "1"), adminToken()).path("data");
        assertFalse(unknown.path("success").asBoolean());
        assertTrue(unknown.path("error").asText().contains("ghost"), unknown.toString());

        // 异常金额：明确报错且不走默认分支，与真实发起一致。
        JsonNode abnormal = simulate(templateId, 4L, Map.of("amount", "abc"), adminToken()).path("data");
        assertFalse(abnormal.path("success").asBoolean());
        assertEquals("金额格式异常：字段[报销金额]", abnormal.path("error").asText());
        assertTrue(steps(abnormal).isEmpty(), "格式异常应在进入流程前停止");
        BusinessException abnormalReal = assertThrows(BusinessException.class,
                () -> approval.startUp(lisi(), form(templateId, "{\"amount\":\"abc\"}")));
        assertEquals(abnormal.path("error").asText(), abnormalReal.getMessage());
        assertEquals(0L, processCountForTemplate(templateId));

        // 条件阈值异常：在条件节点显式失败并定位节点，不走默认分支（未发布保存可含未校验阈值）。
        long badThreshold = saveVisual("模拟阈值异常模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"异常阈值",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"not-a-number"}]}],
                      "nodes":[]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, AMOUNT_FORM_PROPS, null, null);
        JsonNode thresholdFailure = simulate(badThreshold, 4L, Map.of("amount", "5000"), adminToken()).path("data");
        assertFalse(thresholdFailure.path("success").asBoolean());
        assertEquals("cond_1", thresholdFailure.path("errorNodeId").asText());
        assertEquals("条件字段[报销金额]判断阈值无效", thresholdFailure.path("error").asText());
        List<JsonNode> thresholdSteps = steps(thresholdFailure);
        assertEquals(2, thresholdSteps.size());
        assertEquals("cond_1", thresholdSteps.get(1).path("nodeId").asText());
        assertEquals("条件字段[报销金额]判断阈值无效", thresholdSteps.get(1).path("error").asText());
    }

    @Test
    void requiredNonConditionFormFieldDoesNotBlockSimulationOrPublish() throws Exception {
        String formProps = """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}},
                 {"type":"datePicker","field":"range","title":"日期区间","$required":true,
                  "props":{"type":"daterange"}}]
                """;
        long templateId = saveVisual("模拟必填日期区间模板", AMOUNT_DESIGN, formProps, null, null);

        JsonNode withoutRange = simulate(templateId, 4L, Map.of("amount", "5000.01"), adminToken())
                .path("data");
        assertTrue(withoutRange.path("success").asBoolean(), withoutRange.toString());
        JsonNode withRange = simulate(templateId, 4L,
                Map.of("amount", "5000.01", "range", List.of("2026-03-01", "2026-03-02")),
                adminToken()).path("data");
        assertTrue(withRange.path("success").asBoolean(), withRange.toString());
        assertEquals(List.of("node_1", "cond_1", "node_2"),
                steps(withRange).stream().map(step -> step.path("nodeId").asText()).toList());
        String fieldsText = withRange.path("fields").toString();
        assertTrue(fieldsText.contains("\"field\":\"amount\""), fieldsText);
        assertFalse(fieldsText.contains("\"field\":\"range\""), fieldsText);

        JsonNode missingRequired = simulate(templateId, 4L, Map.of(), adminToken()).path("data");
        assertFalse(missingRequired.path("success").asBoolean());
        assertEquals("报销金额不能为空", missingRequired.path("error").asText());

        PublishTestSupport.simulateAndPublish(
                mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));

        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"amount\":\"5000.01\","
                + "\"range\":[\"2026-03-01\",\"2026-03-02\"]}}");
        approval.startUp(lisi(), form);
        Long processId = latestProcessId();
        approve(zhangsan());
        assertEquals(1, pendingOf(eve()).size(), "真实发起应命中金额分支增加财务审批");
        approve(eve());
        assertEquals(审批通过, processStatus(processId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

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

    private long publishVisual(String name, String design, String formProps,
                               String purpose, String businessType) throws Exception {
        long id = saveVisual(name, design, formProps, purpose, businessType);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, id);
        return id;
    }

    private Map<String, Object> updateBody(long id, String design, String formProps, String purpose) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        body.put("revision", jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, id));
        body.put("name", "模拟更新模板");
        body.put("processTypeId", 1);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        if (design != null) {
            body.put("designDefinition", design);
            body.put("processSource", "VISUAL");
        }
        if (purpose != null) {
            body.put("purpose", purpose);
        }
        return body;
    }

    private void putExtra(Map<String, Object> body, String token, int expectedCode) throws Exception {
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private void expectCode(org.springframework.test.web.servlet.RequestBuilder request,
                            int expectedCode) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private Map<String, Object> simulationBody(long applicantId, Map<String, Object> testData) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        return body;
    }

    private JsonNode simulate(long versionId, long applicantId,
                              Map<String, Object> testData, String token) throws Exception {
        JsonNode response = simulateWithRaw(versionId, applicantId, testData, token);
        assertEquals(200, response.path("code").asInt(), response.toString());
        return response;
    }

    private JsonNode simulateWithRaw(long versionId, long applicantId,
                                     Map<String, Object> testData, String token) throws Exception {
        String body = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody(applicantId, testData))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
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
                if (!approver.path("username").isMissingNode() && !approver.path("username").isNull()) {
                    names.add(approver.path("username").asText());
                }
            }
        }
        return names;
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array.isArray()) {
            array.forEach(node -> values.add(node.asText()));
        }
        return values;
    }

    private ProcessFormVo form(long templateId, String formDataJson) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":" + formDataJson + "}");
        return form;
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 20), user).getRecords();
    }

    private void approve(SysUser user) {
        List<ProcessVo> pending = pendingOf(user);
        assertFalse(pending.isEmpty(), user.getUsername() + " 应有待处理任务");
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(pending.get(0).getId());
        decision.setTaskId(pending.get(0).getTaskId());
        decision.setStatus(1);
        approval.approve(user, decision);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private long processCountForTemplate(long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", Long.class, templateId);
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private void grantBackoffice(long roleId, long userId, String username,
                                 String pagePath, String permission) {
        insertSimUser(userId, username, username, 801L);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0)", roleId, username, username.replace('-', '_'));
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                roleId, userId);
        grantMenu(roleId, pagePath);
        if (permission != null) {
            grantMenu(roleId, permission);
        }
    }

    private void insertSimUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", id);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, is_deleted) "
                + "VALUES (?, ?, '', ?, 1, ?, 0)", id, username, name, deptId);
    }

    private void grantMenu(long roleId, String pagePathOrPerm) {
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE (path = ? OR perms = ?) AND is_deleted = 0 ORDER BY id LIMIT 1",
                Integer.class, pagePathOrPerm, pagePathOrPerm);
        assertNotNull(menuId, "缺少菜单/按钮种子: " + pagePathOrPerm);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void cleanSimulationRoles() {
        for (Long roleId : SIM_ROLES) {
            jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
            jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", roleId);
            jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", roleId);
        }
        for (Long userId : SIM_USERS) {
            jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", userId);
        }
    }

    private static SysUser alice() {
        return user(2L, "alice", "小艾");
    }

    private static SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
    }

    private static SysUser eve() {
        return user(5L, "eve", "小叶");
    }

    private static SysUser user(long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
