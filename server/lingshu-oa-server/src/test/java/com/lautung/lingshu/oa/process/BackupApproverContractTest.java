package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 组织缺员备用审批人与自审转交区分合同（#601，P4a）：
 * <ul>
 *   <li>仅组织缺员（规则解析不到启用人员）时启用备用审批人并记录原因；</li>
 *   <li>仅因排除申请人而无人时按既有自审策略（禁止/允许/转交）处理，不启用备用人；</li>
 *   <li>备用人同样受自审限制，备用人失效仍无人时阻断并定位节点，修复后可重试；</li>
 *   <li>模拟与真实 Flowable 在缺员、自审、备用人失效三种情况下一致，并展示启用与原因；</li>
 *   <li>备用审批人随发布产物冻结，未配置时不改变旧产物形状。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class BackupApproverContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;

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
    void resetState() {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
    }

    @AfterEach
    void clearState() {
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void organizationShortageUsesBackupAndRecordsReasonInSimulationAndRealApproval() throws Exception {
        long templateId = publishVisual("缺员启用备用审批人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);

        // 发布产物冻结备用审批人规则。
        String sidecar = artifactEntry(templateId, "oa-approvers.json");
        assertEquals("USER", JsonPath.read(sidecar, "$.rules[0].backupSourceType"));
        assertEquals(4, (int) JsonPath.read(sidecar, "$.rules[0].backupTargetId"));

        // 主审批人停用 → 组织缺员：模拟展示备用审批人启用与原因。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 3");
        JsonNode run = simulate(templateId, 2L, adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        JsonNode step = run.path("steps").get(0);
        assertTrue(step.path("backupApproverUsed").asBoolean(), step.toString());
        assertEquals("指定人员不存在或已停用", step.path("backupReason").asText());
        assertEquals(List.of("lisi"), usernames(step));

        // 真实审批与模拟一致：任务派给备用审批人并留痕启用原因。
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertEquals(1, pendingOf(lisi()).size());
        Map<String, Object> record = fallbackRecord(processId);
        assertEquals("系统", record.get("operate_user"));
        String description = String.valueOf(record.get("description"));
        assertTrue(description.contains("组织缺员"), description);
        assertTrue(description.contains("指定人员不存在或已停用"), description);
        assertEquals("李四", record.get("target_user_name"));
        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void selfApprovalExclusionFollowsPolicyWithoutUsingBackup() throws Exception {
        // 角色 825 仅申请人 alice：排除申请人后无人，但配置了备用审批人也不得启用。
        long denyTemplate = publishVisual("自审禁止不启用备用", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":825},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        JsonNode denied = simulate(denyTemplate, 2L, adminToken()).path("data");
        assertFalse(denied.path("success").asBoolean());
        assertEquals("node_1", denied.path("errorNodeId").asText());
        assertEquals("START", denied.path("errorPhase").asText());
        assertEquals("第 1 步审批人无法解析（角色）", denied.path("error").asText());
        BusinessException deniedReal = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(denyTemplate)));
        assertEquals(denied.path("error").asText(), deniedReal.getMessage());
        assertEquals(0L, processCountForTemplate(denyTemplate));

        // 转交指定人员：走自审转交人，不是备用审批人。
        long transferTemplate = publishVisual("自审转交不启用备用", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":825},
                   "selfApproval":{"mode":"TRANSFER","transferUser":5},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        JsonNode transferred = simulate(transferTemplate, 2L, adminToken()).path("data");
        assertTrue(transferred.path("success").asBoolean(), transferred.toString());
        JsonNode transferStep = transferred.path("steps").get(0);
        assertFalse(transferStep.path("backupApproverUsed").asBoolean(false));
        assertEquals(List.of("eve"), usernames(transferStep));
        approval.startUp(alice(), form(transferTemplate));
        assertTrue(pendingOf(lisi()).isEmpty(), "不应派给备用审批人");
        assertEquals(1, pendingOf(eve()).size());
        approve(eve());
        assertEquals(审批通过, latestProcessId() == null ? -99 : processStatus(latestProcessId()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcessId());

        // 允许自审：直接由申请人处理，同样不启用备用审批人。
        long allowTemplate = publishVisual("自审允许不启用备用", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":825},
                   "selfApproval":{"mode":"ALLOW"},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        JsonNode allowed = simulate(allowTemplate, 2L, adminToken()).path("data");
        assertTrue(allowed.path("success").asBoolean(), allowed.toString());
        JsonNode allowStep = allowed.path("steps").get(0);
        assertFalse(allowStep.path("backupApproverUsed").asBoolean(false));
        assertEquals(List.of("alice"), usernames(allowStep));
        approval.startUp(alice(), form(allowTemplate));
        assertTrue(pendingOf(lisi()).isEmpty());
        assertEquals(1, pendingOf(alice()).size());
        approve(alice());
        assertEquals(审批通过, latestProcessId() == null ? -99 : processStatus(latestProcessId()));
    }

    @Test
    void backupApproverObeysSelfApprovalPolicy() throws Exception {
        long denyTemplate = publishVisual("备用也受自审限制", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        // 主审批人停用，备用审批人 lisi 正好是申请人 → DENY 下仍无人可审。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 3");
        JsonNode denied = simulate(denyTemplate, 4L, adminToken()).path("data");
        assertFalse(denied.path("success").asBoolean());
        assertEquals("node_1", denied.path("errorNodeId").asText());
        assertEquals("第 1 步审批人无法解析（备用审批人：指定人员）", denied.path("error").asText());
        BusinessException deniedReal = assertThrows(BusinessException.class,
                () -> approval.startUp(lisi(), form(denyTemplate)));
        assertEquals(denied.path("error").asText(), deniedReal.getMessage());
        assertEquals(0L, processCountForTemplate(denyTemplate));

        // 允许自审时备用人可以就是申请人（发布校验要求主审批人当前启用）。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 3");
        long allowTemplate = publishVisual("备用允许自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "selfApproval":{"mode":"ALLOW"},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 3");
        JsonNode allowed = simulate(allowTemplate, 4L, adminToken()).path("data");
        assertTrue(allowed.path("success").asBoolean(), allowed.toString());
        assertTrue(allowed.path("steps").get(0).path("backupApproverUsed").asBoolean());
        assertEquals(List.of("lisi"), usernames(allowed.path("steps").get(0)));
        approval.startUp(lisi(), form(allowTemplate));
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void invalidBackupApproverBlocksWithNodeLocationAndRetrySucceedsAfterFix() throws Exception {
        long templateId = publishVisual("备用人失效重试", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id IN (3, 4)");

        JsonNode failed = simulate(templateId, 2L, adminToken()).path("data");
        assertFalse(failed.path("success").asBoolean());
        assertEquals("node_1", failed.path("errorNodeId").asText());
        assertEquals("财务审批", failed.path("errorNodeName").asText());
        assertEquals("START", failed.path("errorPhase").asText());
        assertEquals("第 1 步审批人无法解析（备用审批人：指定人员）", failed.path("error").asText());
        BusinessException failedReal = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(templateId)));
        assertEquals(failed.path("error").asText(), failedReal.getMessage());
        assertEquals(0L, processCountForTemplate(templateId));

        // 修复备用审批人后重试：模拟与真实审批均成功并留痕。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        JsonNode fixed = simulate(templateId, 2L, adminToken()).path("data");
        assertTrue(fixed.path("success").asBoolean(), fixed.toString());
        assertTrue(fixed.path("steps").get(0).path("backupApproverUsed").asBoolean());
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertEquals(1, pendingOf(lisi()).size());
        assertTrue(String.valueOf(fallbackRecord(processId).get("description")).contains("组织缺员"));
        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void midwayBackupInvalidBlocksDecisionAndRetrySucceedsAfterFix() throws Exception {
        long templateId = publishVisual("中途备用人失效重试", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":5},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        // 二审主审批人停用且备用审批人停用 → 中途处理阻断并定位第二步。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id IN (4, 5)");
        BusinessException blocked = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals("第 2 步审批人无法解析（备用审批人：指定人员）", blocked.getMessage());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size(), "处理失败回滚后原任务仍待处理");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVER_FALLBACK'", processId));

        // 修复备用审批人后重试同一处理：成功进入二审并派给备用审批人。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        approve(zhangsan());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVER_FALLBACK'", processId));
        String description = String.valueOf(fallbackRecord(processId).get("description"));
        assertTrue(description.contains("第 2 步"), description);
        assertTrue(description.contains("指定人员不存在或已停用"), description);
        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void countersignShortageUsesBackupRosterAndRecordsOnce() throws Exception {
        long templateId = publishVisual("会签缺员启用备用", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":821},
                   "approvalMode":"COUNTERSIGN",
                   "backupApprover":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        // 角色成员全部移除 → 组织缺员，会签名单回退到备用审批人。
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 821");
        JsonNode run = simulate(templateId, 2L, adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        JsonNode step = run.path("steps").get(0);
        assertTrue(step.path("backupApproverUsed").asBoolean());
        assertEquals("没有启用成员", step.path("backupReason").asText());
        assertEquals(List.of("eve"), usernames(step));

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertEquals(1, pendingOf(eve()).size());
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertTrue(pendingOf(lisi()).isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVER_FALLBACK'", processId));
        approve(eve());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void publishRejectsInvalidBackupApproverTarget() throws Exception {
        long templateId = saveVisual("发布校验备用目标", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "backupApprover":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        String checkBody = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + templateId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode blocking = objectMapper.readTree(checkBody).path("data").path("blocking");
        boolean found = false;
        for (JsonNode issue : blocking) {
            if (issue.path("message").asText().contains("备用审批人指定人员不存在或已停用")) {
                found = true;
            }
        }
        assertTrue(found, blocking.toString());

        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, templateId);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":" + (revision == null ? 0 : revision)
                                + ",\"releaseNote\":\"测试发布\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批节点[财务审批]的备用审批人指定人员不存在或已停用"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private long publishVisual(String name, String design) throws Exception {
        long templateId = saveVisual(name, design);
        PublishTestSupport.simulateAndPublish(mockMvc, jdbcTemplate, objectMapper, authTokens, templateId);
        return templateId;
    }

    private long saveVisual(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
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
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private JsonNode simulate(long versionId, long applicantId, String token) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", Map.of());
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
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

    private String artifactEntry(long templateId, String entryName) throws IOException {
        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        byte[] artifact = Files.readAllBytes(
                Path.of("target/test-process-definitions").toAbsolutePath().resolve(artifactPath));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(artifact), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entryName.equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("缺少条目 " + entryName);
    }

    private Map<String, Object> fallbackRecord(Long processId) {
        return jdbcTemplate.queryForMap(
                "SELECT operate_user, description, target_user_name FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'APPROVER_FALLBACK' "
                        + "ORDER BY id DESC LIMIT 1", processId);
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user).getRecords();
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

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private ProcessFormVo form(long templateId) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{}}");
        return form;
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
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
