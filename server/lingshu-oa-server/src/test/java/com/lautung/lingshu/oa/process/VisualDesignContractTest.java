package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 可视化设计版本合同（#572，ADR 0091/0094）：保存结构化设计定义、发布生成确定性 BPMN、
 * 冻结 sidecar 产物并由真实 Flowable 执行单级审批到结束。A01 最小路径。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class VisualDesignContractTest {

    private static final int 审批通过 = 2;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalTemplate approvalTemplate;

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

    @AfterEach
    void clearState() {
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void visualTemplateSavesGeneratesBpmnAndRunsSingleApprovalToTheEnd() throws Exception {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"},"position":{"x":120,"y":0}}
                ]}
                """;
        String token = adminToken();
        long templateId = saveVisualTemplate(token, "可视化单级审批", design);

        assertEquals("VISUAL", jdbcTemplate.queryForObject(
                "SELECT process_source FROM oa_process_template WHERE id = ?", String.class, templateId));
        assertEquals(design, jdbcTemplate.queryForObject(
                "SELECT design_definition FROM oa_process_template WHERE id = ?", String.class, templateId));
        mockMvc.perform(get("/admin/process/processTemplate/get/" + templateId)
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.processSource").value("VISUAL"))
                .andExpect(jsonPath("$.data.designDefinition").value(design));

        // 发布前不要求任何流程 zip，但设计结构与审批人必须完整；可视化版本还需一次有效成功模拟。
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));
        String publicationKey = jdbcTemplate.queryForObject(
                "SELECT process_definition_key FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        assertEquals("visual_" + templateId + "_v1", publicationKey);
        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        String artifactSha = jdbcTemplate.queryForObject(
                "SELECT artifact_sha256 FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        assertTrue(artifactPath.startsWith("processes/sha256/"), artifactPath);
        assertEquals(64, artifactSha.length());
        byte[] artifact = Files.readAllBytes(
                Path.of("target/test-process-definitions").toAbsolutePath().resolve(artifactPath));
        assertTrue(zipEntries(artifact).contains("visual_" + templateId + "_v1.bpmn20.xml"));
        assertTrue(zipEntries(artifact).contains("oa-approvers.json"));
        // 原始设计定义保留，不被生成产物覆盖。
        assertEquals(design, jdbcTemplate.queryForObject(
                "SELECT design_definition FROM oa_process_template WHERE id = ?", String.class, templateId));

        // 真实 Flowable：lisi（研发部 801，负责人 zhangsan）发起单级审批 → zhangsan 处理 → 结束。
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"reason\":\"测试\"}}");
        approval.startUp(lisi, form);

        List<ProcessVo> pending = approvalListReader.pending(new Page<>(1, 10), zhangsan).getRecords();
        assertEquals(1, pending.size(), "单级审批应直接指派给部门负责人");
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(pending.get(0).getId());
        decision.setTaskId(pending.get(0).getTaskId());
        decision.setStatus(1);
        approval.approve(zhangsan, decision);

        assertEquals(审批通过, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, pending.get(0).getId()));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count(),
                "单级审批处理完成后流程实例应结束");
        assertTrue(approvalTemplate.canWrite(templateId) == false);
    }

    @Test
    void saveValidatesDesignStructureAndUpdatePersistsChanges() throws Exception {
        String token = adminToken();

        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "损坏设计模板",
                                "processTypeId", 1,
                                "processSource", "VISUAL",
                                "designDefinition", "{broken"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程设计定义无法解析"));
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template WHERE name = '损坏设计模板'", Long.class));

        // 未完成配置（无审批人）可保存，但发布时明确拒绝。
        String incomplete = """
                {"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"财务审批"}]}
                """;
        long templateId = saveVisualTemplate(token, "未完成可视化模板", incomplete);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点[财务审批]缺少审批人来源"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));

        // 补全设计后更新：结构化 JSON 是唯一编辑依据，保存后读回还原。
        String completed = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务经理审批",
                   "approver":{"sourceType":"ROLE","targetId":821}}
                ]}
                """;
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("id", templateId);
        update.put("revision", 0);
        update.put("designDefinition", completed);
        update.put("processSource", "VISUAL");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(completed, processTemplateService.read(templateId).getDesignDefinition());

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));
    }

    @Test
    void visualPublishRequiresAtLeastOneApprovalNode() throws Exception {
        String token = adminToken();
        long templateId = saveVisualTemplate(token, "空白可视化模板", "{\"version\":1,\"nodes\":[]}");

        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程至少需要一个审批节点"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));
    }

    @Test
    void rejectsOverlongNodeAndBranchNamesOnSaveAndPublishAndAllowsExactLimit() throws Exception {
        String token = adminToken();
        String over = "审".repeat(201);
        String ok = "审".repeat(200);
        String approvalOver = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"" + over + "\",\"approver\":{\"sourceType\":\"DEPT_LEADER\"}}]}";
        String conditionOver = "{\"version\":1,\"nodes\":[{\"id\":\"cond_1\",\"type\":\"CONDITION\","
                + "\"name\":\"" + over + "\",\"branches\":[{\"id\":\"branch_1\",\"name\":\"正常分支\","
                + "\"groups\":[{\"conditions\":[]}],\"nodes\":[]}],"
                + "\"defaultBranch\":{\"id\":\"cond_1_default\",\"name\":\"默认分支\",\"nodes\":[]}}]}";
        String branchOver = "{\"version\":1,\"nodes\":[{\"id\":\"cond_1\",\"type\":\"CONDITION\","
                + "\"name\":\"金额分流\",\"branches\":[{\"id\":\"branch_1\",\"name\":\"" + over + "\","
                + "\"groups\":[{\"conditions\":[]}],\"nodes\":[]}],"
                + "\"defaultBranch\":{\"id\":\"cond_1_default\",\"name\":\"默认分支\",\"nodes\":[]}}]}";
        expectSaveRejected(token, "过长审批节点名称", approvalOver, "审批节点名称过长（最多 200 个字符）");
        expectSaveRejected(token, "过长条件节点名称", conditionOver, "条件分支节点名称过长（最多 200 个字符）");
        expectSaveRejected(token, "过长分支名称", branchOver,
                "条件分支节点[金额分流]的分支[branch_1]名称过长（最多 200 个字符）");
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template WHERE name IN ('过长审批节点名称','过长条件节点名称','过长分支名称')",
                Long.class));

        String approvalOk = approvalOver.replace(over, ok);
        long publishId = saveVisualTemplate(token, "发布过长名称模板", approvalOk);
        jdbcTemplate.update("UPDATE oa_process_template SET design_definition = ? WHERE id = ?",
                approvalOver, publishId);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + publishId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点名称过长（最多 200 个字符）"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, publishId));

        long okId = saveVisualTemplate(token, "名称边界模板", "{\"version\":1,\"nodes\":[]}");
        jdbcTemplate.update("UPDATE oa_process_template SET design_definition = ? WHERE id = ?",
                allocation200(ok), okId);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, okId);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, okId));
    }

    @Test
    void rejectsDeptLeaderWithTargetIdOnSaveCheckSimulationAndPublish() throws Exception {
        String token = adminToken();
        String invalid = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"部门审批\",\"approver\":{\"sourceType\":\"DEPT_LEADER\",\"targetId\":3}}]}";
        String message = "部门负责人来源按发起人所在部门解析，不指定目标";
        expectSaveRejected(token, "部门负责人带目标模板", invalid, message);

        long id = saveVisualTemplate(token, "部门负责人检查模板", allocation200("部门审批"));
        jdbcTemplate.update("UPDATE oa_process_template SET design_definition = ? WHERE id = ?",
                invalid, id);
        mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + id)
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.blocking[0].message").value(message));
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
        mockMvc.perform(post("/admin/process/processTemplate/simulate/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":4,\"testData\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private void expectSaveRejected(String token, String name, String design, String message)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
    }

    private static String allocation200(String name) {
        return "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\""
                + name + "\",\"approver\":{\"sourceType\":\"USER\",\"targetId\":3}}]}";
    }

    private long saveVisualTemplate(String token, String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private static List<String> zipEntries(byte[] zipBytes) throws Exception {
        List<String> names = new java.util.ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
            }
        }
        return names;
    }
}
