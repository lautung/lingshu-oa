package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 内置流程范例合同（#584，A13）：四个范例只复制结构，未绑定审批人/字段时禁止发布；
 * 管理员完成绑定后可保存、发布，金额分级与部门分流的代表性路径在只读模拟与真实 Flowable
 * 执行下保持一致。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class DesignExampleContractTest {

    private static final long FINANCE_ROLE_ID = 826L;
    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;

    private static final String AMOUNT_FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}}]
            """;

    private static final String DEPT_FORM_PROPS = """
            [{"type":"dept","field":"deptId","title":"申请部门","$required":true}]
            """;

    private static final String SINGLE_EXAMPLE = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"负责人审批",
               "approver":{"sourceType":""},"position":{"x":0,"y":0}}
            ]}
            """;

    private static final String SINGLE_EXAMPLE_BOUND = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}}
            ]}
            """;

    private static final String MULTI_EXAMPLE = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":""},"position":{"x":0,"y":0}},
              {"id":"node_2","type":"APPROVAL","name":"分管领导审批",
               "approver":{"sourceType":""},"position":{"x":180,"y":0}},
              {"id":"node_3","type":"APPROVAL","name":"总经理审批",
               "approver":{"sourceType":""},"position":{"x":360,"y":0}}
            ]}
            """;

    private static final String MULTI_EXAMPLE_BOUND = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}},
              {"id":"node_2","type":"APPROVAL","name":"分管领导审批",
               "approver":{"sourceType":"USER","targetId":3},"position":{"x":180,"y":0}},
              {"id":"node_3","type":"APPROVAL","name":"总经理审批",
               "approver":{"sourceType":"USER","targetId":5},"position":{"x":360,"y":0}}
            ]}
            """;

    private static final String AMOUNT_EXAMPLE_UNBOUND = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":""},"position":{"x":0,"y":0}},
              {"id":"cond_1","type":"CONDITION","name":"金额分级",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                            "approver":{"sourceType":""},"position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]},
               "position":{"x":180,"y":80}}
            ]}
            """;

    private static final String AMOUNT_EXAMPLE_BOUND = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}},
              {"id":"cond_1","type":"CONDITION","name":"金额分级",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                            "approver":{"sourceType":"ROLE","targetId":826},
                            "position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]},
               "position":{"x":180,"y":80}}
            ]}
            """;

    private static final String AMOUNT_EXAMPLE_APPROVERS_ONLY = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}},
              {"id":"cond_1","type":"CONDITION","name":"金额分级",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                            "approver":{"sourceType":"ROLE","targetId":826},
                            "position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]},
               "position":{"x":180,"y":80}}
            ]}
            """;

    private static final String DEPARTMENT_EXAMPLE_UNBOUND = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"部门分流",
               "branches":[
                 {"id":"branch_1","name":"属于指定部门",
                  "groups":[{"conditions":[{"field":"","operator":"IN","value":""}]}],
                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"指定部门负责人审批",
                            "approver":{"sourceType":""},"position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_2","type":"APPROVAL","name":"其他部门负责人审批",
                  "approver":{"sourceType":""},"position":{"x":0,"y":0}}
               ]},
               "position":{"x":0,"y":80}}
            ]}
            """;

    private static final String DEPARTMENT_EXAMPLE_BOUND = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"部门分流",
               "branches":[
                 {"id":"branch_1","name":"属于指定部门",
                  "groups":[{"conditions":[{"field":"deptId","operator":"IN","value":"801"}]}],
                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"指定部门负责人审批",
                            "approver":{"sourceType":"USER","targetId":3},
                            "position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_2","type":"APPROVAL","name":"其他部门负责人审批",
                  "approver":{"sourceType":"USER","targetId":5},
                  "position":{"x":0,"y":0}}
               ]},
               "position":{"x":0,"y":80}}
            ]}
            """;

    private static final String DEPARTMENT_EXAMPLE_APPROVERS_ONLY = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"部门分流",
               "branches":[
                 {"id":"branch_1","name":"属于指定部门",
                  "groups":[{"conditions":[{"field":"","operator":"IN","value":""}]}],
                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"指定部门负责人审批",
                            "approver":{"sourceType":"USER","targetId":3},
                            "position":{"x":0,"y":0}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_2","type":"APPROVAL","name":"其他部门负责人审批",
                  "approver":{"sourceType":"USER","targetId":5},
                  "position":{"x":0,"y":0}}
               ]},
               "position":{"x":0,"y":80}}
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

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @BeforeEach
    void seedFinanceRole() {
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (826, '财务负责人', 'finance_example', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
    }

    @AfterEach
    void clearFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        ContractFixtures.deleteAdHocRole(jdbcTemplate, FINANCE_ROLE_ID);
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void unboundExamplesCanBeSavedButPublishIsBlockedByMissingBindings() throws Exception {
        long single = saveVisual("范例-单级未绑定", SINGLE_EXAMPLE, "[]");
        expectPublishRejected(single, "审批节点[负责人审批]缺少审批人来源");

        long multi = saveVisual("范例-多级未绑定", MULTI_EXAMPLE, "[]");
        expectPublishRejected(multi, "审批节点[部门负责人审批]缺少审批人来源");

        long amount = saveVisual("范例-金额未绑定", AMOUNT_EXAMPLE_UNBOUND, AMOUNT_FORM_PROPS);
        expectPublishRejected(amount, "审批节点[部门负责人审批]缺少审批人来源");
        long amountMissingField = saveVisual(
                "范例-金额缺字段", AMOUNT_EXAMPLE_APPROVERS_ONLY, AMOUNT_FORM_PROPS);
        expectPublishRejected(amountMissingField, "条件分支[超过 5000 元加审]缺少条件字段");

        long department = saveVisual(
                "范例-部门未绑定", DEPARTMENT_EXAMPLE_UNBOUND, DEPT_FORM_PROPS);
        expectPublishRejected(department, "审批节点[指定部门负责人审批]缺少审批人来源");
        long departmentMissingField = saveVisual(
                "范例-部门缺字段", DEPARTMENT_EXAMPLE_APPROVERS_ONLY, DEPT_FORM_PROPS);
        expectPublishRejected(departmentMissingField, "条件分支[属于指定部门]缺少条件字段");

        for (long id : List.of(single, multi, amount, amountMissingField, department, departmentMissingField)) {
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, id));
        }
    }

    @Test
    void boundAmountExampleMatchesSimulationAndRealFlowableAtThresholds() throws Exception {
        long templateId = publishVisual(
                "范例-金额分级", AMOUNT_EXAMPLE_BOUND, AMOUNT_FORM_PROPS,
                Map.of("amount", "4999.99"));

        for (String amount : List.of("4999.99", "5000.00", "5000.01")) {
            boolean over = "5000.01".equals(amount);
            JsonNode run = simulate(templateId, 4L, Map.of("amount", amount));
            assertTrue(run.path("success").asBoolean(), amount + " 模拟应成功: " + run);
            List<JsonNode> steps = steps(run);
            assertEquals(over ? 3 : 2, steps.size(), amount + " 路径步骤数: " + run);
            assertEquals("node_1", steps.get(0).path("nodeId").asText());
            assertEquals(List.of("zhangsan"), usernames(steps.get(0)));
            JsonNode condition = steps.get(1);
            assertEquals("CONDITION", condition.path("nodeType").asText());
            assertEquals(over ? "branch_1" : "cond_1_default",
                    condition.path("selectedBranchId").asText());
            if (over) {
                JsonNode finance = steps.get(2);
                assertEquals("node_2", finance.path("nodeId").asText());
                assertEquals(List.of("eve"), usernames(finance));
            }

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
    void boundDepartmentExampleRoutesInAndOutOfDepartmentLikeSimulation() throws Exception {
        long templateId = publishVisual(
                "范例-部门分流", DEPARTMENT_EXAMPLE_BOUND, DEPT_FORM_PROPS,
                Map.of("deptId", "801"));

        for (String deptId : List.of("801", "802")) {
            boolean inDept = "801".equals(deptId);
            JsonNode run = simulate(templateId, 4L, Map.of("deptId", deptId));
            assertTrue(run.path("success").asBoolean(), deptId + " 模拟应成功: " + run);
            List<JsonNode> steps = steps(run);
            assertEquals(2, steps.size(), deptId + " 路径步骤数: " + run);
            assertEquals("cond_1", steps.get(0).path("nodeId").asText());
            assertEquals(inDept ? "branch_1" : "cond_1_default",
                    steps.get(0).path("selectedBranchId").asText());
            JsonNode approvalStep = steps.get(1);
            assertEquals(inDept ? "node_1" : "node_2", approvalStep.path("nodeId").asText());
            assertEquals(List.of(inDept ? "zhangsan" : "eve"), usernames(approvalStep));

            approval.startUp(lisi(), form(templateId, "{\"deptId\":\"" + deptId + "\"}"));
            Long processId = latestProcessId();
            SysUser expected = inDept ? zhangsan() : eve();
            SysUser other = inDept ? eve() : zhangsan();
            assertEquals(1, pendingOf(expected).size(), deptId + " 应分流到对应审批节点");
            assertTrue(pendingOf(other).isEmpty(), deptId + " 不应指派另一分支审批人");
            approve(expected);
            assertEquals(审批通过, processStatus(processId));
            jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", processId);
        }
    }

    @Test
    void boundSingleAndMultiExamplesPublishAndRunInDesignOrder() throws Exception {
        long singleId = publishVisual("范例-单级绑定", SINGLE_EXAMPLE_BOUND, "[]", Map.of());
        JsonNode singleRun = simulate(singleId, 4L, Map.of());
        assertTrue(singleRun.path("success").asBoolean(), singleRun.toString());
        assertEquals(1, steps(singleRun).size());
        assertEquals(List.of("zhangsan"), usernames(steps(singleRun).get(0)));
        approval.startUp(lisi(), form(singleId, "{}"));
        Long singleProcess = latestProcessId();
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(singleProcess));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", singleProcess);

        long multiId = publishVisual("范例-多级绑定", MULTI_EXAMPLE_BOUND, "[]", Map.of());
        JsonNode multiRun = simulate(multiId, 4L, Map.of());
        assertTrue(multiRun.path("success").asBoolean(), multiRun.toString());
        List<JsonNode> multiSteps = steps(multiRun);
        assertEquals(3, multiSteps.size());
        assertEquals(List.of("zhangsan"), usernames(multiSteps.get(0)));
        assertEquals(List.of("zhangsan"), usernames(multiSteps.get(1)));
        assertEquals(List.of("eve"), usernames(multiSteps.get(2)));
        approval.startUp(lisi(), form(multiId, "{}"));
        Long multiProcess = latestProcessId();
        assertEquals(1, pendingOf(zhangsan()).size(), "多级审批按设计顺序先到部门负责人");
        assertTrue(pendingOf(eve()).isEmpty());
        approve(zhangsan());
        assertEquals(审批中, processStatus(multiProcess));
        assertEquals(1, pendingOf(zhangsan()).size(), "连续同人节点保留第二次处理");
        approve(zhangsan());
        assertEquals(1, pendingOf(eve()).size(), "最后一级到指定人员");
        approve(eve());
        assertEquals(审批通过, processStatus(multiProcess));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", multiProcess);
    }

    private void expectPublishRejected(long templateId, String message) throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private long publishVisual(String name, String design, String formProps,
                               Map<String, Object> simulationTestData) throws Exception {
        long templateId = saveVisual(name, design, formProps);
        // 可视化版本发布前须有与当前内容一致的成功模拟（#582，ADR 0095）。
        JsonNode run = simulate(templateId, 4L, simulationTestData);
        assertTrue(run.path("success").asBoolean(), "绑定后模拟应成功: " + run);
        List<String> warnings = PublishTestSupport.checkWarningCodes(
                mockMvc, objectMapper, adminToken(), templateId);
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, templateId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision == null ? 0 : revision);
        body.put("releaseNote", "范例合同测试发布");
        if (!warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return templateId;
    }

    private long saveVisual(String name, String design, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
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

    private JsonNode simulate(long templateId, long applicantId, Map<String, Object> testData)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(response);
        assertNotNull(root.path("data"), response);
        return root.path("data");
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
        ProcessVo task = pendingOf(user).get(0);
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(task.getId());
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(user, decision);
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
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

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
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
