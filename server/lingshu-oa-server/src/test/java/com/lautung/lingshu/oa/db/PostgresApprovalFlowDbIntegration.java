package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.process.mapper.OaProcessAddSignTaskMapper;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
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
 * 真实 PostgreSQL 上的审批流程 HTTP 合同（#639 T03）：发起、通过、拒绝、撤回、前/后加签、
 * 加签拒绝、转办、抄送与查询过滤；校验业务表/引擎实例状态与账本结果，不绑定内部调用顺序。
 */
@PostgresDbIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresApprovalFlowDbIntegration {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_approval_flow_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private OaProcessRecordRepository processRecordRepository;

    @Autowired
    private OaProcessAddSignTaskMapper addSignTaskMapper;

    private String adminToken;
    private String aliceToken;
    private String zhangsanToken;
    private String lisiToken;
    private String eveToken;
    private String ccToken;
    private String outsiderToken;
    private long aliceId;
    private long zhangsanId;
    private long lisiId;
    private long eveId;
    private long ccId;
    private long templateId;

    @BeforeAll
    void setUpFixtures() throws Exception {
        adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        aliceId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgflow_alice", "小艾");
        zhangsanId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "zhangsan", "张三");
        lisiId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "lisi", "李四");
        eveId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgflow_eve", "小叶");
        ccId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgflow_cc", "抄送阅读人");
        PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgflow_out", "局外人");
        templateId = PostgresProcessFixtures.ensurePublishedTwoStepTemplate(
                mockMvc, jdbcTemplate, adminToken);
        aliceToken = PostgresProcessFixtures.login(
                mockMvc, "pgflow_alice", PostgresProcessFixtures.PLAIN_PASSWORD);
        zhangsanToken = PostgresProcessFixtures.login(
                mockMvc, "zhangsan", PostgresProcessFixtures.PLAIN_PASSWORD);
        lisiToken = PostgresProcessFixtures.login(
                mockMvc, "lisi", PostgresProcessFixtures.PLAIN_PASSWORD);
        eveToken = PostgresProcessFixtures.login(
                mockMvc, "pgflow_eve", PostgresProcessFixtures.PLAIN_PASSWORD);
        ccToken = PostgresProcessFixtures.login(
                mockMvc, "pgflow_cc", PostgresProcessFixtures.PLAIN_PASSWORD);
        outsiderToken = PostgresProcessFixtures.login(
                mockMvc, "pgflow_out", PostgresProcessFixtures.PLAIN_PASSWORD);
    }

    @BeforeEach
    void cleanState() {
        PostgresProcessFixtures.clearApprovalState(jdbcTemplate, runtimeService, historyService);
    }

    @Test
    void startApproveCompleteProjectsStartedPendingProcessedAndCarbonCopy() throws Exception {
        startUp(aliceToken, "flow-full-1", ccId);
        long processId = processIdByKey("flow-full-1");
        String instanceId = processInstanceId(processId);
        assertNotNull(instanceId);

        Map<String, Object> started = rows("/admin/process/findStarted/1/10", aliceToken).get(0);
        assertEquals(processId, ((Number) started.get("id")).longValue());
        assertEquals(1, ((Number) started.get("status")).intValue());
        assertEquals("等待张三审批", started.get("description"));
        assertTrue(String.valueOf(started.get("title")).contains("PG两步审批"));

        List<Map<String, Object>> zhangsanPending = rows("/admin/process/findPending/1/10", zhangsanToken);
        assertEquals(1, zhangsanPending.size());
        assertEquals(processId, ((Number) zhangsanPending.get(0).get("id")).longValue());
        assertEquals("APPROVE", zhangsanPending.get(0).get("actionKind"));
        String firstTaskId = String.valueOf(zhangsanPending.get(0).get("taskId"));
        assertFalse(firstTaskId.isBlank());
        assertTrue(rows("/admin/process/findPending/1/10", lisiToken).isEmpty());

        Map<String, Object> zhangsanShow = show(processId, zhangsanToken);
        assertEquals(Boolean.TRUE, zhangsanShow.get("isApprove"));
        assertEquals(1, recordRows(processId).size());
        assertEquals("INITIATE", recordRows(processId).get(0).get("action_type"));
        assertEquals(Boolean.FALSE, show(processId, aliceToken).get("isApprove"));
        mockMvc.perform(get("/admin/process/show/" + processId).header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 抄送：我的抄送可见、可读详情但不能动作；待处理不出现。
        List<Map<String, Object>> carbonCopied = rows("/admin/process/findCarbonCopied/1/10", ccToken);
        assertEquals(1, carbonCopied.size());
        assertEquals(processId, ((Number) carbonCopied.get(0).get("id")).longValue());
        assertEquals(Boolean.FALSE, show(processId, ccToken).get("isApprove"));
        assertTrue(rows("/admin/process/findPending/1/10", ccToken).isEmpty());
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", ccToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, firstTaskId, 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 非当前处理人处理被拒绝，账本无新增。
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, firstTaskId, 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        assertEquals(1, recordRows(processId).size());

        // 一审通过：进入二审；重复提交同一任务被拒绝且不追加记录。
        approve(zhangsanToken, processId, firstTaskId, 1);
        assertEquals(processId, ((Number) rows("/admin/process/findProcessed/1/10", zhangsanToken)
                .get(0).get("id")).longValue());
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        assertEquals("等待李四审批", rows("/admin/process/findStarted/1/10", aliceToken)
                .get(0).get("description"));
        List<Map<String, Object>> lisiPending = rows("/admin/process/findPending/1/10", lisiToken);
        assertEquals(1, lisiPending.size());
        String secondTaskId = String.valueOf(lisiPending.get(0).get("taskId"));
        assertEquals(2, recordRows(processId).size());

        mockMvc.perform(post("/admin/process/approve")
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, firstTaskId, 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        assertEquals(2, recordRows(processId).size());

        approve(lisiToken, processId, secondTaskId, 1);

        assertEquals(2, processStatus(processId));
        assertEquals(processId, ((Number) rows("/admin/process/findProcessed/1/10", lisiToken)
                .get(0).get("id")).longValue());
        assertTrue(rows("/admin/process/findPending/1/10", lisiToken).isEmpty());
        List<Map<String, Object>> records = recordRows(processId);
        assertEquals(List.of("INITIATE", "APPROVE", "APPROVE"),
                records.stream().map(row -> String.valueOf(row.get("action_type"))).toList());
        assertEquals(List.of("发起申请", "已通过", "已通过"),
                records.stream().map(row -> String.valueOf(row.get("description"))).toList());
        Map<String, Object> aliceShow = show(processId, aliceToken);
        assertEquals(2, ((Number) ((Map<?, ?>) aliceShow.get("process")).get("status")).intValue());
        assertEquals(3, ((List<?>) aliceShow.get("processRecordList")).size());

        assertEquals(0L, runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceId).count());
        assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertNotNull(historic.getEndTime());
        assertEquals("completed", historic.getState());
        assertEquals(2L, historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(instanceId).finished().count());
    }

    @Test
    void rejectTerminatesApprovalOnceWithHistoryAndLedger() throws Exception {
        startUp(aliceToken, "flow-reject-1", null);
        long processId = processIdByKey("flow-reject-1");
        String instanceId = processInstanceId(processId);
        String taskId = pendingTaskId(zhangsanToken, processId);

        approve(zhangsanToken, processId, taskId, -1);

        assertEquals(-1, processStatus(processId));
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        assertTrue(rows("/admin/process/findPending/1/10", lisiToken).isEmpty());
        List<Map<String, Object>> records = recordRows(processId);
        assertEquals(List.of("INITIATE", "REJECT"),
                records.stream().map(row -> String.valueOf(row.get("action_type"))).toList());
        assertEquals(-1, ((Number) records.get(1).get("status")).intValue());
        assertEquals("已拒绝", records.get(1).get("description"));
        assertEquals(processId, ((Number) rows("/admin/process/findProcessed/1/10", zhangsanToken).get(0)
                .get("id")).longValue());
        Map<String, Object> aliceShow = show(processId, aliceToken);
        assertEquals(-1, ((Number) ((Map<?, ?>) aliceShow.get("process")).get("status")).intValue());
        assertEquals("审批完成（拒绝）", ((Map<?, ?>) aliceShow.get("process")).get("description"));

        assertEquals(0L, runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceId).count());
        assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertEquals("completed", historic.getState());
        assertNotNull(historic.getEndTime());

        // 终态后重复处理同一任务被 403 拒绝，账本与状态不变。
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, taskId, -1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        assertEquals(-1, processStatus(processId));
        assertEquals(2, recordRows(processId).size());
    }

    @Test
    void withdrawByApplicantCancelsInstanceAndIsNotRepeatable() throws Exception {
        startUp(aliceToken, "flow-withdraw-1", null);
        long processId = processIdByKey("flow-withdraw-1");
        String instanceId = processInstanceId(processId);

        mockMvc.perform(post("/admin/process/withdraw/" + processId).header("token", zhangsanToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有申请人可以撤回审批"));

        mockMvc.perform(post("/admin/process/withdraw/" + processId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(-2, processStatus(processId));
        assertEquals("审批已撤回", rows("/admin/process/findStarted/1/10", aliceToken)
                .get(0).get("description"));
        List<Map<String, Object>> records = recordRows(processId);
        assertEquals(List.of("INITIATE", "WITHDRAW"),
                records.stream().map(row -> String.valueOf(row.get("action_type"))).toList());
        assertEquals(-2, ((Number) records.get(1).get("status")).intValue());
        assertEquals("已撤回", records.get(1).get("description"));
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());

        assertEquals(0L, runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceId).count());
        assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertEquals("cancelled", historic.getState());
        assertEquals("申请人撤回", historic.getDeleteReason());
        assertNotNull(historic.getEndTime());

        // 重复撤回命名拒绝且零新增；不存在审批同样 201。
        mockMvc.perform(post("/admin/process/withdraw/" + processId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有审批中的审批可以撤回"));
        mockMvc.perform(post("/admin/process/withdraw/99999999").header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批不存在"));
        assertEquals(-2, processStatus(processId));
        assertEquals(2, recordRows(processId).size());
    }

    @Test
    void beforeAddSignFreezesHandlerUntilAllSignersApprove() throws Exception {
        startUp(aliceToken, "flow-before-1", null);
        long processId = processIdByKey("flow-before-1");
        String engineTaskId = pendingTaskId(zhangsanToken, processId);

        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addSignPayload(engineTaskId, 1, List.of(lisiId, eveId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        List<Map<String, Object>> signTasks = jdbcTemplate.queryForList(
                "SELECT * FROM oa_process_add_sign_task WHERE process_id = ? ORDER BY id", processId);
        assertEquals(2, signTasks.size());
        assertEquals("BEFORE", signTasks.get(0).get("sign_type"));
        assertEquals(1, ((Number) signTasks.get(0).get("batch_no")).intValue());
        assertEquals("PENDING", signTasks.get(0).get("status"));
        assertEquals("等待李四,小叶加签", processDescription(processId));
        assertEquals("ADD_SIGN", recordRows(processId).get(1).get("action_type"));
        assertEquals("李四、小叶", recordRows(processId).get(1).get("target_user_name"));
        assertEquals(2, recordRows(processId).size());

        // 原处理人挂起：仍在待处理但不可动作；再发起加签被命名拒绝。
        List<Map<String, Object>> zhangsanPending = rows("/admin/process/findPending/1/10", zhangsanToken);
        assertEquals(1, zhangsanPending.size());
        assertEquals(Boolean.TRUE, zhangsanPending.get(0).get("suspended"));
        assertEquals(engineTaskId, zhangsanPending.get(0).get("taskId"));
        assertEquals(Boolean.FALSE, show(processId, zhangsanToken).get("isApprove"));
        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addSignPayload(engineTaskId, 2, List.of(lisiId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加签处理中，暂不能加签"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'ADD_SIGN'"));

        // 加签人行：taskId 为 sign: 前缀，可正常通过；未全部通过前原处理人仍挂起。
        String lisiSignTaskId = pendingTaskId(lisiToken, processId);
        assertTrue(lisiSignTaskId.startsWith("sign:"));
        assertEquals("ADD_SIGN", rows("/admin/process/findPending/1/10", lisiToken).get(0).get("actionKind"));
        approve(lisiToken, processId, lisiSignTaskId, 1);
        assertEquals(Boolean.TRUE, rows("/admin/process/findPending/1/10", zhangsanToken).get(0).get("suspended"));
        assertEquals(processId, ((Number) rows("/admin/process/findProcessed/1/10", lisiToken).get(0)
                .get("id")).longValue());

        // 全部加签人通过：解挂回原处理人，等待文案复原。
        String eveSignTaskId = pendingTaskId(eveToken, processId);
        approve(eveToken, processId, eveSignTaskId, 1);
        List<Map<String, Object>> restored = rows("/admin/process/findPending/1/10", zhangsanToken);
        assertEquals(1, restored.size());
        assertFalse(Boolean.TRUE.equals(restored.get(0).get("suspended")));
        assertEquals("等待张三审批", processDescription(processId));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'APPROVED'"));

        // 原处理人通过进二审，二审通过整条完成。
        approve(zhangsanToken, processId, engineTaskId, 1);
        assertEquals("等待李四审批", processDescription(processId));
        approve(lisiToken, processId, pendingTaskId(lisiToken, processId), 1);
        assertEquals(2, processStatus(processId));
        assertEquals(List.of("INITIATE", "ADD_SIGN", "APPROVE", "APPROVE", "APPROVE", "APPROVE"),
                recordRows(processId).stream().map(row -> String.valueOf(row.get("action_type"))).toList());
    }

    @Test
    void afterAddSignRecordsOriginalApprovalAndAdvancesOnlyAfterBatchSettles() throws Exception {
        startUp(aliceToken, "flow-after-1", null);
        long processId = processIdByKey("flow-after-1");
        String engineTaskId = pendingTaskId(zhangsanToken, processId);

        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addSignPayload(engineTaskId, 2, List.of(lisiId, eveId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        List<Map<String, Object>> records = recordRows(processId);
        assertEquals(List.of("INITIATE", "APPROVE", "ADD_SIGN"),
                records.stream().map(row -> String.valueOf(row.get("action_type"))).toList());
        assertEquals(zhangsanId, ((Number) records.get(1).get("operate_user_id")).longValue());
        assertEquals(processId, ((Number) rows("/admin/process/findProcessed/1/10", zhangsanToken).get(0)
                .get("id")).longValue());
        assertEquals(1, processStatus(processId));
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        assertEquals("等待李四,小叶加签", processDescription(processId));
        assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '"
                + processInstanceId(processId) + "'"), "后加签原处理人已记账但引擎任务未完成");

        approve(lisiToken, processId, pendingTaskId(lisiToken, processId), 1);
        assertEquals(1, processStatus(processId));
        assertEquals("等待李四,小叶加签", processDescription(processId));

        approve(eveToken, processId, pendingTaskId(eveToken, processId), 1);
        assertEquals("等待李四审批", processDescription(processId));
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        List<Map<String, Object>> lisiPending = rows("/admin/process/findPending/1/10", lisiToken);
        assertEquals(1, lisiPending.size());
        String secondStepTaskId = String.valueOf(lisiPending.get(0).get("taskId"));
        assertFalse(secondStepTaskId.startsWith("sign:"));

        approve(lisiToken, processId, secondStepTaskId, 1);
        assertEquals(2, processStatus(processId));
        assertEquals(List.of("INITIATE", "APPROVE", "ADD_SIGN", "APPROVE", "APPROVE", "APPROVE"),
                recordRows(processId).stream().map(row -> String.valueOf(row.get("action_type"))).toList());
    }

    @Test
    void signerRejectRejectsWholeApprovalAndDestroysOtherPendingSignTasks() throws Exception {
        startUp(aliceToken, "flow-sign-reject-1", null);
        long processId = processIdByKey("flow-sign-reject-1");
        String instanceId = processInstanceId(processId);
        String engineTaskId = pendingTaskId(zhangsanToken, processId);

        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addSignPayload(engineTaskId, 1, List.of(lisiId, eveId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        approve(lisiToken, processId, pendingTaskId(lisiToken, processId), -1);

        assertEquals(-1, processStatus(processId));
        assertEquals("审批完成（拒绝）", processDescription(processId));
        assertTrue(rows("/admin/process/findPending/1/10", lisiToken).isEmpty());
        assertTrue(rows("/admin/process/findPending/1/10", eveToken).isEmpty());
        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        Map<String, Object> lisiTask = jdbcTemplate.queryForMap(
                "SELECT status FROM oa_process_add_sign_task WHERE process_id = ? AND assignee_id = ?",
                processId, lisiId);
        Map<String, Object> eveTask = jdbcTemplate.queryForMap(
                "SELECT status, cancel_reason FROM oa_process_add_sign_task WHERE process_id = ? AND assignee_id = ?",
                processId, eveId);
        assertEquals("REJECTED", lisiTask.get("status"));
        assertEquals("DESTROYED", eveTask.get("status"));
        assertEquals("审批被拒绝", eveTask.get("cancel_reason"));
        Map<String, Object> lastRecord = recordRows(processId).get(recordRows(processId).size() - 1);
        assertEquals("REJECT", lastRecord.get("action_type"));
        assertEquals("已拒绝", lastRecord.get("description"));

        assertEquals(0L, runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceId).count());
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertEquals("completed", historic.getState());
        assertNotNull(historic.getEndTime());
    }

    @Test
    void transferMovesTaskAndRecordsTransferLedger() throws Exception {
        startUp(aliceToken, "flow-transfer-1", null);
        long processId = processIdByKey("flow-transfer-1");
        String engineTaskId = pendingTaskId(zhangsanToken, processId);

        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"targetUserId\":" + eveId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertTrue(rows("/admin/process/findPending/1/10", zhangsanToken).isEmpty());
        List<Map<String, Object>> evePending = rows("/admin/process/findPending/1/10", eveToken);
        assertEquals(1, evePending.size());
        assertEquals("APPROVE", evePending.get(0).get("actionKind"));
        Map<String, Object> transfer = recordRows(processId).stream()
                .filter(row -> "TRANSFER".equals(row.get("action_type"))).findFirst().orElseThrow();
        assertEquals(eveId, ((Number) transfer.get("target_user_id")).longValue());
        assertEquals("小叶", transfer.get("target_user_name"));
        assertEquals(zhangsanId, ((Number) transfer.get("operate_user_id")).longValue());
        assertEquals("等待小叶审批", processDescription(processId));
        assertEquals(1, processStatus(processId));

        approve(eveToken, processId, String.valueOf(evePending.get(0).get("taskId")), 1);
        assertEquals("等待李四审批", processDescription(processId));
        approve(lisiToken, processId, pendingTaskId(lisiToken, processId), 1);
        assertEquals(2, processStatus(processId));
    }

    @Test
    void adminQueryExceptionListAndCandidateQueriesWorkOnPostgres() throws Exception {
        startUp(aliceToken, "flow-query-1", null);
        long firstId = processIdByKey("flow-query-1");
        startUp(aliceToken, "flow-query-2", null);
        long secondId = processIdByKey("flow-query-2");
        jdbcTemplate.update("UPDATE oa_process SET title = 'PGFLOW 机房抢修 Special', "
                + "create_time = TIMESTAMP '2026-01-01 08:00:00' WHERE id = ?", firstId);
        jdbcTemplate.update("UPDATE oa_process SET title = '普通报销单', "
                + "create_time = TIMESTAMP '2026-06-01 08:00:00' WHERE id = ?", secondId);

        // 关键字大小写不敏感（MySQL 默认口径）：PG 用 LOWER 保持同语义。
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken).param("keyword", "pgflow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(firstId));
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken).param("keyword", "机房抢修"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(firstId));
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken).param("keyword", "不存在"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        approve(zhangsanToken, secondId, pendingTaskId(zhangsanToken, secondId), -1);
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken).param("status", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(firstId));
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken).param("status", "-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(secondId));
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken)
                        .param("createTimeBegin", "2026-03-01 00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(secondId));
        mockMvc.perform(get("/admin/process/1/10").header("token", adminToken)
                        .param("createTimeEnd", "2026-03-01 00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(firstId));

        // 异常清单与改派留痕分页（含 in-progress 范围、LIMIT 与只读跨表 SQL）。
        mockMvc.perform(get("/admin/process/exception/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/process/exception/reassignments/1/10").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 候选目标/抄送候选：启用用户查询与原生 LIMIT/OFFSET。
        String targetsBody = mockMvc.perform(get("/admin/process/actionTargets/" + firstId)
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> targets = JsonPath.read(targetsBody, "$.data");
        assertTrue(targets.stream().anyMatch(row -> "张三".equals(row.get("name"))));
        assertFalse(targets.stream().anyMatch(row -> "小艾".equals(row.get("name"))));

        String recipientsBody = mockMvc.perform(get("/admin/process/carbonCopyRecipients")
                        .param("page", "1").param("limit", "50")
                        .header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> recipients = JsonPath.read(recipientsBody, "$.data");
        assertTrue(recipients.stream().anyMatch(row -> "张三".equals(row.get("name"))));

        // 模拟申请人搜索：关键字大小写不敏感（MySQL 默认口径），覆盖 in-scope 用户查询。
        String applicantsBody = mockMvc.perform(get("/admin/process/processTemplate/simulate/applicants")
                        .param("keyword", "PGFLOW_ALICE")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> applicants = JsonPath.read(applicantsBody, "$.data");
        assertTrue(applicants.stream().anyMatch(row -> "pgflow_alice".equals(row.get("username"))));
    }

    @Test
    void approvalListsOrderNullCreateTimesLastAndIgnoreBlankTimeRangeOnPostgres() throws Exception {
        startUp(aliceToken, "flow-null-a", ccId);
        startUp(aliceToken, "flow-null-b", ccId);
        long nullProcessId = processIdByKey("flow-null-a");
        long timedProcessId = processIdByKey("flow-null-b");
        jdbcTemplate.update("UPDATE oa_process SET create_time = NULL WHERE id = ?", nullProcessId);
        jdbcTemplate.update("UPDATE oa_process SET create_time = ? WHERE id = ?",
                Timestamp.valueOf("2026-06-02 10:00:00"), timedProcessId);

        // 已发起：可空 create_time 沿用旧 MySQL 口径排最后，且分页首屏不被 NULL 行占据。
        List<Map<String, Object>> started = rows("/admin/process/findStarted/1/10", aliceToken);
        assertEquals(2, started.size());
        assertEquals(timedProcessId, ((Number) started.get(0).get("id")).longValue());
        assertEquals(nullProcessId, ((Number) started.get(1).get("id")).longValue());
        assertEquals(timedProcessId, ((Number) rows("/admin/process/findStarted/1/1", aliceToken)
                .get(0).get("id")).longValue());
        assertEquals(nullProcessId, ((Number) rows("/admin/process/findStarted/2/1", aliceToken)
                .get(0).get("id")).longValue());

        // 抄送我的同样 NULL 排最后。
        List<Map<String, Object>> copied = rows("/admin/process/findCarbonCopied/1/10", ccToken);
        assertEquals(2, copied.size());
        assertEquals(timedProcessId, ((Number) copied.get(0).get("id")).longValue());
        assertEquals(nullProcessId, ((Number) copied.get(1).get("id")).longValue());

        // 已处理：记录侧 max(create_time) 为 NULL 的审批排最后。
        approve(zhangsanToken, nullProcessId, pendingTaskId(zhangsanToken, nullProcessId), 1);
        approve(zhangsanToken, timedProcessId, pendingTaskId(zhangsanToken, timedProcessId), 1);
        jdbcTemplate.update("UPDATE oa_process_record SET create_time = NULL "
                + "WHERE process_id = ? AND operate_user_id = ? AND action_type = 'APPROVE'",
                nullProcessId, zhangsanId);
        jdbcTemplate.update("UPDATE oa_process_record SET create_time = ? "
                + "WHERE process_id = ? AND operate_user_id = ? AND action_type = 'APPROVE'",
                Timestamp.valueOf("2026-06-03 10:00:00"), timedProcessId, zhangsanId);
        List<Map<String, Object>> processed = rows("/admin/process/findProcessed/1/10", zhangsanToken);
        assertEquals(2, processed.size());
        assertEquals(timedProcessId, ((Number) processed.get(0).get("id")).longValue());
        assertEquals(nullProcessId, ((Number) processed.get(1).get("id")).longValue());

        // 配置实例查询（ProcessQueryVo）：空白时间字符串按未传处理，不再生成 >= NULL 的零行查询。
        String blankBody = mockMvc.perform(get("/admin/process/1/10")
                        .param("createTimeBegin", "   ")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> blankRows = JsonPath.read(blankBody, "$.data.records");
        assertEquals(2, blankRows.size());
        List<Map<String, Object>> timedRows = JsonPath.read(mockMvc.perform(get("/admin/process/1/10")
                                .param("createTimeBegin", "2026-06-01")
                                .header("token", adminToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn().getResponse().getContentAsString(), "$.data.records");
        assertEquals(1, timedRows.size());
        assertEquals(timedProcessId, ((Number) timedRows.get(0).get("id")).longValue());

        // 账本最近动作：create_time 为 NULL 的记录即使 id 更大也不抢先。
        jdbcTemplate.update("INSERT INTO oa_process_record (process_id, description, status, "
                        + "operate_user_id, action_type, create_time, update_time, is_deleted) "
                        + "VALUES (?, 'timed', 1, ?, 'TRANSFER', ?, CURRENT_TIMESTAMP, 0)",
                nullProcessId, zhangsanId, Timestamp.valueOf("2026-06-01 09:00:00"));
        long timedRecordId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_record WHERE process_id = ? AND action_type = 'TRANSFER'",
                Long.class, nullProcessId);
        jdbcTemplate.update("INSERT INTO oa_process_record (process_id, description, status, "
                        + "operate_user_id, action_type, create_time, update_time, is_deleted) "
                        + "VALUES (?, 'null', 1, ?, 'TRANSFER', NULL, CURRENT_TIMESTAMP, 0)",
                nullProcessId, zhangsanId);
        ProcessRecord latest = processRecordRepository
                .findLatestByAction(nullProcessId, "TRANSFER").orElseThrow();
        assertEquals(timedRecordId, latest.getId());

        // 加签任务待处理第三源：NULL create_time 排最后。
        jdbcTemplate.update("INSERT INTO oa_process_add_sign_task (process_id, engine_task_id, "
                        + "batch_no, sign_type, assignee_id, status, create_time) "
                        + "VALUES (?, 'probe-task-timed', 1, 'BEFORE', ?, 'PENDING', ?)",
                nullProcessId, eveId, Timestamp.valueOf("2026-06-01 09:00:00"));
        jdbcTemplate.update("INSERT INTO oa_process_add_sign_task (process_id, engine_task_id, "
                        + "batch_no, sign_type, assignee_id, status, create_time) "
                        + "VALUES (?, 'probe-task-null', 1, 'BEFORE', ?, 'PENDING', NULL)",
                nullProcessId, eveId);
        List<ProcessAddSignTask> pendingSign = addSignTaskMapper.selectPendingForUser(eveId, 0, 10);
        assertEquals(2, pendingSign.size());
        assertEquals("probe-task-timed", pendingSign.get(0).getEngineTaskId());
        assertEquals("probe-task-null", pendingSign.get(1).getEngineTaskId());
    }

    private void startUp(String token, String idempotencyKey, Long ccUserId) throws Exception {
        StringBuilder payload = new StringBuilder("{\"processTemplateId\":").append(templateId)
                .append(",\"formValues\":\"{\\\"formData\\\":{\\\"reason\\\":\\\"PG测试\\\"}}\"");
        if (idempotencyKey != null) {
            payload.append(",\"idempotencyKey\":\"").append(idempotencyKey).append("\"");
        }
        if (ccUserId != null) {
            payload.append(",\"ccUserIds\":[").append(ccUserId).append("]");
        }
        payload.append("}");
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void approve(String token, long processId, String taskId, int status) throws Exception {
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, taskId, status)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private static String approvePayload(long processId, String taskId, int status) {
        return "{\"processId\":" + processId + ",\"taskId\":\"" + taskId
                + "\",\"status\":" + status + "}";
    }

    private static String addSignPayload(String taskId, int signType, List<Long> assigneeIds) {
        StringBuilder ids = new StringBuilder();
        for (Long id : assigneeIds) {
            if (ids.length() > 0) {
                ids.append(',');
            }
            ids.append(id);
        }
        return "{\"taskId\":\"" + taskId + "\",\"signType\":" + signType
                + ",\"assigneeIds\":[" + ids + "]}";
    }

    private long processIdByKey(String idempotencyKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process WHERE idempotency_key = ?", Long.class, idempotencyKey);
    }

    private String processInstanceId(long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
    }

    private int processStatus(long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private String processDescription(long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId);
    }

    private String pendingTaskId(String token, long processId) throws Exception {
        for (Map<String, Object> row : rows("/admin/process/findPending/1/10", token)) {
            if (((Number) row.get("id")).longValue() == processId) {
                return String.valueOf(row.get("taskId"));
            }
        }
        throw new AssertionError("用户在待处理中找不到审批 " + processId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> pageData(String url, String token) throws Exception {
        String body = mockMvc.perform(get(url).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rows(String url, String token) throws Exception {
        return (List<Map<String, Object>>) pageData(url, token).get("records");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> show(long processId, String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/show/" + processId).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data");
    }

    private List<Map<String, Object>> recordRows(long processId) {
        return jdbcTemplate.queryForList(
                "SELECT action_type, status, operate_user_id, target_user_id, target_user_name, description "
                        + "FROM oa_process_record WHERE process_id = ? ORDER BY id", processId);
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }
}
