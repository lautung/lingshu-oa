package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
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
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 09/20（#574，ADR 0095）：未完成配置保存、修订乐观锁与过期发布拒绝（A11）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateSaveConcurrencyContractTest {

    private static final String AMOUNT_FORM = """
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
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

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
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
    }

    @Test
    void incompleteVisualDraftSavesAndPublishesOnlyAfterCompletionWithRevisionAdvancing() throws Exception {
        String token = adminToken();
        String incomplete = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批"},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[{"id":"branch_1","name":"大额加审",
                     "groups":[{"conditions":[{"field":"ghost","operator":"GT","value":""}]}],
                     "nodes":[]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        long id = saveVisual(token, "未完成配置模板", incomplete, AMOUNT_FORM);
        assertEquals(0, revisionOf(id));
        assertEquals(incomplete, jdbcTemplate.queryForObject(
                "SELECT design_definition FROM oa_process_template WHERE id = ?", String.class, id));

        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点[财务审批]缺少审批人来源"));
        assertEquals(0, statusOf(id));
        assertEquals(0, revisionOf(id));
        assertEquals(0L, publicationCount(id));

        String completed = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[{"id":"branch_1","name":"大额加审",
                     "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                     "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                               "approver":{"sourceType":"DEPT_LEADER"}}]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        updateVisual(token, id, 0, "完成配置模板", completed, AMOUNT_FORM, 200);
        assertEquals(1, revisionOf(id));

        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(ApprovalTemplateSupport.修订冲突));
        assertEquals(0, statusOf(id));
        assertEquals(0L, publicationCount(id));

        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, id);
        assertEquals(1, statusOf(id));
        assertEquals(2, revisionOf(id));
        assertEquals(1L, publicationCount(id));
    }

    @Test
    void incompleteConditionAndUnknownFieldCanBeSavedButBlockPublish() throws Exception {
        String token = adminToken();
        String unknownField = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[{"id":"branch_1","name":"大额加审",
                     "groups":[{"conditions":[{"field":"ghost","operator":"GT","value":"5000"}]}],
                     "nodes":[]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        long id = saveVisual(token, "字段待修复模板", unknownField, AMOUNT_FORM);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件字段[ghost]不存在"));

        String missingThreshold = unknownField.replace("\"field\":\"ghost\"", "\"field\":\"amount\"")
                .replace("\"value\":\"5000\"", "\"value\":\"\"");
        updateVisual(token, id, 0, "阈值待补模板", missingThreshold, AMOUNT_FORM, 200);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":1,\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件分支[大额加审]缺少判断阈值"));
        assertEquals(0, statusOf(id));

        String complete = missingThreshold.replace("\"value\":\"\"", "\"value\":\"5000\"");
        updateVisual(token, id, 1, "条件完整模板", complete, AMOUNT_FORM, 200);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, id);
        assertEquals(1, statusOf(id));
        assertEquals(3, revisionOf(id));
    }

    @Test
    void saveRejectsBlankNameDamagedOrMalformedContentAndMissingRevision() throws Exception {
        String token = adminToken();
        Map<String, Object> blankName = new LinkedHashMap<>();
        blankName.put("name", "   ");
        blankName.put("processTypeId", 1);
        blankName.put("processSource", "VISUAL");
        blankName.put("designDefinition", "{\"version\":1,\"nodes\":[]}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(blankName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板名称不能为空"));

        long before = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process_template", Long.class);
        Map<String, Object> broken = new LinkedHashMap<>();
        broken.put("name", "损坏内容模板");
        broken.put("processTypeId", 1);
        broken.put("processSource", "VISUAL");
        broken.put("designDefinition", "{broken");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(broken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程设计定义无法解析"));

        Map<String, Object> malformed = new LinkedHashMap<>();
        malformed.put("name", "结构损坏模板");
        malformed.put("processTypeId", 1);
        malformed.put("processSource", "VISUAL");
        malformed.put("designDefinition", "{\"version\":1,\"nodes\":{}}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(malformed)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程设计定义缺少 nodes 数组"));

        Map<String, Object> blankNodeName = new LinkedHashMap<>();
        blankNodeName.put("name", "节点无名模板");
        blankNodeName.put("processTypeId", 1);
        blankNodeName.put("processSource", "VISUAL");
        blankNodeName.put("designDefinition",
                "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\" \"}]}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(blankNodeName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点名称不能为空"));
        assertEquals(before, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template", Long.class));

        long id = saveVisual(token, "修订校验模板",
                "{\"version\":1,\"nodes\":[]}", "[]");
        Map<String, Object> missingRevision = new LinkedHashMap<>();
        missingRevision.put("id", id);
        missingRevision.put("name", "缺少修订");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(missingRevision)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板修订不能为空"));
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板修订不能为空"));
        assertEquals("修订校验模板", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, id));
    }

    @Test
    void saveAndUpdateReturnIdAndRevisionForContinuedEditing() throws Exception {
        String token = adminToken();
        Map<String, Object> create = new LinkedHashMap<>();
        create.put("name", "自动保存响应模板");
        create.put("processTypeId", 1);
        create.put("processSource", "VISUAL");
        create.put("designDefinition", "{\"version\":1,\"nodes\":[]}");
        create.put("formProps", "[]");
        create.put("formOptions", "{}");
        String created = mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(create)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.revision").value(0))
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(created).path("data").path("id").asLong();

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("id", id);
        update.put("revision", 0);
        update.put("name", "自动保存后续编辑");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.revision").value(1));
        assertEquals(1, revisionOf(id));
        assertEquals("自动保存后续编辑", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, id));

        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(ApprovalTemplateSupport.修订冲突));
        assertEquals("自动保存后续编辑", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, id));
        assertEquals(1, revisionOf(id));
    }

    @Test
    void twoEditorsWithSameRevisionOnlyFirstSaveWinsAndConflictKeepsWinnerContent() throws Exception {
        String token = adminToken();
        long id = saveVisual(token, "并发编辑模板", "{\"version\":1,\"nodes\":[]}", "[]");

        Map<String, Object> first = new LinkedHashMap<>();
        first.put("id", id);
        first.put("revision", 0);
        first.put("name", "甲管理员修改");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, revisionOf(id));

        Map<String, Object> stale = new LinkedHashMap<>();
        stale.put("id", id);
        stale.put("revision", 0);
        stale.put("name", "乙管理员修改");
        stale.put("designDefinition", "{\"version\":1,\"nodes\":[]}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(stale)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(ApprovalTemplateSupport.修订冲突));
        assertEquals("甲管理员修改", jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, id));
        assertEquals(1, revisionOf(id));

        mockMvc.perform(get("/admin/process/processTemplate/get/" + id).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.name").value("甲管理员修改"));
    }

    @Test
    void concurrentSavesWithSameRevisionOnlyOneSucceeds() throws Exception {
        String token = adminToken();
        long id = saveVisual(token, "并发保存模板", "{\"version\":1,\"nodes\":[]}", "[]");

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> saveDirect(id, 0, "并发甲"),
                () -> saveDirect(id, 0, "并发乙")));
        long successes = errors.stream().filter(error -> error == null).count();
        long conflicts = errors.stream()
                .filter(error -> error instanceof BusinessException business
                        && business.getCode() == 201
                        && ApprovalTemplateSupport.修订冲突.equals(business.getMessage()))
                .count();
        assertEquals(1, successes, "并发保存只允许一个成功: " + errors);
        assertEquals(1, conflicts, "另一个应以修订冲突被拒: " + errors);
        assertEquals(1, revisionOf(id));
        String savedName = jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, id);
        assertTrue("并发甲".equals(savedName) || "并发乙".equals(savedName), savedName);
        assertNull(jdbcTemplate.queryForObject(
                "SELECT process_definition_key FROM oa_process_template WHERE id = ?",
                String.class, id));
    }

    private void saveDirect(long id, int revision, String name) {
        ProcessTemplate update = new ProcessTemplate();
        update.setId(id);
        update.setRevision(revision);
        update.setName(name);
        processTemplateService.saveUnpublished(update);
    }

    private long saveVisual(String token, String name, String design, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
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

    private void updateVisual(String token, long id, int revision, String name,
                              String design, String formProps, int expectedCode) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        body.put("revision", revision);
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private int revisionOf(long id) {
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, id);
        return revision == null ? 0 : revision;
    }

    private int statusOf(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, id);
        return status == null ? -1 : status;
    }

    private long publicationCount(long id) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = ?",
                Long.class, id);
        return count == null ? 0L : count;
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }
}
