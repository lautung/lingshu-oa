package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.PublishTestSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批异常清单与受限改派合同（#602，P4b）：
 * <ul>
 *   <li>异常清单按数据范围列出可核实异常与无人可审阻断，默认不返回正文与附件；</li>
 *   <li>仅停用账号/不存在人员等可核实异常允许改派未完成任务，正常人员沿用转办；</li>
 *   <li>必填原因并记录原处理人、新处理人、操作者与时间，不重置已完成决定；</li>
 *   <li>修复组织后可重试，阻断记录随成功流转清除。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ApprovalExceptionContractTest {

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
        jdbcTemplate.update("DELETE FROM oa_process_exception");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 610 AND 629");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id BETWEEN 610 AND 629");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 610 AND 629");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 610 AND 629");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'tgt-%'");
        jdbcTemplate.update("UPDATE sys_user SET name = '管理员' WHERE id = 1");
        jdbcTemplate.update("UPDATE sys_user SET name = '小艾' WHERE id = 2");
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

    @Test
    void exceptionListShowsDisabledHandlerWithoutBodyAndIndependentPermission() throws Exception {
        long templateId = publishVisual("异常清单停用处理人", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId, "{\"formData\":{\"secret\":\"正文机密内容\"}}"));
        Long processId = latestProcessId();

        // 正常处理人不是异常。
        JsonNode normal = listExceptions(adminToken());
        assertEquals(0, normal.path("data").path("total").asInt(), normal.toString());

        // 账号停用 → 可核实异常，列表展示原因且默认不带正文/附件。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 3");
        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals(processId.longValue(), row.path("processId").asLong());
        assertEquals("HANDLER_DISABLED", row.path("exceptionType").asText());
        assertEquals("张三", row.path("handlerName").asText());
        assertTrue(row.path("reason").asText().contains("停用"), row.toString());
        assertTrue(row.path("reassignable").asBoolean());
        assertFalse(listed.toString().contains("正文机密内容"), "异常清单不得返回审批正文");
        assertTrue(row.path("formValues").isMissingNode() || row.path("formValues").isNull());
        assertTrue(row.path("attachments").isMissingNode() || row.path("attachments").isNull());

        // 独立页面权限：仅有审批实例查询页权限的用户不能读取异常清单。
        grantBackoffice(EXCEPTION_ROLE_INSTANCE_ONLY, EXCEPTION_USER_INSTANCE_ONLY,
                "exc-instance-only", "/system/processMgr/process", null);
        String instanceOnlyToken = authTokens.token(EXCEPTION_USER_INSTANCE_ONLY, "exc-instance-only");
        mockMvc.perform(get("/admin/process/exception/1/10").header("token", instanceOnlyToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    void blockedNodeIsListedAndClearedAfterFixAndRetry() throws Exception {
        long templateId = publishVisual("异常清单阻断重试", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":4},
                   "backupApprover":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        // 二审主审批人与备用审批人均停用 → 中途处理阻断并定位第二步。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id IN (4, 5)");
        BusinessException blocked = assertThrows(BusinessException.class, () -> approve(zhangsan()));
        assertEquals("第 2 步审批人无法解析（备用审批人：指定人员）", blocked.getMessage());
        assertEquals(审批中, processStatus(processId));

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals(processId.longValue(), row.path("processId").asLong());
        assertEquals("NO_APPROVER_BLOCKED", row.path("exceptionType").asText());
        assertEquals("MIDWAY", row.path("phase").asText());
        assertEquals("node_2", row.path("nodeId").asText());
        assertTrue(row.path("reason").asText().contains("备用审批人"), row.toString());
        assertTrue(row.path("reason").asText().contains("指定人员不存在或已停用"), row.toString());
        assertFalse(row.path("reassignable").asBoolean());

        // 修复备用审批人后由原处理人重试：成功进入二审，异常记录清除。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 5");
        approve(zhangsan());
        assertEquals(1, pendingOf(eve()).size());
        JsonNode after = listExceptions(adminToken());
        assertEquals(0, after.path("data").path("total").asInt(), after.toString());
    }

    @Test
    void startPhaseBlockIsListedAndClearedAfterRetry() throws Exception {
        long templateId = publishVisual("异常清单发起阻断", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":4},
                   "backupApprover":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id IN (4, 5)");
        BusinessException blocked = assertThrows(BusinessException.class,
                () -> approval.startUp(alice(), form(templateId)));
        assertEquals("第 1 步审批人无法解析（备用审批人：指定人员）", blocked.getMessage());
        assertEquals(0L, processCountForTemplate(templateId));

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertTrue(row.path("processId").isMissingNode() || row.path("processId").isNull());
        assertEquals("NO_APPROVER_BLOCKED", row.path("exceptionType").asText());
        assertEquals("START", row.path("phase").asText());
        assertEquals("node_1", row.path("nodeId").asText());
        assertTrue(row.path("reason").asText().contains("备用审批人"), row.toString());

        // 修复备用审批人后申请人重试发起：成功并清除发起阻断记录。
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id = 5");
        approval.startUp(alice(), form(templateId));
        assertEquals(1, pendingOf(eve()).size());
        JsonNode after = listExceptions(adminToken());
        assertEquals(0, after.path("data").path("total").asInt(), after.toString());
    }

    @Test
    void disabledHandlerReassignRequiresReasonRecordsTrailAndPreservesDecisions() throws Exception {
        long templateId = publishVisual("异常改派留痕", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"一审",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"二审",
                   "approver":{"sourceType":"USER","targetId":4}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        approve(zhangsan());
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals("HANDLER_DISABLED", row.path("exceptionType").asText());
        assertEquals("李四", row.path("handlerName").asText());
        String taskId = row.path("taskId").asText();

        // 改派目标候选与写路径同口径：排除申请人(2)、操作者 admin(1) 与可核实异常原处理人(4)。
        JsonNode targets = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/targets/" + processId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString());
        List<Long> targetIds = new ArrayList<>();
        for (JsonNode target : targets.path("data")) {
            targetIds.add(target.path("id").asLong());
        }
        assertFalse(targetIds.contains(1L), targets.toString());
        assertFalse(targetIds.contains(2L), targets.toString());
        assertFalse(targetIds.contains(4L), targets.toString());
        assertTrue(targetIds.contains(5L), targets.toString());

        // 原因必填。
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, taskId, 5L, "   ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("改派原因不能为空"));

        // 正常改派：新处理人接管任务，旧处理人不再待处理。
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, taskId, 5L, "账号停用，改派小叶")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, pendingOf(eve()).size());
        assertTrue(pendingOf(lisi()).isEmpty());

        // 留痕：原处理人/新处理人/操作者/时间/原因，且既有通过决定保留。
        Map<String, Object> record = jdbcTemplate.queryForMap(
                "SELECT previous_user_id, previous_user_name, target_user_id, target_user_name, "
                        + "operate_user_id, operate_user, reason, description, create_time "
                        + "FROM oa_process_record WHERE process_id = ? AND action_type = 'REASSIGN' "
                        + "ORDER BY id DESC LIMIT 1", processId);
        assertEquals(4L, ((Number) record.get("previous_user_id")).longValue());
        assertEquals("李四", record.get("previous_user_name"));
        assertEquals(5L, ((Number) record.get("target_user_id")).longValue());
        assertEquals("小叶", record.get("target_user_name"));
        assertEquals(1L, ((Number) record.get("operate_user_id")).longValue());
        assertEquals("管理员", record.get("operate_user"));
        assertEquals("账号停用，改派小叶", record.get("reason"));
        assertNotNull(record.get("create_time"));
        assertTrue(String.valueOf(record.get("description")).contains("李四"));
        assertTrue(String.valueOf(record.get("description")).contains("小叶"));
        assertTrue(String.valueOf(record.get("description")).contains("账号停用，改派小叶"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record "
                + "WHERE process_id = ? AND action_type = 'APPROVE'", processId));
        assertEquals(审批中, processStatus(processId));

        // 改派后异常消失，留痕可查。
        JsonNode after = listExceptions(adminToken());
        assertEquals(0, after.path("data").path("total").asInt(), after.toString());
        JsonNode trail = listReassignments(adminToken());
        assertEquals(1, trail.path("data").path("total").asInt(), trail.toString());
        JsonNode trailRow = trail.path("data").path("records").get(0);
        assertEquals(processId.longValue(), trailRow.path("processId").asLong());
        assertEquals("李四", trailRow.path("previousUserName").asText());
        assertEquals("小叶", trailRow.path("targetUserName").asText());
        assertEquals("管理员", trailRow.path("operateUser").asText());
        assertEquals("账号停用，改派小叶", trailRow.path("reason").asText());
        assertTrue(trailRow.path("createTime").asText().length() > 0);

        approve(eve());
        assertEquals(审批通过, processStatus(processId));
    }

    @Test
    void reassignTargetsExcludeBeforeLimitAndSupportKeywordRemoteSearch() throws Exception {
        long templateId = publishVisual("改派目标远程搜索", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();

        // 让被排除的申请人/操作者排在最前：旧实现先 LIMIT 500 再内存排除会少返回 1 行。
        jdbcTemplate.update("UPDATE sys_user SET name = 'a000-actor' WHERE id = 1");
        jdbcTemplate.update("UPDATE sys_user SET name = 'a000-applicant' WHERE id = 2");
        List<Object[]> users = new ArrayList<>();
        for (int i = 1; i <= 500; i++) {
            users.add(new Object[]{700L + i, String.format("tgt-%03d", i), String.format("a%03d", i)});
        }
        jdbcTemplate.batchUpdate("INSERT INTO sys_user (id, username, name, status, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0)", users);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, name, status, is_deleted) "
                + "VALUES (1301, 'tgt-remote', 'zzzzremote', 1, 0)");

        JsonNode all = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/targets/" + processId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(500, all.size(), "先排除申请人/操作者再 LIMIT，应返回满 500 个合法候选");
        for (JsonNode target : all) {
            assertFalse(target.path("id").asLong() == 1L, all.toString());
            assertFalse(target.path("id").asLong() == 2L, all.toString());
        }

        // keyword 远程搜索：姓名/用户名不区分大小写子串，能命中排序在 500 名之后的用户。
        JsonNode byName = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/targets/" + processId)
                                .param("keyword", "ZZZZREMOTE")
                                .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, byName.size(), byName.toString());
        assertEquals(1301L, byName.get(0).path("id").asLong());
        JsonNode byUsername = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/targets/" + processId)
                                .param("keyword", "TGT-REMOTE")
                                .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, byUsername.size(), byUsername.toString());
        assertEquals(1301L, byUsername.get(0).path("id").asLong());
    }

    @Test
    void normalHandlerCannotBeReassignedAndUsesTransferInstead() throws Exception {
        long templateId = publishVisual("正常处理人禁止改派", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        ProcessVo task = pendingOf(zhangsan()).get(0);
        assertEquals(0, listExceptions(adminToken()).path("data").path("total").asInt());

        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, task.getTaskId(), 5L, "想换人")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("当前处理人账号正常，请使用转办"));
        assertEquals(1, pendingOf(zhangsan()).size());
        assertTrue(pendingOf(eve()).isEmpty());

        // 正常人员沿用既有转办。
        TransferVo transferVo = new TransferVo();
        transferVo.setTaskId(task.getTaskId());
        transferVo.setTargetUserId(5L);
        approval.transfer(zhangsan(), processId, transferVo);
        assertEquals(1, pendingOf(eve()).size());
        assertEquals(审批中, processStatus(processId));
    }

    @Test
    void missingHandlerIsReassignableAndTargetMustBeEnabled() throws Exception {
        long templateId = publishVisual("人员不存在改派", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        jdbcTemplate.update("UPDATE sys_user SET is_deleted = 1 WHERE id = 3");

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals("HANDLER_MISSING", row.path("exceptionType").asText());
        assertEquals("处理人不存在", row.path("reason").asText());
        assertEquals("zhangsan", row.path("handlerUsername").asText());
        String taskId = row.path("taskId").asText();

        // 目标停用 / 申请人 / 操作人本人均拒绝。
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");
        expectReassignCode(processId, taskId, 4L, "账号停用目标", 201, "改派目标不存在或已停用");
        expectReassignCode(processId, taskId, 2L, "申请人目标", 201, "不能改派给申请人");
        expectReassignCode(processId, taskId, 1L, "本人目标", 201, "不能改派给自己");

        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, taskId, 5L, "原处理人已删除")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, pendingOf(eve()).size());
    }

    @Test
    void reassignRequiresIndependentButtonAndDataScope() throws Exception {
        long templateA = publishVisual("范围外申请人审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        long templateB = publishVisual("范围内申请人审批", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":5}}
                ]}
                """);
        approval.startUp(alice(), form(templateA));
        Long processA = latestProcessId();
        approval.startUp(lisi(), form(templateB));
        Long processB = latestProcessId();
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id IN (3, 5)");

        JsonNode all = listExceptions(adminToken());
        assertEquals(2, all.path("data").path("total").asInt(), all.toString());
        String taskA = taskIdOf(all, processA);
        String taskB = taskIdOf(all, processB);

        // 本部门（801）范围的管理员只看到申请人 lisi（801）的审批 B。
        grantScopedBackoffice(EXCEPTION_ROLE_SCOPED, EXCEPTION_USER_SCOPED, "exc-scoped",
                801L, 3, "/system/processMgr/exception", "process:exception:reassign");
        String scopedToken = authTokens.token(EXCEPTION_USER_SCOPED, "exc-scoped");
        JsonNode scopedList = listExceptions(scopedToken);
        assertEquals(1, scopedList.path("data").path("total").asInt(), scopedList.toString());
        assertEquals(processB.longValue(),
                scopedList.path("data").path("records").get(0).path("processId").asLong());

        // 范围外审批改派被拒绝，任务保持原状。
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", scopedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processA, taskA, 4L, "越权改派")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("无权处理该审批异常"));
        assertEquals(1, pendingOf(zhangsan()).size());

        // 范围内审批可改派（目标是启用用户，非申请人/操作人/原处理人）。
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", scopedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processB, taskB, 2L, "账号停用改派")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, pendingOf(alice()).size());

        // 改派留痕按操作者数据范围 SQL 侧过滤与分页：范围内管理员看到本次改派记录。
        JsonNode scopedTrail = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/reassignments/1/10").header("token", scopedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, scopedTrail.path("total").asInt(), scopedTrail.toString());
        assertEquals(processB.longValue(),
                scopedTrail.path("records").get(0).path("processId").asLong());

        // 仅有页面权限没有改派按钮点：列表可读，改派被门禁拒绝。
        grantScopedBackoffice(EXCEPTION_ROLE_PAGE_ONLY, EXCEPTION_USER_PAGE_ONLY, "exc-page-only",
                801L, 1, "/system/processMgr/exception", null);
        String pageOnlyToken = authTokens.token(EXCEPTION_USER_PAGE_ONLY, "exc-page-only");
        mockMvc.perform(get("/admin/process/exception/1/10").header("token", pageOnlyToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", pageOnlyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processA, taskA, 4L, "无按钮权限")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 目标候选按数据范围与权限返回，排除申请人与操作者。
        mockMvc.perform(get("/admin/process/exception/targets/" + processB)
                        .header("token", scopedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void disabledAddSignHandlerCanBeReassignedWithoutResettingOriginalTask() throws Exception {
        long templateId = publishVisual("加签处理人停用改派", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        ProcessVo task = pendingOf(zhangsan()).get(0);
        AddSignVo addSign = new AddSignVo();
        addSign.setTaskId(task.getTaskId());
        addSign.setSignType(1);
        addSign.setAssigneeIds(List.of(5L));
        approval.addSign(zhangsan(), processId, addSign);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 5");

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals("ADD_SIGN", row.path("taskKind").asText());
        assertEquals("HANDLER_DISABLED", row.path("exceptionType").asText());
        assertEquals("小叶", row.path("handlerName").asText());
        String signTaskId = row.path("taskId").asText();

        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, signTaskId, 4L, "加签人账号停用")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertTrue(pendingOf(eve()).isEmpty());
        assertEquals(1, pendingOf(lisi()).size());

        Map<String, Object> record = jdbcTemplate.queryForMap(
                "SELECT previous_user_id, previous_user_name, target_user_id, target_user_name, reason "
                        + "FROM oa_process_record WHERE process_id = ? AND action_type = 'REASSIGN' "
                        + "ORDER BY id DESC LIMIT 1", processId);
        assertEquals(5L, ((Number) record.get("previous_user_id")).longValue());
        assertEquals("小叶", record.get("previous_user_name"));
        assertEquals(4L, ((Number) record.get("target_user_id")).longValue());
        assertEquals("李四", record.get("target_user_name"));
        assertEquals("加签人账号停用", record.get("reason"));

        // 加签人改派后通过：前加签回到原处理人，原任务与决定未被重置。
        ApprovalVo signDecision = new ApprovalVo();
        signDecision.setProcessId(processId);
        signDecision.setTaskId(signTaskId);
        signDecision.setStatus(1);
        approval.approve(lisi(), signDecision);
        assertEquals(1, pendingOf(zhangsan()).size());
        assertEquals(审批中, processStatus(processId));
    }

    @Test
    void reassignRejectsTargetAlreadyPendingAddSignerOnSameEngineTask() throws Exception {
        long templateId = publishVisual("加签改派同批次冲突", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, name, status, is_deleted) "
                + "VALUES (640, 'tgt-640', '备选', 1, 0)");
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        ProcessVo task = pendingOf(zhangsan()).get(0);
        AddSignVo addSign = new AddSignVo();
        addSign.setTaskId(task.getTaskId());
        addSign.setSignType(1);
        addSign.setAssigneeIds(List.of(4L, 5L));
        approval.addSign(zhangsan(), processId, addSign);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 4");

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals("ADD_SIGN", row.path("taskKind").asText());
        String signTaskId = row.path("taskId").asText();

        // 目标 5 已是同一批次未决加签人：拒绝改派且候选列表同步排除。
        expectReassignCode(processId, signTaskId, 5L, "同批次已有待处理加签人", 201,
                "该用户在本节点已有待处理任务，不能重复改派");
        JsonNode targets = objectMapper.readTree(mockMvc.perform(
                        get("/admin/process/exception/targets/" + processId).header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString()).path("data");
        for (JsonNode target : targets) {
            assertFalse(target.path("id").asLong() == 5L, targets.toString());
        }
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'PENDING' AND assignee_id = 4"),
                "拒绝后原停用加签人保持原样");
        assertEquals(1, pendingOf(eve()).size());

        // 改派给未参与本批次的启用用户仍允许。
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, signTaskId, 640L, "改派给未参与加签人")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, pendingOf(user(640L, "tgt-640", "备选")).size());
        assertTrue(pendingOf(lisi()).isEmpty());
        assertEquals(1, pendingOf(eve()).size());
    }

    @Test
    void reassignEngineTaskRejectsTargetPendingAddSignerEvenWithoutCountersignRoster() throws Exception {
        long templateId = publishVisual("引擎改派加签冲突", """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3}}
                ]}
                """);
        approval.startUp(alice(), form(templateId));
        Long processId = latestProcessId();
        ProcessVo task = pendingOf(zhangsan()).get(0);
        AddSignVo addSign = new AddSignVo();
        addSign.setTaskId(task.getTaskId());
        addSign.setSignType(1);
        addSign.setAssigneeIds(List.of(5L));
        approval.addSign(zhangsan(), processId, addSign);
        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = 3");

        JsonNode listed = listExceptions(adminToken());
        assertEquals(1, listed.path("data").path("total").asInt(), listed.toString());
        JsonNode row = listed.path("data").path("records").get(0);
        assertEquals("ENGINE", row.path("taskKind").asText());

        expectReassignCode(processId, row.path("taskId").asText(), 5L, "目标是挂起加签人", 201,
                "该用户在本节点已有待处理任务，不能重复改派");
        assertEquals(1, pendingOf(eve()).size(), "挂起中的加签任务保持原处理人");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static final long EXCEPTION_ROLE_INSTANCE_ONLY = 610L;
    private static final long EXCEPTION_USER_INSTANCE_ONLY = 611L;
    private static final long EXCEPTION_ROLE_SCOPED = 620L;
    private static final long EXCEPTION_USER_SCOPED = 621L;
    private static final long EXCEPTION_ROLE_PAGE_ONLY = 622L;
    private static final long EXCEPTION_USER_PAGE_ONLY = 623L;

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

    private JsonNode listReassignments(String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/exception/reassignments/1/10")
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private String reassignBody(long processId, String taskId, long targetUserId, String reason) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processId", processId);
        body.put("taskId", taskId);
        body.put("targetUserId", targetUserId);
        body.put("reason", reason);
        return objectMapper.writeValueAsString(body);
    }

    private void expectReassignCode(long processId, String taskId, long targetUserId,
                                    String reason, int code, String message) throws Exception {
        mockMvc.perform(post("/admin/process/exception/reassign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reassignBody(processId, taskId, targetUserId, reason)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message));
    }

    private static String taskIdOf(JsonNode listed, long processId) {
        for (JsonNode row : listed.path("data").path("records")) {
            if (row.path("processId").asLong() == processId) {
                return row.path("taskId").asText();
            }
        }
        throw new AssertionError("异常清单缺少审批 " + processId + ": " + listed);
    }

    private JsonNode listExceptions(String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/exception/1/10").header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private void grantBackoffice(long roleId, long userId, String username,
                                 String pagePath, String permission) {
        grantScopedBackoffice(roleId, userId, username, 801L, 1, pagePath, permission);
    }

    private void grantScopedBackoffice(long roleId, long userId, String username, long deptId,
                                       int dataScope, String pagePath, String permission) {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", roleId);
        jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", userId);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, is_deleted) "
                + "VALUES (?, ?, '', ?, 1, ?, 0)", userId, username, username, deptId);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", roleId, username, username.replace('-', '_'), dataScope);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                roleId, userId);
        grantMenu(roleId, pagePath);
        if (permission != null) {
            grantMenu(roleId, permission);
        }
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private void grantMenu(long roleId, String pagePathOrPerm) {
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE (path = ? OR perms = ?) AND is_deleted = 0 ORDER BY id LIMIT 1",
                Integer.class, pagePathOrPerm, pagePathOrPerm);
        assertTrue(menuId != null, "缺少菜单/按钮种子: " + pagePathOrPerm);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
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

    private ProcessFormVo form(long templateId) {
        return form(templateId, "{\"formData\":{}}");
    }

    private ProcessFormVo form(long templateId, String formValues) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues(formValues);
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
