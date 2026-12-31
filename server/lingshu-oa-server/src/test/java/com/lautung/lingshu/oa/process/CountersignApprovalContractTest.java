package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.approval.ApprovalWriter;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionReassignRequest;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 节点全员会签合同（#599，P3a）：
 * <ul>
 *   <li>进入节点时按冻结规则与当时组织确定名单，后续入职/调岗不自动增减；</li>
 *   <li>全员分别表态，全部同意才继续；任一拒绝即终结整条审批，保留已有决定；</li>
 *   <li>禁止转给同节点其他会签人，允许各人独立转办、前加签与后加签；</li>
 *   <li>模拟与真实 Flowable 一致；原有或签行为不变。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class CountersignApprovalContractTest {

    private static final int 审批中 = 1;
    private static final int 审批通过 = 2;
    private static final int 已拒绝 = -1;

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
    private ApprovalWriter approvalWriter;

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
    void countersignFreezesRosterAtNodeEntryAndSimulationMatchesRealFlow() throws Exception {
        long templateId = publishVisual("全员会签", countersignDesign(821));

        // 发布产物冻结会签方式，并生成并行多实例 BPMN。
        String sidecar = artifactEntry(templateId, "oa-approvers.json");
        assertEquals("COUNTERSIGN", JsonPath.read(sidecar, "$.rules[0].approvalMode"));
        String bpmn = artifactEntry(templateId, "visual_" + templateId + "_v1.bpmn20.xml");
        assertTrue(bpmn.contains("<multiInstanceLoopCharacteristics isSequential=\"false\""), bpmn);
        assertTrue(bpmn.contains("countersignRoster.resolve(execution, 'node_1')"), bpmn);

        // 模拟与真实 Flowable 使用相同组织与申请人：列出全部会签人，且不是或签候选。
        JsonNode run = simulate(templateId, 2L, Map.of(), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        JsonNode step = run.path("steps").get(0);
        assertEquals("COUNTERSIGN", step.path("approvalMode").asText());
        assertFalse(step.path("candidate").asBoolean(), "会签不是或签候选");
        assertEquals(Set.of("zhangsan", "lisi"), new LinkedHashSet<>(usernames(step)));

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String instanceId = processInstanceId(processId);
        assertEquals(1, pendingOf(zhangsan()).size());
        assertEquals(1, pendingOf(lisi()).size());
        assertTrue(pendingOf(alice()).isEmpty());
        assertEquals(2L, taskService.createTaskQuery().processInstanceId(instanceId).count());

        // 进入节点后的组织变化不自动增减名单：eve 加入角色、lisi 移出角色。
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (821, 5, 0)");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = 821 AND user_id = 4");
        assertTrue(pendingOf(eve()).isEmpty(), "后续加入组织不自动增加会签人");
        assertEquals(1, pendingOf(lisi()).size(), "名单已冻结，移出角色不影响在途任务");
        assertEquals(2L, taskService.createTaskQuery().processInstanceId(instanceId).count());

        // 全部同意才继续；同一会签人重复处理同一任务被拒绝。
        ProcessVo zhangRow = pendingOf(zhangsan()).get(0);
        approve(zhangsan());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(lisi()).size());
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan(), decision(zhangRow, 1)));
        assertEquals(403, duplicate.getCode());
        approve(lisi());
        assertEquals(审批通过, processStatus(processId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count());
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE'", processId));
    }

    @Test
    void anyCountersignerRejectionTerminatesWholeApprovalAndCancelsOtherTasks() throws Exception {
        long templateId = publishVisual("会签拒绝", countersignDesign(821));

        // 立即拒绝：同节点其他会签人的未决任务一并取消。
        approval.startUp(alice(), form(templateId));
        Long firstProcessId = latestProcessId();
        String firstInstanceId = processInstanceId(firstProcessId);
        reject(zhangsan());
        assertEquals(已拒绝, processStatus(firstProcessId));
        assertEquals("审批完成（拒绝）", description(firstProcessId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(firstInstanceId).count());
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertTrue(pendingOf(lisi()).isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'REJECT' AND operate_user_id = 3", firstProcessId));

        // 已有人同意后再拒绝：整条终结且保留先前决定。
        approval.startUp(alice(), form(templateId));
        Long secondProcessId = latestProcessId();
        approve(zhangsan());
        assertEquals(审批中, processStatus(secondProcessId));
        reject(lisi());
        assertEquals(已拒绝, processStatus(secondProcessId));
        assertTrue(pendingOf(lisi()).isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE' AND operate_user_id = 3", secondProcessId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'REJECT' AND operate_user_id = 4", secondProcessId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
    }

    @Test
    void countersignTransferRejectsSameNodeMembersAndAllowsIndependentTransfer() throws Exception {
        long templateId = publishVisual("会签转办", countersignDesign(821));
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        String instanceId = processInstanceId(processId);

        ProcessVo zhangRow = pendingOf(zhangsan()).get(0);
        BusinessException sameNode = assertThrows(BusinessException.class,
                () -> approval.transfer(zhangsan(), processId, transferVo(zhangRow.getTaskId(), 4L)));
        assertEquals(201, sameNode.getCode());
        assertEquals("不能转办给同节点其他会签人", sameNode.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'TRANSFER'", processId));

        // 转给节点外的独立用户：只改本人任务，其他会签人照常。
        approval.transfer(zhangsan(), processId, transferVo(zhangRow.getTaskId(), 5L));
        assertTrue(pendingOf(zhangsan()).isEmpty());
        assertEquals(1, pendingOf(eve()).size());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(2L, taskService.createTaskQuery().processInstanceId(instanceId).count());

        // 拒绝重复替代：另一名会签人不能再转给同一目标。
        ProcessVo lisiRow = pendingOf(lisi()).get(0);
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> approval.transfer(lisi(), processId, transferVo(lisiRow.getTaskId(), 5L)));
        assertEquals(201, duplicate.getCode());
        assertEquals("该用户在本节点已有待处理任务，不能重复转办", duplicate.getMessage());

        // 已通过的原会签人仍属于同节点会签人，不能被转办替代。
        approve(lisi());
        assertEquals(审批中, processStatus(processId));
        ProcessVo eveRow = pendingOf(eve()).get(0);
        BusinessException approvedMember = assertThrows(BusinessException.class,
                () -> approval.transfer(eve(), processId, transferVo(eveRow.getTaskId(), 4L)));
        assertEquals(201, approvedMember.getCode());
        assertEquals("不能转办给同节点其他会签人", approvedMember.getMessage());

        approve(eve());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void countersignTransferAndReassignRejectTargetWithPendingAddSignOnSameNode() throws Exception {
        long templateId = publishVisual("会签加签后替代限制", countersignDesign(821));
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        // zhangsan 对本人会签任务前加签给 eve：eve 在本节点已有 PENDING 加签待办，引擎任务仍归 zhangsan。
        ProcessVo zhangRow = pendingOf(zhangsan()).get(0);
        approval.addSign(zhangsan(), processId, addSignVo(zhangRow.getTaskId(), 1, List.of(5L)));
        assertEquals(1, pendingOf(eve()).size());

        // lisi 不能把本人会签任务转办给 eve（同节点已有待处理加签任务，重复替代拒绝）。
        ProcessVo lisiRow = pendingOf(lisi()).get(0);
        BusinessException transferBlocked = assertThrows(BusinessException.class,
                () -> approval.transfer(lisi(), processId, transferVo(lisiRow.getTaskId(), 5L)));
        assertEquals(201, transferBlocked.getCode());
        assertEquals("该用户在本节点已有待处理任务，不能重复转办", transferBlocked.getMessage());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'TRANSFER'", processId));

        // 受限改派同口径：停用 lisi 后可核实异常，改派给已有加签待办的 eve 同样被拒绝。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        ApprovalExceptionReassignRequest request = new ApprovalExceptionReassignRequest();
        request.setProcessId(processId);
        request.setTaskId(lisiRow.getTaskId());
        request.setTargetUserId(5L);
        request.setReason("账号停用改派");
        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setName("管理员");
        BusinessException reassignBlocked = assertThrows(BusinessException.class,
                () -> approvalWriter.reassignException(admin, request));
        assertEquals(201, reassignBlocked.getCode());
        assertEquals("该用户在本节点已有待处理任务，不能重复改派", reassignBlocked.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'REASSIGN'", processId));
    }

    @Test
    void countersignAllowsIndependentBeforeAndAfterAddSignOnOwnTask() throws Exception {
        long templateId = publishVisual("会签加签", countersignDesign(821));

        // 前加签：zhangsan 挂起等待 eve，lisi 独立处理；eve 通过后 zhangsan 恢复。
        approval.startUp(alice(), form(templateId));
        Long firstProcessId = latestProcessId();
        String firstInstanceId = processInstanceId(firstProcessId);
        ProcessVo zhangRow = pendingOf(zhangsan()).get(0);
        Approval.AddSignOutcome before = approval.addSign(zhangsan(), firstProcessId,
                addSignVo(zhangRow.getTaskId(), 1, List.of(5L)));
        assertEquals(1, before.batchNo());
        assertEquals(1, pendingOf(eve()).size());
        approve(lisi());
        assertEquals(审批中, processStatus(firstProcessId));
        BusinessException suspended = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan(), decision(zhangRow, 1)));
        assertEquals(403, suspended.getCode());
        approve(eve());
        assertEquals(1, pendingOf(zhangsan()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(firstProcessId));
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(firstInstanceId).count());

        // 后加签：原会签人通过先记账，其他会签人与加签人分别处理后节点才完成。
        approval.startUp(alice(), form(templateId));
        Long secondProcessId = latestProcessId();
        ProcessVo zhangRow2 = pendingOf(zhangsan()).get(0);
        Approval.AddSignOutcome after = approval.addSign(zhangsan(), secondProcessId,
                addSignVo(zhangRow2.getTaskId(), 2, List.of(5L)));
        assertEquals(1, after.batchNo());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE' AND operate_user_id = 3", secondProcessId));
        assertEquals(审批中, processStatus(secondProcessId));
        approve(lisi());
        assertEquals(审批中, processStatus(secondProcessId));
        approve(eve());
        assertEquals(审批通过, processStatus(secondProcessId));
        assertEquals(3L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE'", secondProcessId));
    }

    @Test
    void countersignWithNoApproverFailsExplicitlyAtStartAndMidwayRetrySucceedsAfterOrgFix()
            throws Exception {
        long startTemplate = publishVisual("会签发起无人", countersignDesign(825));
        BusinessException startFailure = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(startTemplate)));
        assertEquals(201, startFailure.getCode());
        assertEquals("第 1 步审批人无法解析（角色）", startFailure.getMessage());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process WHERE process_template_id = ?", startTemplate));

        long midwayTemplate = publishVisual("会签中途无人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":825},
                   "approvalMode":"COUNTERSIGN"}
                ]}
                """);
        approval.startUp(alice(), form(midwayTemplate));
        Long processId = latestProcessId();
        BusinessException midwayFailure = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals(201, midwayFailure.getCode());
        assertEquals("第 2 步审批人无法解析（角色）", midwayFailure.getMessage());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = ?", processId));
        assertEquals(1, pendingOf(zhangsan()).size(), "失败的处理回滚，原任务仍可重试");

        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (825, 3, 0)");
        approve(zhangsan());
        assertEquals(审批中, processStatus(processId));
        assertEquals(1, pendingOf(zhangsan()).size(), "会签节点名单按当前组织解析并创建任务");
        approve(zhangsan());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void orSignNodeBehaviorRemainsUnchanged() throws Exception {
        long templateId = publishVisual("或签保持", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"三人或签",
                   "approver":{"sourceType":"ROLE","targetId":823}}
                ]}
                """);
        JsonNode run = simulate(templateId, 2L, Map.of(), adminToken()).path("data");
        assertTrue(run.path("success").asBoolean(), run.toString());
        JsonNode step = run.path("steps").get(0);
        assertEquals("OR", step.path("approvalMode").asText());
        assertTrue(step.path("candidate").asBoolean());

        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        assertEquals(1, pendingOf(zhangsan()).size());
        assertEquals(1, pendingOf(lisi()).size());
        assertEquals(1, pendingOf(eve()).size());
        approve(zhangsan());
        assertEquals(审批通过, processStatus(processId));
        assertTrue(pendingOf(lisi()).isEmpty());
        assertTrue(pendingOf(eve()).isEmpty());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE'", processId));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String countersignDesign(long roleId) {
        return """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"全员会签",
                   "approver":{"sourceType":"ROLE","targetId":%d},
                   "approvalMode":"COUNTERSIGN"}
                ]}
                """.formatted(roleId);
    }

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

    private JsonNode simulate(long versionId, long applicantId,
                              Map<String, Object> testData, String token) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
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

    private List<ProcessVo> pendingOf(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user).getRecords();
    }

    private void approve(SysUser user) {
        List<ProcessVo> tasks = pendingOf(user);
        assertFalse(tasks.isEmpty(), user.getUsername() + " 应有待处理任务");
        approval.approve(user, decision(tasks.get(0), 1));
    }

    private void reject(SysUser user) {
        List<ProcessVo> tasks = pendingOf(user);
        assertFalse(tasks.isEmpty(), user.getUsername() + " 应有待处理任务");
        approval.approve(user, decision(tasks.get(0), -1));
    }

    private ApprovalVo decision(ProcessVo row, int status) {
        return decision(row.getId(), row.getTaskId(), status);
    }

    private ApprovalVo decision(Long processId, String taskId, int status) {
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(taskId);
        vo.setStatus(status);
        return vo;
    }

    private TransferVo transferVo(String taskId, Long targetUserId) {
        TransferVo vo = new TransferVo();
        vo.setTaskId(taskId);
        vo.setTargetUserId(targetUserId);
        return vo;
    }

    private AddSignVo addSignVo(String taskId, int signType, List<Long> assigneeIds) {
        AddSignVo vo = new AddSignVo();
        vo.setTaskId(taskId);
        vo.setSignType(signType);
        vo.setAssigneeIds(assigneeIds);
        return vo;
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private String description(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId);
    }

    private String processInstanceId(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
    }

    private Long latestProcessId() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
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
