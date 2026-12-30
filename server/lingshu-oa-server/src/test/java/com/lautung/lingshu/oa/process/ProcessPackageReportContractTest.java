package com.lautung.lingshu.oa.process;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 上传流程包结构报告（#610，P8b）：上传响应与模板版本接口都给出审批节点、审批人配置、
 * 条件分支、并行结构与不支持节点的原因，明确区分结构分析与实际可执行性；原有上传、
 * 审批人检查、发布校验与执行入口保持不变。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ProcessPackageReportContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private ApprovalTemplate approvalTemplate;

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
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
    }

    @Test
    void uploadResponseIncludesStructureReportAndKeepsOriginalUploadShape() throws Exception {
        upload("parallelTimer.zip", parallelTimerZip())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.processDefinitionKey").value("parallelTimer"))
                .andExpect(jsonPath("$.data.userTasks", hasSize(3)))
                .andExpect(jsonPath("$.data.userTasks[0].key").value("first"))
                .andExpect(jsonPath("$.data.userTasks[1].key").value("second"))
                .andExpect(jsonPath("$.data.userTasks[2].key").value("third"))
                .andExpect(jsonPath("$.data.packageReport.analysisScope").value("STRUCTURAL"))
                .andExpect(jsonPath("$.data.packageReport.execution.structuralAnalysisOnly").value(true))
                .andExpect(jsonPath("$.data.packageReport.execution.executabilityUnaffected").value(true))
                .andExpect(jsonPath("$.data.packageReport.execution.note").value(
                        org.hamcrest.Matchers.containsString("实际可执行性")))
                .andExpect(jsonPath("$.data.packageReport.processDefinitionKey").value("parallelTimer"))
                .andExpect(jsonPath("$.data.packageReport.approvalNodes", hasSize(3)))
                .andExpect(jsonPath("$.data.packageReport.approvalNodes[0].nodeId").value("first"))
                .andExpect(jsonPath("$.data.packageReport.approvalNodes[0].approverSource")
                        .value("BPMN_ASSIGNEE"))
                .andExpect(jsonPath("$.data.packageReport.approvalNodes[0].bpmnAssignee")
                        .value("zhangsan"))
                .andExpect(jsonPath("$.data.packageReport.conditionBranches", hasSize(2)))
                .andExpect(jsonPath("$.data.packageReport.conditionBranches[0].gatewayId")
                        .value("amountCheck"))
                .andExpect(jsonPath("$.data.packageReport.conditionBranches[0].designerExpressible")
                        .value(false))
                .andExpect(jsonPath("$.data.packageReport.parallelStructures", hasSize(2)))
                .andExpect(jsonPath("$.data.packageReport.parallelStructures[0].kind")
                        .value("PARALLEL_GATEWAY"))
                .andExpect(jsonPath("$.data.packageReport.parallelStructures[0].role")
                        .value("FORK"))
                .andExpect(jsonPath("$.data.packageReport.unsupportedNodes[?(@.nodeId=='timerWait')].category")
                        .value(hasItem("TIMER")))
                .andExpect(jsonPath("$.data.packageReport.unsupportedNodes[?(@.nodeId=='timerWait')].reason")
                        .value(hasItem(containsString("定时器"))))
                .andExpect(jsonPath("$.data.packageReport.unsupportedNodes[?(@.nodeId=='fork')].category")
                        .value(hasItem("PARALLEL")))
                .andExpect(jsonPath("$.data.packageReport.limitations[?(@.code=='NO_AUTO_CONVERSION')]",
                        hasSize(1)))
                .andExpect(jsonPath("$.data.packageReport.summary.approvalNodeCount").value(3))
                .andExpect(jsonPath("$.data.packageReport.summary.conditionBranchCount").value(2))
                .andExpect(jsonPath("$.data.packageReport.summary.parallelStructureCount").value(2))
                .andExpect(jsonPath("$.data.packageReport.summary.designerExpressible").value(false));
    }

    @Test
    void savedUploadedVersionReportIncludesApproverRulesAndUsesTemplateReadGate() throws Exception {
        long templateId = createTemplateWithZip("流程包报告-规则回显", parallelTimerZip(),
                "parallelTimer");
        mockMvc.perform(put("/admin/process/processTemplate/approverRules/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [{"taskDefinitionKey":"first","sourceType":"DEPT_LEADER"},
                                 {"taskDefinitionKey":"second","sourceType":"ROLE","targetId":821}]
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/process/processTemplate/packageReport/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.analysisScope").value("STRUCTURAL"))
                .andExpect(jsonPath("$.data.execution.executabilityUnaffected").value(true))
                .andExpect(jsonPath("$.data.approvalNodes[0].nodeId").value("first"))
                .andExpect(jsonPath("$.data.approvalNodes[0].approverSource").value("RULE"))
                .andExpect(jsonPath("$.data.approvalNodes[0].approverRule.sourceType")
                        .value("DEPT_LEADER"))
                .andExpect(jsonPath("$.data.approvalNodes[1].nodeId").value("second"))
                .andExpect(jsonPath("$.data.approvalNodes[1].approverRule.sourceType").value("ROLE"))
                .andExpect(jsonPath("$.data.approvalNodes[1].approverRule.targetId").value(821))
                .andExpect(jsonPath("$.data.approvalNodes[1].approverRule.targetName")
                        .value("审批角色"))
                .andExpect(jsonPath("$.data.unsupportedNodes[?(@.nodeId=='timerWait')].category")
                        .value(hasItem("TIMER")));

        // 与模板读取同一道页面授予：无审批模板页权限 205。
        mockMvc.perform(get("/admin/process/processTemplate/packageReport/" + templateId)
                        .header("token", plainToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
    }

    @Test
    void visualVersionDoesNotExposeUploadedPackageReport() throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"流程包报告-可视化","processTypeId":1,
                                 "processSource":"VISUAL",
                                 "designDefinition":"{\\"version\\":1,\\"nodes\\":[]}"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?",
                Long.class, "流程包报告-可视化");

        mockMvc.perform(get("/admin/process/processTemplate/packageReport/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("仅上传流程包版本支持查看流程包结构分析"));
    }

    @Test
    void publishingParallelAndTimerPackageStillUsesOriginalValidationAndExecutionEntry()
            throws Exception {
        long templateId = createTemplateWithZip("流程包报告-发布回归", parallelTimerZip(),
                "parallelTimer");
        mockMvc.perform(put("/admin/process/processTemplate/approverRules/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [{"taskDefinitionKey":"first","sourceType":"DEPT_LEADER"},
                                 {"taskDefinitionKey":"second","sourceType":"ROLE","targetId":821},
                                 {"taskDefinitionKey":"third","sourceType":"DEPT_LEADER"}]
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"流程包结构报告回归发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        List<String> entries = zipEntryNames(artifactPath);
        assertTrue(entries.contains("parallel-timer.bpmn20.xml"), String.valueOf(entries));
        assertTrue(entries.contains("oa-approvers.json"), String.valueOf(entries));
        var publication = approvalTemplate.resolveForInitiation(templateId);
        assertTrue(publication.processDefinitionId() != null
                && !publication.processDefinitionId().isBlank());

        // 发布后报告仍可读，原有原件保留。
        mockMvc.perform(get("/admin/process/processTemplate/packageReport/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.unsupportedNodes[?(@.nodeId=='timerWait')].category")
                        .value(hasItem("TIMER")));
    }

    @Test
    void unparsableZipReportReturnsParseErrorWithoutBreakingOriginalUploadOrPublishChecks()
            throws Exception {
        String upload = upload("no-bpmn.zip", zip("readme.txt", "不是流程图"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userTasks", hasSize(0)))
                .andExpect(jsonPath("$.data.packageReport.parseError")
                        .value("流程 zip 里没有可解析的流程图"))
                .andExpect(jsonPath("$.data.packageReport.execution.executabilityUnaffected")
                        .value(true))
                .andReturn().getResponse().getContentAsString();
        String path = JsonPath.read(upload, "$.data.processDefinitionPath");

        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"流程包报告-无图\",\"processTypeId\":1,"
                                + "\"processDefinitionKey\":\"noBpmn\","
                                + "\"processDefinitionPath\":\"" + path + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long templateId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?",
                Long.class, "流程包报告-无图");

        mockMvc.perform(get("/admin/process/processTemplate/packageReport/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.parseError").value("流程 zip 里没有可解析的流程图"))
                .andExpect(jsonPath("$.data.summary.designerExpressible").value(false));

        // 原有发布校验保持不变：解析不出 BPMN 的 zip 仍按原命名消息拒绝。
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"无图发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程 zip 里没有可解析的流程图，无法发布"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = ?",
                Integer.class, templateId));
        assertFalse(entriesOfOriginal(templateId).isEmpty());
    }

    private org.springframework.test.web.servlet.ResultActions upload(String name, byte[] zip)
            throws Exception {
        return mockMvc.perform(multipart("/admin/process/processTemplate/uploadProcessDefinition")
                .file(new MockMultipartFile("file", name, "application/zip", zip))
                .header("token", adminToken()));
    }

    private long createTemplateWithZip(String name, byte[] zipBytes, String processDefinitionKey)
            throws Exception {
        String upload = upload(processDefinitionKey + ".zip", zipBytes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        String path = JsonPath.read(upload, "$.data.processDefinitionPath");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"processTypeId\":1,"
                                + "\"processDefinitionKey\":\"" + processDefinitionKey + "\","
                                + "\"processDefinitionPath\":\"" + path + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private List<String> entriesOfOriginal(long templateId) throws IOException {
        String path = jdbcTemplate.queryForObject(
                "SELECT process_definition_path FROM oa_process_template WHERE id = ?",
                String.class, templateId);
        return zipEntryNames(path);
    }

    private List<String> zipEntryNames(String relativePath) throws IOException {
        Path directory = Path.of("target/test-process-definitions").toAbsolutePath();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(directory.resolve(relativePath)))) {
            ZipEntry entry;
            List<String> names = new java.util.ArrayList<>();
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
            }
            return names;
        }
    }

    private String adminToken() {
        return loginToken("admin");
    }

    private String plainToken() {
        return loginToken("eve");
    }

    private String loginToken(String username) {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = ?", Long.class, username);
        return authTokens.token(userId, username);
    }

    private static byte[] parallelTimerZip() throws IOException {
        return zip("parallel-timer.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="parallelTimer" name="并行与定时器样例" isExecutable="true">
                    <startEvent id="start"/>
                    <parallelGateway id="fork" name="并行开始"/>
                    <userTask id="first" name="一审" activiti:assignee="zhangsan"/>
                    <userTask id="second" name="二审" activiti:assignee="lisi"/>
                    <parallelGateway id="join" name="并行汇合"/>
                    <exclusiveGateway id="amountCheck" name="金额分流" default="flowDefault"/>
                    <userTask id="third" name="财务复核"/>
                    <intermediateCatchEvent id="timerWait" name="等待一小时">
                      <timerEventDefinition>
                        <timeDuration>PT1H</timeDuration>
                      </timerEventDefinition>
                    </intermediateCatchEvent>
                    <boundaryEvent id="timeout" name="超时提醒" attachedToRef="first">
                      <timerEventDefinition>
                        <timeDuration>PT30M</timeDuration>
                      </timerEventDefinition>
                    </boundaryEvent>
                    <endEvent id="end"/>
                    <sequenceFlow id="flowStart" sourceRef="start" targetRef="fork"/>
                    <sequenceFlow id="flowForkFirst" sourceRef="fork" targetRef="first"/>
                    <sequenceFlow id="flowForkSecond" sourceRef="fork" targetRef="second"/>
                    <sequenceFlow id="flowFirstJoin" sourceRef="first" targetRef="join"/>
                    <sequenceFlow id="flowSecondJoin" sourceRef="second" targetRef="join"/>
                    <sequenceFlow id="flowJoinCheck" sourceRef="join" targetRef="amountCheck"/>
                    <sequenceFlow id="flowAmount" sourceRef="amountCheck" targetRef="third">
                      <conditionExpression xsi:type="tFormalExpression">${amount &gt; 5000}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="flowDefault" sourceRef="amountCheck" targetRef="timerWait"/>
                    <sequenceFlow id="flowThirdTimer" sourceRef="third" targetRef="timerWait"/>
                    <sequenceFlow id="flowTimerEnd" sourceRef="timerWait" targetRef="end"/>
                    <sequenceFlow id="flowTimeoutEnd" sourceRef="timeout" targetRef="end"/>
                  </process>
                </definitions>
                """);
    }

    private static byte[] zip(String entryName, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
