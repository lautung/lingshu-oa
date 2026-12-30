package com.lautung.lingshu.oa.process;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.condition.ConditionRecordRecorder;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.simulation.ProcessTemplateSimulationService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.SimulationRunVo;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 条件判断记录与历史解释合同（#580，A10，ADR 0094）：
 * <ul>
 *   <li>真实 Flowable 分流留下模板版本、条件节点、参与判断字段值、判断结果、命中分支与时间；</li>
 *   <li>模板改版并发布新版本后历史记录与解释不变，只标记适用版本状态；</li>
 *   <li>详情读取核验审批访问权限与字段可见范围，敏感值脱敏，越权用户读不到记录；</li>
 *   <li>模拟运行不写真实判断记录；无条件分流的旧审批不虚构判断依据。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ConditionRecordContractTest {

    private static final String FORM_PROPS = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}},
             {"type":"input","field":"remark","title":"备注"}]
            """;

    private static final String DESIGN = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 5000 元加审",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                            "approver":{"sourceType":"ROLE","targetId":826}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_2","type":"APPROVAL","name":"部门负责人审批",
                  "approver":{"sourceType":"DEPT_LEADER"}}
               ]}}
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
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private Approval approval;

    @Autowired
    private ProcessTemplateSimulationService simulationService;

    @Autowired
    private ConditionRecordRecorder conditionRecordRecorder;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RuntimeService runtimeService;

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
    void realRoutingRecordsVersionNodeFieldsDecisionBranchAndTime() throws Exception {
        long templateId = publishVisualTemplate("条件记录金额审批", DESIGN, FORM_PROPS);
        Long templateDefId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, templateId);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT version_no FROM oa_process_template WHERE id = ?", Integer.class, templateId));

        // 命中分支：> 5000 走 branch_1。
        startUp(lisi(), form(templateId, "5000.01", null));
        long overProcessId = latestProcessId();
        String overBody = showBody(lisiToken(), overProcessId);
        assertEquals(200, (Integer) JsonPath.read(overBody, "$.code"), overBody);
        assertEquals(1, ((List<?>) JsonPath.read(overBody, "$.data.conditionRecords")).size(), overBody);
        assertEquals("cond_1", JsonPath.read(overBody, "$.data.conditionRecords[0].conditionNodeId"));
        assertEquals("金额分流", JsonPath.read(overBody, "$.data.conditionRecords[0].conditionNodeName"));
        assertEquals(templateId, ((Number) JsonPath.read(
                overBody, "$.data.conditionRecords[0].templateVersionId")).longValue());
        assertEquals(templateDefId, ((Number) JsonPath.read(
                overBody, "$.data.conditionRecords[0].templateDefinitionId")).longValue());
        assertEquals(1, ((Number) JsonPath.read(
                overBody, "$.data.conditionRecords[0].templateVersionNo")).intValue());
        assertEquals("CURRENT", JsonPath.read(overBody, "$.data.conditionRecords[0].versionState"));
        assertEquals("当前生效版本", JsonPath.read(overBody, "$.data.conditionRecords[0].versionStateLabel"));
        assertEquals("branch_1", JsonPath.read(overBody, "$.data.conditionRecords[0].selectedBranchId"));
        assertEquals("超过 5000 元加审", JsonPath.read(overBody, "$.data.conditionRecords[0].selectedBranchName"));
        assertEquals("超过 5000 元加审", JsonPath.read(overBody, "$.data.conditionRecords[0].hitBranchLabel"));
        assertEquals(false, JsonPath.read(overBody, "$.data.conditionRecords[0].defaultBranch"));
        assertNotNull(JsonPath.read(overBody, "$.data.conditionRecords[0].decidedAt"));
        List<Map<String, Object>> fields = JsonPath.read(overBody, "$.data.conditionRecords[0].fields");
        assertEquals(1, fields.size(), "只记录实际参与判断的字段，不暴露无关表单字段: " + fields);
        assertEquals("amount", fields.get(0).get("field"));
        assertEquals("报销金额", fields.get(0).get("label"));
        assertEquals("AMOUNT", fields.get(0).get("type"));
        assertEquals("5000.01", fields.get(0).get("value"));
        assertEquals(false, fields.get(0).get("masked"));
        List<Map<String, Object>> evaluations = JsonPath.read(
                overBody, "$.data.conditionRecords[0].evaluations");
        assertEquals(1, evaluations.size());
        assertEquals("branch_1", evaluations.get(0).get("branchId"));
        assertEquals(true, evaluations.get(0).get("matched"));

        // 默认分支：<= 5000 全部判断未命中，走固定默认分支并留下记录。
        startUp(lisi(), form(templateId, "4999.99", null));
        long defaultProcessId = latestProcessId();
        String defaultBody = showBody(lisiToken(), defaultProcessId);
        assertEquals("cond_1_default", JsonPath.read(
                defaultBody, "$.data.conditionRecords[0].selectedBranchId"));
        assertEquals("默认分支", JsonPath.read(
                defaultBody, "$.data.conditionRecords[0].selectedBranchName"));
        assertEquals("默认分支", JsonPath.read(
                defaultBody, "$.data.conditionRecords[0].hitBranchLabel"));
        assertEquals(true, JsonPath.read(defaultBody, "$.data.conditionRecords[0].defaultBranch"));
        assertEquals(false, JsonPath.read(
                defaultBody, "$.data.conditionRecords[0].evaluations[0].matched"));
        assertEquals("4999.99", JsonPath.read(defaultBody, "$.data.conditionRecords[0].fields[0].value"));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record WHERE process_id = ?",
                Long.class, overProcessId));
    }

    @Test
    void nestedRoutingRecordsEveryVisitedConditionNodeOnceAndSkipsUnvisited() throws Exception {
        String nestedDesign = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"外层分流",
                   "branches":[
                     {"id":"branch_1","name":"大额",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[
                        {"id":"cond_2","type":"CONDITION","name":"内层分流",
                         "branches":[
                           {"id":"branch_2","name":"特大额",
                            "groups":[{"conditions":[
                              {"field":"amount","operator":"GT","value":"10000"}]}],
                            "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务复核",
                                      "approver":{"sourceType":"ROLE","targetId":826}}]}
                         ],
                         "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[
                           {"id":"node_2","type":"APPROVAL","name":"财务初审",
                            "approver":{"sourceType":"ROLE","targetId":826}}]}}
                      ]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_3","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}]}}
                ]}
                """;
        long templateId = publishVisualTemplate("嵌套条件记录审批", nestedDesign, FORM_PROPS);

        // 12000：外层命中大额、内层命中特大额，两处分流各留一条记录。
        startUp(lisi(), form(templateId, "12000", null));
        String overBody = showBody(lisiToken(), latestProcessId());
        assertEquals(2, ((List<?>) JsonPath.read(overBody, "$.data.conditionRecords")).size(), overBody);
        assertEquals("cond_1", JsonPath.read(overBody, "$.data.conditionRecords[0].conditionNodeId"));
        assertEquals("branch_1", JsonPath.read(overBody, "$.data.conditionRecords[0].selectedBranchId"));
        assertEquals("cond_2", JsonPath.read(overBody, "$.data.conditionRecords[1].conditionNodeId"));
        assertEquals("branch_2", JsonPath.read(overBody, "$.data.conditionRecords[1].selectedBranchId"));

        // 6000：外层命中大额、内层走默认分支，记录默认分支结果。
        startUp(lisi(), form(templateId, "6000", null));
        String midBody = showBody(lisiToken(), latestProcessId());
        assertEquals(2, ((List<?>) JsonPath.read(midBody, "$.data.conditionRecords")).size(), midBody);
        assertEquals("cond_2_default", JsonPath.read(midBody, "$.data.conditionRecords[1].selectedBranchId"));
        assertEquals(true, JsonPath.read(midBody, "$.data.conditionRecords[1].defaultBranch"));

        // 1000：外层走默认分支，内层条件节点未访问，不得留下记录。
        startUp(lisi(), form(templateId, "1000", null));
        long defaultProcessId = latestProcessId();
        String defaultBody = showBody(lisiToken(), defaultProcessId);
        assertEquals(1, ((List<?>) JsonPath.read(defaultBody, "$.data.conditionRecords")).size(), defaultBody);
        assertEquals("cond_1_default", JsonPath.read(
                defaultBody, "$.data.conditionRecords[0].selectedBranchId"));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record WHERE process_id = ?",
                Long.class, defaultProcessId));
    }

    @Test
    void templateRevisionPublishingDoesNotRewriteHistoricalRecord() throws Exception {
        long templateId = publishVisualTemplate("历史判断记录审批", DESIGN, FORM_PROPS);
        startUp(lisi(), form(templateId, "5000.01", null));
        long processId = latestProcessId();
        String before = showBody(lisiToken(), processId);
        Map<String, Object> beforeRecord = JsonPath.read(before, "$.data.conditionRecords[0]");
        String beforeFields = objectMapper.writeValueAsString(beforeRecord.get("fields"));
        String beforeDecidedAt = String.valueOf(beforeRecord.get("decidedAt"));

        // 修订并发布新版本：阈值改为 1000、分支改名。
        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        ProcessTemplate update = new ProcessTemplate();
        update.setId(revision.getId());
        update.setRevision(revision.getRevision());
        update.setFormProps(FORM_PROPS);
        update.setDesignDefinition(DESIGN.replace("5000", "1000").replace("超过 1000 元加审", "超过 1000 元加审"));
        processTemplateService.saveUnpublished(update);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens,
                revision.getId());
        int newVersionNo = jdbcTemplate.queryForObject(
                "SELECT version_no FROM oa_process_template WHERE id = ?", Integer.class, revision.getId());
        assertEquals(2, newVersionNo);

        String after = showBody(lisiToken(), processId);
        Map<String, Object> afterRecord = JsonPath.read(after, "$.data.conditionRecords[0]");
        assertEquals(beforeRecord.get("id"), afterRecord.get("id"));
        assertEquals(1, ((Number) afterRecord.get("templateVersionNo")).intValue());
        assertEquals("HISTORICAL", afterRecord.get("versionState"));
        assertEquals("历史版本", afterRecord.get("versionStateLabel"));
        assertEquals("branch_1", afterRecord.get("selectedBranchId"));
        assertEquals("超过 5000 元加审", afterRecord.get("selectedBranchName"));
        assertEquals(beforeFields, objectMapper.writeValueAsString(afterRecord.get("fields")));
        assertEquals(beforeDecidedAt, String.valueOf(afterRecord.get("decidedAt")));
        Object historicalValue = JsonPath.read(after, "$.data.conditionRecords[0].fields[0].value");
        assertEquals("5000.01", historicalValue);

        // 新版本按新规则走：1000.01 命中改名后的分支，生成新版本的判断记录。
        startUp(lisi(), form(revision.getId(), "1000.01", null));
        long newProcessId = latestProcessId();
        String newBody = showBody(lisiToken(), newProcessId);
        assertEquals("超过 1000 元加审", JsonPath.read(
                newBody, "$.data.conditionRecords[0].selectedBranchName"));
        assertEquals(2, ((Number) JsonPath.read(
                newBody, "$.data.conditionRecords[0].templateVersionNo")).intValue());
    }

    @Test
    void sensitiveValuesAreMaskedAndUnrelatedFieldsAreNotExposed() throws Exception {
        String formProps = """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}},
                 {"type":"input","field":"phone","title":"手机号","$required":true},
                 {"type":"input","field":"remark","title":"机密备注"}]
                """;
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额与手机分流",
                   "branches":[
                     {"id":"branch_1","name":"大额且手机匹配",
                      "groups":[{"conditions":[
                        {"field":"amount","operator":"GT","value":"5000"},
                        {"field":"phone","operator":"EQ","value":"13800138000"}
                      ]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}
                   ]}}
                ]}
                """;
        long templateId = publishVisualTemplate("敏感字段条件记录审批", design, formProps);
        startUp(lisi(), form(templateId, "5000.01", "{\"phone\":\"13800138000\",\"remark\":\"机密备注值\"}"));
        long processId = latestProcessId();

        String body = showBody(lisiToken(), processId);
        List<Map<String, Object>> fields = JsonPath.read(body, "$.data.conditionRecords[0].fields");
        assertEquals(2, fields.size(), body);
        assertTrue(fields.stream().noneMatch(field -> "remark".equals(field.get("field"))),
                "未参与判断的字段不得出现在判断记录中");
        Map<String, Object> phone = fields.stream()
                .filter(field -> "phone".equals(field.get("field")))
                .findFirst().orElseThrow();
        assertEquals("138****8000", phone.get("value"));
        assertEquals(true, phone.get("masked"));
        Map<String, Object> amount = fields.stream()
                .filter(field -> "amount".equals(field.get("field")))
                .findFirst().orElseThrow();
        assertEquals("5000.01", amount.get("value"));
        assertEquals(false, amount.get("masked"));
        String recordsJson = objectMapper.writeValueAsString(
                JsonPath.read(body, "$.data.conditionRecords"));
        assertFalse(recordsJson.contains("13800138000"), "判断记录不得泄漏原始手机号: " + recordsJson);
        assertFalse(recordsJson.contains("机密备注值"), "判断记录不得包含未参与判断的表单值: " + recordsJson);
    }

    @Test
    void shortCircuitedConditionsAreNotRecordedAsInvolvedFields() throws Exception {
        String formProps = """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}},
                 {"type":"input","field":"remark","title":"备注"},
                 {"type":"radio","field":"level","title":"级别",
                  "options":[{"label":"普通","value":"normal"},{"label":"VIP","value":"vip"}]}]
                """;
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"短路分流",
                   "branches":[
                     {"id":"branch_1","name":"大额且加急",
                      "groups":[{"conditions":[
                        {"field":"amount","operator":"GT","value":"5000"},
                        {"field":"remark","operator":"EQ","value":"urgent"}
                      ]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]},
                     {"id":"branch_2","name":"VIP",
                      "groups":[{"conditions":[
                        {"field":"level","operator":"EQ","value":"vip"}
                      ]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务总监审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_3","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}
                   ]}}
                ]}
                """;
        long templateId = publishVisualTemplate("短路字段记录审批", design, formProps);

        // 组内 amount 不满足短路：remark 未求值，branch_2 的 level 实际求值并命中。
        startUp(lisi(), form(templateId, "100", "{\"remark\":\"urgent\",\"level\":\"vip\"}"));
        String groupShort = showBody(lisiToken(), latestProcessId());
        List<Map<String, Object>> groupFields = JsonPath.read(
                groupShort, "$.data.conditionRecords[0].fields");
        assertEquals(List.of("amount", "level"),
                groupFields.stream().map(field -> field.get("field")).toList(),
                "组内短路后的 remark 不得记为参与判断: " + groupShort);
        assertEquals("branch_2", JsonPath.read(
                groupShort, "$.data.conditionRecords[0].selectedBranchId"));

        // branch_1 命中后短路：branch_2 的 level 未求值，只记录 amount 与 remark。
        startUp(lisi(), form(templateId, "6000", "{\"remark\":\"urgent\",\"level\":\"vip\"}"));
        String branchShort = showBody(lisiToken(), latestProcessId());
        List<Map<String, Object>> branchFields = JsonPath.read(
                branchShort, "$.data.conditionRecords[0].fields");
        assertEquals(List.of("amount", "remark"),
                branchFields.stream().map(field -> field.get("field")).toList(),
                "命中分支后的后续分支字段不得记为参与判断: " + branchShort);
        assertEquals("branch_1", JsonPath.read(
                branchShort, "$.data.conditionRecords[0].selectedBranchId"));
        List<Map<String, Object>> evaluations = JsonPath.read(
                branchShort, "$.data.conditionRecords[0].evaluations");
        assertEquals(1, evaluations.size(), "命中即停，后续分支不进入求值结果: " + branchShort);
    }

    @Test
    void nonMemberCannotReadConditionRecordsOrRestrictedValues() throws Exception {
        long templateId = publishVisualTemplate("条件记录权限审批", DESIGN, FORM_PROPS);
        startUp(lisi(), form(templateId, "5000.01", null));
        long processId = latestProcessId();

        // 申请人可读。
        mockMvc.perform(get("/admin/process/show/" + processId).header("token", lisiToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.conditionRecords[0].fields[0].value").value("5000.01"));

        // 与该审批无成员关系的用户：整个详情拒绝，判断记录与受限值均不可读。
        mockMvc.perform(get("/admin/process/show/" + processId).header("token", aliceToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权访问"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void approvalWithoutConditionRoutingHasNoFabricatedRecords() throws Exception {
        String linear = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """;
        long templateId = publishVisualTemplate("无分流旧审批", linear, FORM_PROPS);
        startUp(lisi(), form(templateId, "100", null));
        long processId = latestProcessId();

        String body = showBody(lisiToken(), processId);
        List<?> records = JsonPath.read(body, "$.data.conditionRecords");
        assertTrue(records.isEmpty(), "无判断记录的审批不得虚构判断依据: " + body);
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record WHERE process_id = ?",
                Long.class, processId));

        // #576 之前的旧审批（上传流程包、无判断记录）：同样返回空列表，不虚构判断依据。
        jdbcTemplate.update("INSERT INTO oa_process "
                + "(process_code, user_id, process_template_id, process_type_id, title, status, is_deleted) "
                + "VALUES ('legacy-580', 2, 1, 1, '旧上传流程审批', 1, 0)");
        long legacyProcessId = latestProcessId();
        String legacyBody = showBody(aliceToken(), legacyProcessId);
        List<?> legacyRecords = JsonPath.read(legacyBody, "$.data.conditionRecords");
        assertTrue(legacyRecords.isEmpty(), "旧审批不得虚构判断依据: " + legacyBody);
    }

    @Test
    void largeTextFieldAndLongLabelRecordSucceedsBeyondLegacyTextCapacity() throws Exception {
        String longLabel = "事由" + "很长的字段标题".repeat(10);
        String formProps = """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}},
                 {"type":"input","field":"reason","title":"%s"}]
                """.formatted(longLabel);
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"大文本分流",
                   "branches":[
                     {"id":"branch_1","name":"包含关键字",
                      "groups":[{"conditions":[
                        {"field":"amount","operator":"GT","value":"0"},
                        {"field":"reason","operator":"CONTAINS","value":"needle"}
                      ]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务负责人审批",
                                "approver":{"sourceType":"ROLE","targetId":826}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                     {"id":"node_2","type":"APPROVAL","name":"部门负责人审批",
                      "approver":{"sourceType":"DEPT_LEADER"}}
                   ]}}
                ]}
                """;
        long templateId = publishVisualTemplate("大文本判断记录审批", design, formProps);
        String reason = "needle" + "x".repeat(65_480 - 6);
        String extra = "{\"reason\":\"" + reason + "\"}";
        ProcessFormVo form = form(templateId, "1", extra);
        assertTrue(form.getFormValues().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                <= 65_535);
        startUp(lisi(), form);
        long processId = latestProcessId();

        String body = showBody(lisiToken(), processId);
        assertEquals("branch_1", JsonPath.read(
                body, "$.data.conditionRecords[0].selectedBranchId"));
        List<Map<String, Object>> fields = JsonPath.read(body, "$.data.conditionRecords[0].fields");
        Map<String, Object> reasonField = fields.stream()
                .filter(field -> "reason".equals(field.get("field")))
                .findFirst().orElseThrow();
        assertEquals(reason, reasonField.get("value"));
        assertEquals(longLabel, reasonField.get("label"));
        String stored = jdbcTemplate.queryForObject(
                "SELECT field_values FROM oa_process_condition_record WHERE process_id = ?",
                String.class, processId);
        assertTrue(stored.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65_535,
                "测试数据应超过旧 TEXT 上限");
    }

    @Test
    void oversizedRecordIsRejectedBeforeWriteAndLeavesNoDirtyRow() throws Exception {
        jdbcTemplate.update("INSERT INTO oa_process "
                + "(process_code, user_id, process_template_id, process_type_id, title, status, is_deleted) "
                + "VALUES ('oversized-587', 2, 1, 1, '超大判断记录审批', 1, 0)");
        long targetProcessId = latestProcessId();
        ConditionNodeRules rules = new ConditionNodeRules("cond_1", "大文本分流",
                List.of(new ConditionNodeRules.ConditionBranch("branch_1", "包含关键字",
                        List.of(new ConditionNodeRules.ConditionGroup(List.of(
                                new ConditionNodeRules.ConditionRule("reason", "CONTAINS", "needle", "")))))),
                "cond_1_default");
        ConditionSnapshot snapshot = new ConditionSnapshot(Map.of(
                "reason", new ConditionSnapshot.Field(
                        "reason", "事由", ConditionFieldType.TEXT,
                        "needle" + "x".repeat(1_100_000))));
        ConditionDecisionEngine.Decision decision = new ConditionDecisionEngine.Decision(
                "branch_1", false,
                List.of(new ConditionDecisionEngine.BranchEvaluation("branch_1", "包含关键字", true)),
                List.of(new ConditionDecisionEngine.RuleEvaluation("cond_1", 0, "reason", true)));

        BusinessException failure = org.junit.jupiter.api.Assertions.assertThrows(
                BusinessException.class,
                () -> conditionRecordRecorder.record(
                        String.valueOf(targetProcessId), rules, snapshot, decision));
        assertEquals(201, failure.getCode());
        assertTrue(failure.getMsg().contains("大小上限"), failure.getMsg());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record WHERE process_id = ?",
                Long.class, targetProcessId));
    }

    @Test
    void simulationDoesNotWriteRealConditionRecords() throws Exception {
        long templateId = publishVisualTemplate("模拟不写判断记录审批", DESIGN, FORM_PROPS);
        SimulationRunVo run = simulationService.simulate(
                templateId, 4L, Map.of("amount", "5000.01"), 1L);
        assertTrue(run.isSuccess());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_condition_record", Long.class));
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Long.class));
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
                "SELECT id FROM oa_process_template WHERE name = ? ORDER BY id DESC LIMIT 1",
                Long.class, name);
    }

    private void startUp(SysUser applicant, ProcessFormVo form) {
        // 直接经审批动作服务发起，真实走 Flowable 排他网关。
        approval.startUp(applicant, form);
    }

    private ProcessFormVo form(long templateId, String amount, String extraJson) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        String extra = extraJson == null ? "" : "," + extraJson.substring(1, extraJson.length() - 1);
        form.setFormValues("{\"formData\":{\"amount\":\"" + amount + "\"" + extra + "}}");
        return form;
    }

    private String showBody(String token, long processId) throws Exception {
        return mockMvc.perform(get("/admin/process/show/" + processId).header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private String lisiToken() {
        return authTokens.token(4L, "lisi");
    }

    private String aliceToken() {
        return authTokens.token(2L, "alice");
    }

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
