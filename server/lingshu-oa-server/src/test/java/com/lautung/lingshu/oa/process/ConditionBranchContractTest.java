package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通用表单金额条件分支合同（#576，A02/A03）：可视化发布生成排他网关 + 冻结条件 sidecar，
 * 真实 Flowable 按发起时快照与精确十进制判断走分支，异常金额明确失败不走默认分支。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ConditionBranchContractTest {

    private static final int 审批通过 = 2;
    private static final String FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}}]
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    private OaProcessTemplateService processTemplateService;

    private final ObjectMapper objectMapper = new ObjectMapper();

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
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 826");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = 826");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (826, '财务负责人', 'finance_conditional', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
    }

    @AfterEach
    void clearFixtures() {
        ContractFixtures.deleteAdHocRole(jdbcTemplate, 826L);
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void boundaryAmountsOnlyOverFiveThousandAddsFinanceApproval() throws Exception {
        long templateId = publishAmountTemplate(
                "金额条件报销审批",
                """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """);

        // 4999.99 与 5000.00：只有部门负责人审批，处理完直接通过。
        for (String amount : List.of("4999.99", "5000.00")) {
            approval.startUp(lisi(), form(templateId, amount));
            List<ProcessVo> zhangTasks = approvalListReader
                    .pending(new Page<>(1, 10), zhangsan()).getRecords();
            assertEquals(1, zhangTasks.size(), amount + " 应只指派部门负责人");
            assertTrue(approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().isEmpty(),
                    amount + " 不应触发财务审批");
            approvePending(zhangsan(), zhangTasks.get(0));
            assertEquals(审批通过, processStatus(latestProcessId()));
            assertTrue(approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().isEmpty());
            assertEquals(0L, runtimeService.createProcessInstanceQuery().count(),
                    amount + " 流程应已结束");
            jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());
        }

        // 5000.01：部门负责人后增加财务负责人审批。
        approval.startUp(lisi(), form(templateId, "5000.01"));
        List<ProcessVo> deptTasks = approvalListReader
                .pending(new Page<>(1, 10), zhangsan()).getRecords();
        assertEquals(1, deptTasks.size());
        approvePending(zhangsan(), deptTasks.get(0));
        List<ProcessVo> financeTasks = approvalListReader
                .pending(new Page<>(1, 10), eve()).getRecords();
        assertEquals(1, financeTasks.size(), "超过 5000 元应增加财务审批");
        assertEquals(1, JdbcTemplateStatus.of(jdbcTemplate, latestProcessId()),
                "财务审批未处理前应保持审批中");
        approvePending(eve(), financeTasks.get(0));
        assertEquals(审批通过, processStatus(latestProcessId()));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
    }

    @Test
    void snapshotIsFrozenAtInitiationWithExactAmount() throws Exception {
        long templateId = publishAmountTemplate("金额快照审批", amountDesign("5000"));

        approval.startUp(lisi(), form(templateId, "5000.01"));

        String snapshot = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?",
                String.class, latestProcessId());
        assertNotNull(snapshot);
        assertTrue(snapshot.contains("\"field\":\"amount\""), snapshot);
        assertTrue(snapshot.contains("\"value\":\"5000.01\""), snapshot);
        assertTrue(snapshot.contains("\"field\":\"applicantDeptId\""), snapshot);
        assertTrue(snapshot.contains("\"value\":\"801\""), snapshot);

        // 发起后业务/表单数据变化不改变已冻结快照：分流仍按发起时的 5000.01 走加审。
        jdbcTemplate.update("UPDATE oa_process SET form_values = ? WHERE id = ?",
                "{\"formData\":{\"amount\":\"1\"}}", latestProcessId());
        List<ProcessVo> deptTasks = approvalListReader
                .pending(new Page<>(1, 10), zhangsan()).getRecords();
        approvePending(zhangsan(), deptTasks.get(0));
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), eve())
                .getRecords().size(), "分流必须使用发起时冻结的快照，不随后续数据变化漂移");
    }

    @Test
    void publishRejectsIncompleteConditionMissingDefaultAndUnknownField() throws Exception {
        long missingDefault = saveVisualTemplate(
                "缺默认分支审批",
                """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[]}
                   ]}
                ]}
                """,
                FORM_PROPS);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + missingDefault)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件分支节点[金额分流]缺少默认分支"));

        long unknownField = saveVisualTemplate(
                "未知字段审批", amountDesign("5000").replace("\"field\":\"amount\"", "\"field\":\"ghost\""),
                FORM_PROPS);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + unknownField)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件字段[ghost]不存在"));

        long incomplete = saveVisualTemplate(
                "条件未填完审批", amountDesign("5000").replace("\"value\":\"5000\"", "\"value\":\"\""),
                FORM_PROPS);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + incomplete)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件分支[超过 5000 元加审]缺少判断阈值"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, missingDefault));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, unknownField));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, incomplete));
    }

    @Test
    void abnormalAmountFailsExplicitlyInsteadOfTakingDefaultBranch() throws Exception {
        long templateId = publishAmountTemplate("异常金额审批", amountDesign("5000"));

        for (String malformed : List.of("abc", "NaN", "Infinity")) {
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> approval.startUp(lisi(), form(templateId, malformed)), malformed);
            assertEquals(201, failure.getCode(), malformed);
            assertEquals("金额格式异常：字段[报销金额]", failure.getMessage(), malformed);
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM oa_process", Long.class));
            assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
            assertTrue(approvalListReader.pending(new Page<>(1, 10), zhangsan())
                    .getRecords().isEmpty());
        }
    }

    @Test
    void requiredAmountMissingBlocksInitiationAndOptionalMissingFallsToDefault() throws Exception {
        long requiredId = publishAmountTemplate("必填金额审批", amountDesign("5000"));
        BusinessException failure = assertThrows(BusinessException.class,
                () -> approval.startUp(lisi(), formWithoutAmount(requiredId)));
        assertEquals(201, failure.getCode());
        assertEquals("报销金额不能为空", failure.getMessage());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process", Long.class));

        // 可选金额为空：普通比较不命中，走默认分支（不增加财务审批）。
        String optionalProps = "[{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"报销金额\","
                + "\"props\":{\"precision\":2}}]";
        long optionalId = publishVisualTemplate("可选金额审批", amountDesign("5000"), optionalProps);
        approval.startUp(lisi(), formWithoutAmount(optionalId));
        List<ProcessVo> tasks = approvalListReader
                .pending(new Page<>(1, 10), zhangsan()).getRecords();
        assertEquals(1, tasks.size());
        approvePending(zhangsan(), tasks.get(0));
        assertEquals(审批通过, processStatus(latestProcessId()));
        assertTrue(approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().isEmpty());
    }

    @Test
    void branchPriorityUsesFirstMatchOrderFromDesign() throws Exception {
        // 优先级：>10000 在前（财务负责人 eve），>5000 在后（角色 821 剔除申请人 lisi 后只剩 zhangsan）。
        String reordered = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"high","name":"超过 10000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]},
                     {"id":"mid","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"部门二次复核",
                                "approver":{"sourceType":"ROLE","targetId":821}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        long templateId = publishVisualTemplate("优先级金额审批", reordered, FORM_PROPS);

        // 10000.00：第一条 >10000 不命中，命中第二条 >5000（zhangsan）。
        approval.startUp(lisi(), form(templateId, "10000.00"));
        approvePending(zhangsan(), approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0));
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().size());
        approvePending(zhangsan(), approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0));
        assertEquals(审批通过, processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        // 10000.01：第一条命中，走财务负责人 eve。
        approval.startUp(lisi(), form(templateId, "10000.01"));
        approvePending(zhangsan(), approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0));
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().size());
        assertTrue(approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().isEmpty());
    }

    @Test
    void forgedSystemFieldFormValuesCannotTamperRoutingAndSimulationMatchesReal() throws Exception {
        String formProps = """
                [{"type":"input","field":"applicantId","title":"伪造申请人"},
                 {"type":"input","field":"applicantDeptId","title":"伪造部门"}]
                """;
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"组织分流",
                   "branches":[
                     {"id":"forged_applicant","name":"伪造申请人命中",
                      "groups":[{"conditions":[{"field":"applicantId","operator":"IN","value":"5"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"USER","targetId":5}}]},
                     {"id":"trusted_dept","name":"真实部门命中",
                      "groups":[{"conditions":[{"field":"applicantDeptId","operator":"IN","value":"801"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"部门二次复核",
                                "approver":{"sourceType":"USER","targetId":3}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        long templateId = publishVisualTemplate("系统字段防篡改审批", design, formProps);

        // 模拟：即使手填伪造的系统字段值，快照也只取选定申请人 lisi（id=4，部门 801）。
        Map<String, Object> simulationBody = new LinkedHashMap<>();
        simulationBody.put("applicantId", 4L);
        simulationBody.put("testData", Map.of("applicantId", "5", "applicantDeptId", "999"));
        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode run = objectMapper.readTree(simulated).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        assertEquals("trusted_dept",
                run.path("steps").get(1).path("selectedBranchId").asText(), run.toString());
        assertEquals("zhangsan",
                run.path("steps").get(2).path("approvers").get(0).path("username").asText(),
                run.toString());

        // 真实发起：客户端在表单里提交伪造值，快照仍使用真实申请人/部门，走真实部门分支。
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"applicantId\":\"5\",\"applicantDeptId\":\"999\"}}");
        approval.startUp(lisi(), form);
        Long processId = latestProcessId();
        String snapshot = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        assertNotNull(snapshot);
        assertTrue(snapshot.contains("\"field\":\"applicantId\""), snapshot);
        assertTrue(snapshot.contains("\"value\":\"4\""), snapshot);
        assertTrue(snapshot.contains("\"field\":\"applicantDeptId\""), snapshot);
        assertTrue(snapshot.contains("\"value\":\"801\""), snapshot);
        assertTrue(!snapshot.contains("\"value\":\"999\""), snapshot);
        approvePending(zhangsan(),
                approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0));
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), zhangsan())
                .getRecords().size(), "真实部门分支应增加部门二次复核");
        assertTrue(approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().isEmpty(),
                "伪造申请人分支不应命中");
        approvePending(zhangsan(),
                approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().get(0));
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void leadingZeroOrgIdThresholdsPublishSimulateAndRouteLikeRuntime() throws Exception {
        String formProps = """
                [{"type":"input","field":"applicantDeptId","title":"申请部门"}]
                """;
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"部门分流",
                   "branches":[
                     {"id":"branch_1","name":"部门 801 命中",
                      "groups":[{"conditions":[
                        {"field":"applicantDeptId","operator":"IN","value":"0801"},
                        {"field":"applicantDeptId","operator":"IN","value":"801"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}
                   ]}}
                ]}
                """;
        long templateId = saveVisualTemplate("前导零组织阈值审批", design, formProps);
        Map<String, Object> simulationBody = new LinkedHashMap<>();
        simulationBody.put("applicantId", 4L);
        simulationBody.put("testData", Map.of());
        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode run = objectMapper.readTree(simulated).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        assertEquals("branch_1", run.path("steps").get(0).path("selectedBranchId").asText(),
                run.toString());

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{}}");
        approval.startUp(lisi(), form);
        long processId = latestProcessId();
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().size(),
                "前导零部门阈值应规范化为同一部门并命中分支");
        assertTrue(approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().isEmpty());
        approvePending(eve(), approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().get(0));
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void optionThresholdsPreserveSpacesCommasSemicolonsAndQuotesAcrossSimulationAndRealRouting()
            throws Exception {
        String formProps = """
                [{"type":"radio","field":"level","title":"级别","options":[
                   {"label":"纽约","value":"New York"},{"label":"含逗号","value":"A,B"}]},
                 {"type":"checkbox","field":"tags","title":"标签","options":[
                   {"label":"A,B","value":"A,B"},{"label":"C;D","value":"C;D"},
                   {"label":"引号","value":"__QUOTE__"}]}]
                """.replace("\"__QUOTE__\"", objectMapper.writeValueAsString("say \"hi\""));
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"选项分流",
                   "branches":[
                     {"id":"branch_1","name":"纽约与含逗号标签",
                      "groups":[{"conditions":[
                        {"field":"level","operator":"ONE_OF","value":"__LEVEL__"},
                        {"field":"tags","operator":"CONTAINS_ALL","value":"__TAGS__"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}
                   ]}}
                ]}
                """
                .replace("\"__LEVEL__\"", objectMapper.writeValueAsString("[\"New York\",\"A,B\"]"))
                .replace("\"__TAGS__\"", objectMapper.writeValueAsString(
                        "[\"A,B\",\"say \\\"hi\\\"\"]"));
        long templateId = saveVisualTemplate("无损选项阈值审批", design, formProps);
        Map<String, Object> simulationBody = new LinkedHashMap<>();
        simulationBody.put("applicantId", 4L);
        simulationBody.put("testData", Map.of(
                "level", "New York", "tags", List.of("A,B", "say \"hi\"")));
        String simulated = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(simulationBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode run = objectMapper.readTree(simulated).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        assertEquals("branch_1", run.path("steps").get(0).path("selectedBranchId").asText(),
                run.toString());

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues(objectMapper.writeValueAsString(Map.of("formData", Map.of(
                "level", "New York", "tags", List.of("A,B", "say \"hi\"")))));
        approval.startUp(lisi(), form);
        long processId = latestProcessId();
        assertEquals(1, approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().size(),
                "含空格/逗号/分号/引号的选项阈值应无损命中");
        assertTrue(approvalListReader.pending(new Page<>(1, 10), zhangsan()).getRecords().isEmpty());
        assertEquals("branch_1", jdbcTemplate.queryForObject(
                "SELECT selected_branch_id FROM oa_process_condition_record WHERE process_id = ?",
                String.class, processId));
        String fieldValues = jdbcTemplate.queryForObject(
                "SELECT field_values FROM oa_process_condition_record WHERE process_id = ?",
                String.class, processId);
        assertTrue(fieldValues.contains("New York"), fieldValues);
        assertTrue(fieldValues.contains("A,B"), fieldValues);
        assertTrue(fieldValues.contains("say \\\"hi\\\""), fieldValues);
        approvePending(eve(), approvalListReader.pending(new Page<>(1, 10), eve()).getRecords().get(0));
        assertEquals(审批通过, processStatus(processId));
    }

    private static String amountDesign(String threshold) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元加审",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"%s"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """.formatted(threshold);
    }

    private long publishAmountTemplate(String name, String design) throws Exception {
        return publishVisualTemplate(name, design, FORM_PROPS);
    }

    private long publishVisualTemplate(String name, String design, String formProps) throws Exception {
        long templateId = saveVisualTemplate(name, design, formProps);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        return templateId;
    }

    private long saveVisualTemplate(String name, String design, String formProps) throws Exception {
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
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private void approvePending(SysUser approver, ProcessVo task) {
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(task.getId());
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(approver, decision);
    }

    private ProcessFormVo form(long templateId, String amount) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"amount\":\"" + amount + "\"}}");
        return form;
    }

    private ProcessFormVo formWithoutAmount(long templateId) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{}}");
        return form;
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

    private static final class JdbcTemplateStatus {
        static int of(JdbcTemplate jdbcTemplate, Long processId) {
            return jdbcTemplate.queryForObject(
                    "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        }
    }
}
