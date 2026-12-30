package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.AfterEach;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 17/20（#582，ADR 0095，A11/A12）：模拟覆盖与发布检查。
 *
 * <p>覆盖：可视化版本无有效成功模拟阻断发布、模拟后修改流程/条件/审批人/字段使旧依据失效；
 * 上传版本免业务路径模拟沿用独立校验；阻断项（指定人员失效、转交人失效、确定无人可审、
 * 不可达分支）定位并阻止发布；风险警告须逐项确认且确认项与当前警告集合一致；过期修订拒绝；
 * 发布成功记录发布人、确认警告、模拟记录与内容指纹；统计与分支/路径覆盖。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplatePublishCheckContractTest {

    private static final String AMOUNT_FORM = """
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
    private OaProcessTemplateService processTemplateService;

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

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        ContractFixtures.deleteAdHocRole(jdbcTemplate, 827L);
        jdbcTemplate.update("DELETE FROM sys_post WHERE id = 813");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    // ------------------------------------------------------------------
    // A12：无有效模拟阻断；模拟后修改内容使旧依据失效
    // ------------------------------------------------------------------

    @Test
    void visualPublishRequiresCurrentSuccessfulSimulationAndExposesStatsAndCoverage() throws Exception {
        long versionId = saveVisual("模拟覆盖检查模板", AMOUNT_DESIGN, AMOUNT_FORM);

        JsonNode check = check(versionId);
        assertFalse(check.path("simulationValid").asBoolean(true));
        assertFalse(check.path("canPublish").asBoolean(true));
        assertTrue(check.path("blocking").toString().contains("成功模拟"), check.toString());
        assertEquals(2, check.path("stats").path("nodeCount").asInt());
        assertEquals(2, check.path("stats").path("longestPath").asInt());
        assertEquals(1, check.path("stats").path("branchCount").asInt());
        JsonNode coverage = check.path("coverage");
        assertEquals(2, coverage.path("totalBranches").asInt());
        assertEquals(0, coverage.path("coveredBranches").asInt());
        assertEquals(2, coverage.path("uncoveredBranches").asInt());
        assertEquals(2, coverage.path("totalPaths").asInt());
        assertEquals(0, coverage.path("coveredPaths").asInt());
        assertEquals(2, coverage.path("uncoveredPaths").asInt());
        assertTrue(check.path("warnings").isEmpty(), check.toString());

        publishExpecting(versionId, 0, List.of(), 201, "成功模拟");
        assertEquals(0, statusOf(versionId));
        assertEquals(0L, publicationCount(versionId));

        // 5000.01 命中加审分支：分支覆盖 1/2，未覆盖默认分支成为风险警告。
        JsonNode run = simulate(versionId, 4L, Map.of("amount", "5000.01"));
        assertTrue(run.path("success").asBoolean(), run.toString());
        JsonNode afterSimulation = check(versionId);
        assertTrue(afterSimulation.path("simulationValid").asBoolean());
        assertFalse(afterSimulation.path("canPublish").asBoolean(true));
        assertNotNull(afterSimulation.path("simulationId").asText(null));
        assertEquals(64, afterSimulation.path("contentFingerprint").asText().length());
        assertEquals(1, afterSimulation.path("coverage").path("coveredBranches").asInt());
        assertEquals(1, afterSimulation.path("coverage").path("uncoveredBranches").asInt());
        assertEquals(1, afterSimulation.path("coverage").path("coveredPaths").asInt());
        assertEquals(1, afterSimulation.path("coverage").path("uncoveredPaths").asInt());
        JsonNode defaultBranch = branch(coverage(afterSimulation), "cond_1_default");
        assertFalse(defaultBranch.path("covered").asBoolean(true));
        assertTrue(branch(coverage(afterSimulation), "branch_1").path("covered").asBoolean());
        assertEquals(1, afterSimulation.path("warnings").size(), afterSimulation.toString());
        JsonNode warning = afterSimulation.path("warnings").get(0);
        assertEquals("UNCOVERED_BRANCH:cond_1:cond_1_default", warning.path("code").asText());
        assertEquals("cond_1", warning.path("nodeId").asText());
        assertEquals("cond_1_default", warning.path("branchId").asText());
        assertTrue(warning.path("message").asText().contains("尚未被成功模拟覆盖"));
        assertTrue(afterSimulation.path("infos").toString().contains("最长审批路径 2 步"));
    }

    @Test
    void contentChangesAfterSimulationInvalidateEvidenceAndBlockPublish() throws Exception {
        long versionId = saveVisual("模拟失效检查模板", AMOUNT_DESIGN, AMOUNT_FORM);
        assertTrue(simulate(versionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        assertTrue(check(versionId).path("simulationValid").asBoolean());

        // 条件阈值变更 -> 旧指纹失效。
        updateVisual(versionId, AMOUNT_DESIGN.replace("\"value\":\"5000\"", "\"value\":\"5001\""),
                AMOUNT_FORM);
        assertSimulationInvalidated(versionId);
        assertTrue(simulate(versionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());

        // 相关表单字段变更 -> 旧指纹失效。
        updateVisual(versionId, AMOUNT_DESIGN.replace("\"value\":\"5000\"", "\"value\":\"5001\""),
                AMOUNT_FORM.replace("\"title\":\"报销金额\"", "\"title\":\"报销总金额\""));
        assertSimulationInvalidated(versionId);
        assertTrue(simulate(versionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());

        // 审批人变更 -> 旧指纹失效。
        updateVisual(versionId, AMOUNT_DESIGN.replace("\"value\":\"5000\"", "\"value\":\"5001\"")
                .replace("\"targetId\":5", "\"targetId\":4"), AMOUNT_FORM);
        assertSimulationInvalidated(versionId);
    }

    @Test
    void staleRevisionRejectedEvenWithValidSimulationAndConfirmations() throws Exception {
        long versionId = saveVisual("过期修订检查模板", AMOUNT_DESIGN, AMOUNT_FORM);
        assertTrue(simulate(versionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        List<String> warnings = checkWarningCodes(versionId);
        publishExpecting(versionId, 7, warnings, 201, "已被其他管理员更新");
        assertEquals(0, statusOf(versionId));
        assertEquals(0L, publicationCount(versionId));
    }

    // ------------------------------------------------------------------
    // 警告确认与发布记录
    // ------------------------------------------------------------------

    @Test
    void warningsRequireExactConfirmationAndSuccessfulPublishPersistsEvidence() throws Exception {
        long versionId = saveVisual("警告确认发布模板", AMOUNT_DESIGN, AMOUNT_FORM);
        assertTrue(simulate(versionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        JsonNode check = check(versionId);
        List<String> warningCodes = checkWarningCodes(versionId);
        assertEquals(List.of("UNCOVERED_BRANCH:cond_1:cond_1_default"), warningCodes);
        int revision = check.path("revision").asInt();

        publishExpecting(versionId, revision, List.of(), 201, "未确认的风险警告");
        publishExpecting(versionId, revision, List.of("UNCOVERED_BRANCH:cond_1:branch_1"),
                201, "未确认的风险警告");
        publishExpecting(versionId, revision,
                List.of("UNCOVERED_BRANCH:cond_1:cond_1_default", "SELF_APPROVAL:node_1"),
                201, "风险警告已变化");
        assertEquals(0, statusOf(versionId));

        publishExpecting(versionId, revision, warningCodes, 200, null);
        assertEquals(1, statusOf(versionId));
        Map<String, Object> publication = jdbcTemplate.queryForMap(
                "SELECT published_by, confirmed_warnings, simulation_id, content_fingerprint "
                        + "FROM oa_process_template_publication WHERE process_template_id = ?",
                versionId);
        assertEquals(1L, ((Number) publication.get("published_by")).longValue());
        String confirmed = String.valueOf(publication.get("confirmed_warnings"));
        assertTrue(confirmed.contains("UNCOVERED_BRANCH:cond_1:cond_1_default"), confirmed);
        assertEquals(check.path("simulationId").asLong(), ((Number) publication.get("simulation_id")).longValue());
        assertEquals(check.path("contentFingerprint").asText(),
                String.valueOf(publication.get("content_fingerprint")));
    }

    @Test
    void riskWarningsCoverSelfApprovalConsecutivePartialNoApproverOverlapAndRemovedField()
            throws Exception {
        // 允许自审 + 连续同人审批：两条警告都须确认。
        long selfAndConsecutive = saveVisual("自审与连续同人模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3},"selfApproval":{"mode":"ALLOW"}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """, "[]");
        assertTrue(simulate(selfAndConsecutive, 4L, Map.of()).path("success").asBoolean());
        JsonNode selfCheck = check(selfAndConsecutive);
        assertTrue(warningCodes(selfCheck).contains("SELF_APPROVAL:node_1"), selfCheck.toString());
        assertTrue(warningCodes(selfCheck).contains("CONSECUTIVE_APPROVER:node_2:node_1"),
                selfCheck.toString());

        // 部分模拟申请人无人可审：alice 作为部门负责人被禁止自审，lisi 成功 -> 警告而非阻断。
        long partial = saveVisual("部分申请人无人模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """, "[]");
        assertFalse(simulate(partial, 2L, Map.of()).path("success").asBoolean());
        assertTrue(simulate(partial, 4L, Map.of()).path("success").asBoolean());
        JsonNode partialCheck = check(partial);
        assertTrue(partialCheck.path("simulationValid").asBoolean());
        assertTrue(partialCheck.path("blocking").isEmpty(), partialCheck.toString());
        assertTrue(warningCodes(partialCheck).contains("SIMULATION_NO_APPROVER:2:node_1"),
                partialCheck.toString());
        assertTrue(partialCheck.path("warnings").toString().contains("无人可审"),
                partialCheck.toString());

        // 部分条件重叠：较高优先级分支覆盖 10000，低优先级分支 GT 5000 仍可达但重叠。
        long overlap = saveVisual("部分重叠模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 10000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"USER","targetId":5}}]},
                     {"id":"branch_2","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"复核",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, AMOUNT_FORM);
        assertTrue(simulate(overlap, 4L, Map.of("amount", "12000")).path("success").asBoolean());
        JsonNode overlapCheck = check(overlap);
        assertTrue(warningCodes(overlapCheck).contains("CONDITION_OVERLAP:cond_1:branch_2"),
                overlapCheck.toString());

        // 移除上一版本存在且不再被引用的旧字段：警告须确认，确认后可发布。
        long base = saveVisual("旧字段基线模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """, AMOUNT_FORM);
        assertTrue(simulate(base, 4L, Map.of("amount", "100")).path("success").asBoolean());
        publishExpecting(base, revisionOf(base), checkWarningCodes(base), 200, null);
        long revisionId = processTemplateService.createRevision(templateOf(base)).getId();
        String amountOnlyForm = """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
                  "props":{"precision":2}}]
                """;
        updateVisual(revisionId, AMOUNT_DESIGN, amountOnlyForm);
        assertTrue(simulate(revisionId, 4L, Map.of("amount", "5000.01")).path("success").asBoolean());
        JsonNode removedCheck = check(revisionId);
        assertTrue(warningCodes(removedCheck).contains("REMOVED_FIELD:reason"),
                removedCheck.toString());
        publishExpecting(revisionId, revisionOf(revisionId), List.of(), 201, "未确认的风险警告");
        publishExpecting(revisionId, revisionOf(revisionId),
                checkWarningCodes(revisionId), 200, null);
    }

    // ------------------------------------------------------------------
    // 阻断项：指定人员/转交人/确定无人/不可达/字段失效
    // ------------------------------------------------------------------

    @Test
    void blockingIssuesLocateNodeAndPreventPublish() throws Exception {
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        long userTemplate = saveVisual("指定人员失效模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """, "[]");
        JsonNode userCheck = check(userTemplate);
        assertTrue(userCheck.path("blocking").toString().contains("指定人员不存在或已停用"),
                userCheck.toString());
        assertEquals("node_1", blocking(userCheck, "指定人员不存在或已停用").path("nodeId").asText());
        publishExpecting(userTemplate, 0, List.of(), 201, "指定人员不存在或已停用");

        long transferTemplate = saveVisual("转交人失效模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """, "[]");
        assertTrue(check(transferTemplate).path("blocking").toString()
                .contains("转交人不存在或已停用"));
        publishExpecting(transferTemplate, 0, List.of(), 201, "转交人不存在或已停用");

        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (827, '空角色', 'empty_role', 0)");
        long roleTemplate = saveVisual("确定无人角色模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":827}}
                ]}
                """, "[]");
        JsonNode roleCheck = check(roleTemplate);
        assertTrue(roleCheck.path("blocking").toString().contains("确定无人可审"),
                roleCheck.toString());
        publishExpecting(roleTemplate, 0, List.of(), 201, "确定无人可审");

        jdbcTemplate.update("INSERT INTO sys_post (id, post_code, name, sort_value, status, is_deleted) "
                + "VALUES (813, 'empty', '空岗位', 1, 1, 0)");
        long postTemplate = saveVisual("确定无人岗位模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"岗位审批",
                   "approver":{"sourceType":"POST","targetId":813}}
                ]}
                """, "[]");
        assertTrue(check(postTemplate).path("blocking").toString().contains("确定无人可审"));
        publishExpecting(postTemplate, 0, List.of(), 201, "确定无人可审");

        long unreachable = saveVisual("不可达分支模板", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"USER","targetId":5}}]},
                     {"id":"branch_2","name":"超过 10000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                      "nodes":[{"id":"node_3","type":"APPROVAL","name":"总监审批",
                                "approver":{"sourceType":"USER","targetId":5}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, AMOUNT_FORM);
        JsonNode unreachableCheck = check(unreachable);
        JsonNode unreachableIssue = blocking(unreachableCheck, "永远不可达");
        assertEquals("cond_1", unreachableIssue.path("nodeId").asText());
        assertEquals("branch_2", unreachableIssue.path("branchId").asText());
        publishExpecting(unreachable, 0, List.of(), 201, "永远不可达");

        long badField = saveVisual("字段失效模板", AMOUNT_DESIGN
                .replace("\"field\":\"amount\"", "\"field\":\"ghost\""), AMOUNT_FORM);
        assertTrue(check(badField).path("blocking").toString().contains("条件字段[ghost]不存在"));
        publishExpecting(badField, 0, List.of(), 201, "条件字段[ghost]不存在");
    }

    // ------------------------------------------------------------------
    // 上传版本免模拟
    // ------------------------------------------------------------------

    @Test
    void uploadVersionKeepsIndependentValidationWithoutSimulationRequirement() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "上传免模拟模板");
        body.put("processTypeId", 1);
        body.put("processSource", "UPLOAD");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = '上传免模拟模板'", Long.class);
        // 直接保存已上传的 zip 路径（与上传端点同一内容寻址存储口径）。
        var uploaded = processTemplateService.uploadProcessDefinition(
                new org.springframework.mock.web.MockMultipartFile(
                        "file", "uploadCheckKey.zip", "application/zip",
                        singleTaskZip("uploadCheckKey", "上传审批")));
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("id", versionId);
        update.put("revision", 0);
        update.put("processDefinitionKey", uploaded.processDefinitionKey());
        update.put("processDefinitionPath", uploaded.processDefinitionPath());
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        JsonNode uploadCheck = check(versionId);
        assertTrue(uploadCheck.path("simulationValid").asBoolean());
        assertTrue(uploadCheck.path("blocking").isEmpty(), uploadCheck.toString());
        assertTrue(uploadCheck.path("warnings").isEmpty(), uploadCheck.toString());
        assertTrue(uploadCheck.path("canPublish").asBoolean());
        assertEquals(1, uploadCheck.path("stats").path("nodeCount").asInt());
        publishExpecting(versionId, revisionOf(versionId), List.of(), 200, null);
        Map<String, Object> publication = jdbcTemplate.queryForMap(
                "SELECT confirmed_warnings, simulation_id FROM oa_process_template_publication "
                        + "WHERE process_template_id = ?", versionId);
        assertEquals("[]", String.valueOf(publication.get("confirmed_warnings")));
        assertNull(publication.get("simulation_id"));

        // 上传版本独立校验仍生效：缺失 zip 阻断。
        Map<String, Object> broken = new LinkedHashMap<>();
        broken.put("name", "上传缺失包模板");
        broken.put("processTypeId", 1);
        broken.put("processSource", "UPLOAD");
        broken.put("processDefinitionKey", "missingKey");
        broken.put("processDefinitionPath", "processes/missing.zip");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(broken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long brokenId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = '上传缺失包模板'", Long.class);
        assertTrue(check(brokenId).path("blocking").toString().contains("流程 zip 不存在或无法读取"));
        publishExpecting(brokenId, 0, List.of(), 201, "流程 zip 不存在或无法读取");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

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
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private void updateVisual(long versionId, String design, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revisionOf(versionId));
        body.put("name", "更新模板");
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private JsonNode simulate(long versionId, long applicantId, Map<String, Object> testData)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data");
    }

    private JsonNode check(long versionId) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
    }

    private List<String> checkWarningCodes(long versionId) throws Exception {
        List<String> codes = new ArrayList<>();
        for (JsonNode warning : check(versionId).path("warnings")) {
            codes.add(warning.path("code").asText());
        }
        return codes;
    }

    private static List<String> warningCodes(JsonNode check) {
        List<String> codes = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            codes.add(warning.path("code").asText());
        }
        return codes;
    }

    private void publishExpecting(long versionId, int revision, List<String> confirmedWarnings,
                                  int expectedCode, String messageFragment) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision);
        body.put("releaseNote", "发布检查合同测试");
        if (confirmedWarnings != null && !confirmedWarnings.isEmpty()) {
            body.put("confirmedWarnings", confirmedWarnings);
        }
        String response = mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode envelope = objectMapper.readTree(response);
        assertEquals(expectedCode, envelope.path("code").asInt(), response);
        if (messageFragment != null) {
            assertTrue(envelope.path("message").asText().contains(messageFragment), response);
        }
    }

    private void assertSimulationInvalidated(long versionId) throws Exception {
        JsonNode check = check(versionId);
        assertFalse(check.path("simulationValid").asBoolean(true),
                "内容变更后旧模拟依据必须失效: " + check);
        assertTrue(check.path("blocking").toString().contains("成功模拟"), check.toString());
        publishExpecting(versionId, revisionOf(versionId), List.of(), 201, "成功模拟");
        assertEquals(0, statusOf(versionId));
    }

    private static JsonNode blocking(JsonNode check, String messageFragment) {
        for (JsonNode issue : check.path("blocking")) {
            if (issue.path("message").asText().contains(messageFragment)) {
                return issue;
            }
        }
        throw new AssertionError("未找到阻断项[" + messageFragment + "]: " + check);
    }

    private static JsonNode coverage(JsonNode check) {
        return check.path("coverage");
    }

    private static JsonNode branch(JsonNode coverage, String branchId) {
        for (JsonNode branch : coverage.path("branches")) {
            if (branchId.equals(branch.path("branchId").asText())) {
                return branch;
            }
        }
        throw new AssertionError("未找到分支[" + branchId + "]: " + coverage);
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

    private long publicationCount(long versionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = ?",
                Long.class, versionId);
        return count == null ? 0L : count;
    }

    private Long templateOf(long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
    }

    private String adminToken() {
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(adminId, "admin");
    }

    private static byte[] singleTaskZip(String processDefinitionKey, String taskName) throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approval" name="%s" activiti:assignee="zhangsan"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approval"/>
                    <sequenceFlow id="flow2" sourceRef="approval" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processDefinitionKey, taskName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("approval.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
