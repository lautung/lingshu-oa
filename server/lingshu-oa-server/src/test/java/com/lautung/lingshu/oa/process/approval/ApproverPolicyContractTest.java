package com.lautung.lingshu.oa.process.approval;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * 可视化审批人来源与节点自审策略合同（#575，ADR 0092，A04/A05）：指定人员/部门负责人/
 * 角色/岗位、离职与排除后无人、首节点拒绝、中途阻止与修复重试、三种自审、或签并发、
 * 连续同人两次记录与旧模板自审兼容。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ApproverPolicyContractTest {

    private static final int 审批中 = 1;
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
    private ApprovalListReader approvalListReader;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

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
        jdbcTemplate.update("UPDATE sys_user SET status = 1, is_deleted = 0 WHERE id IN (2, 3, 4, 5)");
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void userSourceIsFrozenIntoTheArtifactAndResolvesEnabledUserAtTaskCreation() throws Exception {
        long templateId = publishVisual("指定人员审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        assertFrozenPolicy(templateId, "USER", 3L, "DENY", null);

        approval.startUp(alice(), form(templateId));
        List<ProcessVo> zhangTasks = pendingOf(zhangsan());
        assertEquals(1, zhangTasks.size(), "指定人员应直接指派给该用户");
        assertTrue(pendingOf(alice()).isEmpty());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void disabledUserFailsStartExplicitlyAndRetrySucceedsAfterReenable() throws Exception {
        long templateId = publishVisual("离职人员审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");

        BusinessException failure = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(templateId)));
        assertEquals("第 1 步审批人无法解析（指定人员）", failure.getMessage());
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", Long.class, templateId));

        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        approval.startUp(alice(), form(templateId));
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void newDesignDefaultsToDenySelfForDeptLeaderRoleAndUserSources() throws Exception {
        long deptTemplate = publishVisual("默认禁止部门自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """);
        // alice 在自审部门（804）：负责人就是她自己，新节点默认禁止自审。
        BusinessException dept = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(deptTemplate)));
        assertEquals("第 1 步审批人无法解析（部门负责人）", dept.getMessage());
        assertNoProcess(deptTemplate);

        long userTemplate = publishVisual("默认禁止指定自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":2}}
                ]}
                """);
        BusinessException user = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(userTemplate)));
        assertEquals("第 1 步审批人无法解析（指定人员）", user.getMessage());
        assertNoProcess(userTemplate);

        long roleTemplate = publishVisual("默认禁止角色自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":825}}
                ]}
                """);
        BusinessException role = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(roleTemplate)));
        assertEquals("第 1 步审批人无法解析（角色）", role.getMessage());
        assertNoProcess(roleTemplate);
    }

    @Test
    void allowSelfApprovalLetsTheApplicantApproveOwnRequest() throws Exception {
        long templateId = publishVisual("允许自审", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"ALLOW"}}
                ]}
                """);
        assertFrozenPolicy(templateId, "DEPT_LEADER", null, "ALLOW", null);

        approval.startUp(alice(), form(templateId));
        assertEquals(1, pendingOf(alice()).size(), "允许自审时申请人可以处理本人申请");
        approve(alice());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void selfApprovalTransferRedirectsBothDeptLeaderAndUserConflictsToDesignatedUsers() throws Exception {
        long templateId = publishVisual("自审转交", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":3}},
                  {"id":"node_2","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":2},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """);
        assertFrozenPolicy(templateId, "DEPT_LEADER", null, "TRANSFER", 3L);

        approval.startUp(alice(), form(templateId));
        assertTrue(pendingOf(alice()).isEmpty(), "自审冲突应改派，不落到申请人");
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void publishRejectsDisabledOrMissingUsersAndTransferTargets() throws Exception {
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        long userTemplate = saveVisual("发布校验指定人员", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"指定人员审批",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        expectPublishRejected(userTemplate, "审批节点[指定人员审批]的指定人员不存在或已停用");

        long transferTemplate = saveVisual("发布校验转交人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """);
        expectPublishRejected(transferTemplate, "审批节点[部门审批]的转交人不存在或已停用");
    }

    @Test
    void midwayDisabledUserBlocksDecisionAndRetrySucceedsAfterFix() throws Exception {
        long templateId = publishVisual("中途离职修复", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");

        BusinessException failure = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals("第 2 步审批人无法解析（指定人员）", failure.getMessage());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ?", Long.class, processId),
                "失败的处理不得留下账本记录");
        assertEquals(1, pendingOf(zhangsan()).size(), "任务仍 PENDING 可重试");

        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 4");
        approve(zhangsan());
        assertEquals(1, pendingOf(lisi()).size());
        approve(lisi());
        assertEquals(审批通过, processStatus(latestProcessId()));
    }

    @Test
    void midwayRoleEmptyAfterExcludingApplicantBlocksAndRetrySucceedsAfterFix() throws Exception {
        long templateId = publishVisual("中途排除无人修复", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"ROLE","targetId":825}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        BusinessException failure = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals("第 2 步审批人无法解析（角色）", failure.getMessage());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size());

        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (825, 3, 0)");
        approve(zhangsan());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(latestProcessId()));
        assertEquals(2L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, processId));
    }

    @Test
    void consecutiveNodesWithTheSameApproverKeepTwoSeparateRecords() throws Exception {
        long templateId = publishVisual("连续同人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size(), "连续节点不去重，同一人继续处理下一节点");
        approve(zhangsan());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(2L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, processId), "连续同人应保留两次处理记录");
    }

    @Test
    void concurrentCandidateClaimsInVisualRoleNodeHaveExactlyOneCommittedWinner() throws Exception {
        long templateId = publishVisual("或签并发", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"三人或签",
                   "approver":{"sourceType":"ROLE","targetId":823}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String taskId = pendingOf(zhangsan()).get(0).getTaskId();
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(1, pendingOf(eve()).size());

        List<Throwable> failures = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> decide(zhangsan(), processId, taskId),
                () -> decide(lisi(), processId, taskId)));
        int successes = 0;
        int forbidden = 0;
        for (Throwable failure : failures) {
            if (failure == null) {
                successes++;
                continue;
            }
            assertTrue(failure instanceof BusinessException, "并发后到者按业务失败拒绝: " + failure);
            assertEquals(403, ((BusinessException) failure).getCode());
            forbidden++;
        }
        assertEquals(1, successes, "同一候选任务只能有一个候选人提交成功");
        assertEquals(1, forbidden, "并发后到者必须被精确的 403 业务拒绝");
        assertEquals(审批通过, processStatus(processId));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? AND action_type = 'APPROVE'",
                Long.class, processId));
    }

    @Test
    void ruleTargetsIncludesEnabledUsersForDesignerSelection() throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/ruleTargets")
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> users = JsonPath.read(body, "$.data.users");
        assertTrue(users.stream().anyMatch(row -> ((Number) row.get("id")).intValue() == 3
                        && "张三".equals(row.get("name"))),
                "启用用户进指定人员选项");
        assertTrue(users.stream().noneMatch(row -> ((Number) row.get("id")).intValue() == 99),
                "停用用户不进指定人员选项");
    }

    private void decide(SysUser approver, Long processId, String taskId) {
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(processId);
        decision.setTaskId(taskId);
        decision.setStatus(1);
        approval.approve(approver, decision);
    }

    private long publishVisual(String name, String design) throws Exception {
        long templateId = saveVisual(name, design);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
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

    private void expectPublishRejected(long templateId, String message) throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(message));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));
    }

    private void assertFrozenPolicy(long templateId, String sourceType, Long targetId,
                                    String mode, Long transferUser) throws Exception {
        String artifactPath = jdbcTemplate.queryForObject(
                "SELECT artifact_path FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, templateId);
        byte[] artifact = Files.readAllBytes(
                Path.of("target/test-process-definitions").toAbsolutePath().resolve(artifactPath));
        String sidecar = zipEntry(artifact, "oa-approvers.json");
        assertEquals(sourceType, JsonPath.read(sidecar, "$.rules[0].sourceType"));
        if (targetId != null) {
            assertEquals(targetId.intValue(), (int) JsonPath.read(sidecar, "$.rules[0].targetId"));
        }
        assertEquals(mode, JsonPath.read(sidecar, "$.rules[0].selfApprovalMode"));
        if (transferUser != null) {
            assertEquals(transferUser.intValue(), (int) JsonPath.read(sidecar, "$.rules[0].transferUser"));
        }
    }

    private static String zipEntry(byte[] zipBytes, String name) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (name.equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("缺少条目 " + name);
    }

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user).getRecords();
    }

    private void approve(SysUser user) {
        List<ProcessVo> tasks = pendingOf(user);
        assertFalse(tasks.isEmpty(), user.getUsername() + " 应有待处理任务");
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(tasks.get(0).getId());
        decision.setTaskId(tasks.get(0).getTaskId());
        decision.setStatus(1);
        approval.approve(user, decision);
    }

    private void assertNoProcess(long templateId) {
        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", Long.class, templateId));
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private ProcessFormVo form(long templateId) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"reason\":\"测试\"}}");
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
