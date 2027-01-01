package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.cc.CarbonCopyTrigger;
import com.lautung.lingshu.oa.process.cc.CarbonCopyWriter;
import com.lautung.lingshu.oa.process.exception.ProcessBlockStore;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresConcurrencySupport;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 PostgreSQL 上的审批幂等/并发/事务回滚/行锁合同（#639 T03）：同键重复发起、并发办理
 * 同一任务、并发通过/拒绝/撤回/加签、FOR UPDATE 行锁阻塞语义、业务异常回滚与 PG 冲突恢复。
 */
@PostgresDbIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresApprovalConcurrencyDbIntegration {

    private static final String NO_END_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:activiti="http://activiti.org/bpmn"
                         targetNamespace="http://www.activiti.org/processdef">
              <process id="approvalNoEnd" isExecutable="true">
                <startEvent id="start"/>
                <userTask id="only" name="仅审批" activiti:assignee="zhangsan"/>
                <sequenceFlow id="flow1" sourceRef="start" targetRef="only"/>
              </process>
            </definitions>
            """;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_approval_conc_it");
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
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ProcessBlockStore processBlockStore;

    @Autowired
    private CarbonCopyWriter carbonCopyWriter;

    private String adminToken;
    private String aliceToken;
    private String zhangsanToken;
    private String lisiToken;
    private String eveToken;
    private long aliceId;
    private long lisiId;
    private long eveId;
    private long templateId;
    private long noEndTemplateId;

    @BeforeAll
    void setUpFixtures() throws Exception {
        adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        aliceId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgconc_alice", "小艾");
        PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "zhangsan", "张三");
        lisiId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "lisi", "李四");
        eveId = PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "pgconc_eve", "小叶");
        templateId = PostgresProcessFixtures.ensurePublishedTwoStepTemplate(
                mockMvc, jdbcTemplate, adminToken);
        noEndTemplateId = PostgresProcessFixtures.publishTemplate(
                mockMvc, jdbcTemplate, adminToken, "PG无结束审批", "approvalNoEnd.zip",
                PostgresProcessFixtures.zipOf("approval-no-end.bpmn20.xml", NO_END_BPMN));
        aliceToken = PostgresProcessFixtures.login(
                mockMvc, "pgconc_alice", PostgresProcessFixtures.PLAIN_PASSWORD);
        zhangsanToken = PostgresProcessFixtures.login(
                mockMvc, "zhangsan", PostgresProcessFixtures.PLAIN_PASSWORD);
        lisiToken = PostgresProcessFixtures.login(
                mockMvc, "lisi", PostgresProcessFixtures.PLAIN_PASSWORD);
        eveToken = PostgresProcessFixtures.login(
                mockMvc, "pgconc_eve", PostgresProcessFixtures.PLAIN_PASSWORD);
    }

    @BeforeEach
    void cleanState() {
        PostgresProcessFixtures.clearApprovalState(jdbcTemplate, runtimeService, historyService);
        jdbcTemplate.update("DELETE FROM oa_process_cc_rule");
    }

    @Test
    void startUpWithSameIdempotencyKeyReplaysSingleApproval() throws Exception {
        startUp(aliceToken, templateId, "seq-key", "第一次");
        startUp(aliceToken, templateId, "seq-key", "第二次");

        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE idempotency_key = 'seq-key'"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record"));
        assertEquals(1L, historyService.createHistoricProcessInstanceQuery().count());
        assertEquals(1, rows("/admin/process/findPending/1/10", zhangsanToken).size());
        assertEquals(1, rows("/admin/process/findStarted/1/10", aliceToken).size());
        String formValues = jdbcTemplate.queryForObject(
                "SELECT form_values FROM oa_process WHERE idempotency_key = 'seq-key'", String.class);
        assertTrue(formValues.contains("第一次"), "重放保留首次提交的表单快照: " + formValues);
        assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK"));
    }

    @Test
    void concurrentStartUpsWithSameKeyCreateExactlyOneApproval() throws Exception {
        int parties = 6;
        Outcome[] outcomes = new Outcome[parties];
        List<Runnable> actions = new ArrayList<>();
        for (int i = 0; i < parties; i++) {
            int index = i;
            actions.add(() -> outcomes[index] = startUpOutcome(aliceToken, templateId, "race-key", "并发"));
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        assertNoErrors(errors);
        for (Outcome outcome : outcomes) {
            assertNotNull(outcome);
            assertEquals(200, outcome.code(), "同键并发发起应全部按重放成功返回: " + outcome);
        }

        assertEquals(1, count("SELECT COUNT(*) FROM oa_process WHERE idempotency_key = 'race-key'"));
        Long processId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process WHERE idempotency_key = 'race-key'", Long.class);
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId));
        assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '"
                + processInstanceId(processId) + "'"));
        assertEquals(1L, historyService.createHistoricProcessInstanceQuery().count());
        assertEquals(1, rows("/admin/process/findPending/1/10", zhangsanToken).size());
    }

    @Test
    void concurrentApprovalsOfSameTaskHaveExactlyOneWinnerAndNoDuplicateAdvance() throws Exception {
        startUp(aliceToken, templateId, "conc-approve", "审批");
        long processId = processIdByKey("conc-approve");
        String instanceId = processInstanceId(processId);
        String taskId = pendingTaskId(zhangsanToken, processId);

        int parties = 6;
        Outcome[] outcomes = new Outcome[parties];
        List<Runnable> actions = new ArrayList<>();
        for (int i = 0; i < parties; i++) {
            int index = i;
            actions.add(() -> outcomes[index] = approveOutcome(zhangsanToken, processId, taskId, 1));
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        assertNoErrors(errors);

        long winners = 0;
        for (Outcome outcome : outcomes) {
            assertNotNull(outcome);
            if (outcome.code() == 200) {
                winners++;
            } else {
                assertEquals(403, outcome.code(), "后到者应被成员资格拒绝: " + outcome);
            }
        }
        assertEquals(1L, winners, "同一任务并发办理只能有一个成功者");

        assertEquals(1, processStatus(processId));
        List<String> actionTypes = recordActionTypes(processId);
        assertEquals(List.of("INITIATE", "APPROVE"), actionTypes, "不得重复推进或重复记账");
        assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        assertEquals(1, rows("/admin/process/findPending/1/10", lisiToken).size());
        assertEquals(1L, historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(instanceId).finished().count());
    }

    @Test
    void concurrentApproveAndRejectOnSameTaskAgreeOnOneOutcome() throws Exception {
        startUp(aliceToken, templateId, "conc-mixed", "混合");
        long processId = processIdByKey("conc-mixed");
        String instanceId = processInstanceId(processId);
        String taskId = pendingTaskId(zhangsanToken, processId);

        Outcome[] outcomes = new Outcome[2];
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> outcomes[0] = approveOutcome(zhangsanToken, processId, taskId, 1),
                () -> outcomes[1] = approveOutcome(zhangsanToken, processId, taskId, -1)));
        assertNoErrors(errors);

        boolean approveWon = outcomes[0].code() == 200;
        boolean rejectWon = outcomes[1].code() == 200;
        assertTrue(approveWon ^ rejectWon, "通过/拒绝并发必须恰好一方成功: "
                + outcomes[0] + ", " + outcomes[1]);
        Outcome loser = approveWon ? outcomes[1] : outcomes[0];
        assertEquals(403, loser.code(), "后到者应按成员资格拒绝: " + loser);

        List<String> actionTypes = recordActionTypes(processId);
        assertEquals(2, actionTypes.size(), "只允许一条决定记录: " + actionTypes);
        if (approveWon) {
            assertEquals(1, processStatus(processId));
            assertEquals("APPROVE", actionTypes.get(1));
            assertEquals(1, rows("/admin/process/findPending/1/10", lisiToken).size());
            assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        } else {
            assertEquals(-1, processStatus(processId));
            assertEquals("REJECT", actionTypes.get(1));
            assertTrue(rows("/admin/process/findPending/1/10", lisiToken).isEmpty());
            assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
            HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                    .processInstanceId(instanceId).singleResult();
            assertEquals("completed", historic.getState());
            assertNotNull(historic.getEndTime());
        }
    }

    @Test
    void concurrentApproveAndWithdrawSerializeOnRowLockAndAgreeOnTerminalState() throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            String key = "conc-withdraw-" + attempt;
            startUp(aliceToken, templateId, key, "撤回");
            long processId = processIdByKey(key);
            String instanceId = processInstanceId(processId);
            String taskId = pendingTaskId(zhangsanToken, processId);

            Outcome[] outcomes = new Outcome[2];
            List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                    () -> outcomes[0] = approveOutcome(zhangsanToken, processId, taskId, -1),
                    () -> outcomes[1] = withdrawOutcome(aliceToken, processId)));
            assertNoErrors(errors);

            boolean rejectWon = outcomes[0].code() == 200;
            boolean withdrawWon = outcomes[1].code() == 200;
            assertTrue(rejectWon ^ withdrawWon, "拒绝与撤回并发必须恰好一方成功: "
                    + outcomes[0] + ", " + outcomes[1]);
            if (rejectWon) {
                assertEquals(-1, processStatus(processId));
                assertEquals(201, outcomes[1].code());
                assertEquals("只有审批中的审批可以撤回", outcomes[1].message());
                assertEquals(List.of("INITIATE", "REJECT"), recordActionTypes(processId));
                assertEquals("completed", historyService.createHistoricProcessInstanceQuery()
                        .processInstanceId(instanceId).singleResult().getState());
            } else {
                assertEquals(-2, processStatus(processId));
                assertTrue(outcomes[0].code() == 403 || outcomes[0].code() == 201,
                        "后到审批应被业务拒绝: " + outcomes[0]);
                assertEquals(List.of("INITIATE", "WITHDRAW"), recordActionTypes(processId));
                assertEquals("cancelled", historyService.createHistoricProcessInstanceQuery()
                        .processInstanceId(instanceId).singleResult().getState());
            }
            assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        }
    }

    @Test
    void concurrentAddSignAttemptsCreateExactlyOneBatch() throws Exception {
        startUp(aliceToken, templateId, "conc-addsign", "加签");
        long processId = processIdByKey("conc-addsign");
        String engineTaskId = pendingTaskId(zhangsanToken, processId);

        record Attempt(int signType, List<Long> assignees, String description) {
        }
        List<Attempt> attempts = List.of(
                new Attempt(1, List.of(lisiId), "等待李四加签"),
                new Attempt(2, List.of(eveId), "等待小叶加签"),
                new Attempt(1, List.of(lisiId, eveId), "等待李四,小叶加签"),
                new Attempt(2, List.of(lisiId, eveId), "等待李四,小叶加签"));
        Outcome[] outcomes = new Outcome[attempts.size()];
        List<Runnable> actions = new ArrayList<>();
        for (int i = 0; i < attempts.size(); i++) {
            int index = i;
            Attempt attempt = attempts.get(i);
            actions.add(() -> outcomes[index] = addSignOutcome(
                    zhangsanToken, processId, engineTaskId, attempt.signType(), attempt.assignees()));
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        assertNoErrors(errors);

        int winnerIndex = -1;
        for (int i = 0; i < outcomes.length; i++) {
            assertNotNull(outcomes[i]);
            if (outcomes[i].code() == 200) {
                assertEquals(-1, winnerIndex, "并发加签只允许一个批次成功");
                winnerIndex = i;
            } else {
                assertEquals(201, outcomes[i].code(), "并发加签失败方应 201 命名拒绝: " + outcomes[i]);
                assertEquals("加签处理中，暂不能加签", outcomes[i].message());
            }
        }
        assertTrue(winnerIndex >= 0, "必须有一个加签批次胜出");
        Attempt winner = attempts.get(winnerIndex);

        assertEquals(1, count("SELECT COUNT(DISTINCT batch_no) FROM oa_process_add_sign_task "
                + "WHERE process_id = " + processId + " AND status = 'PENDING'"));
        assertEquals(1, count("SELECT COUNT(DISTINCT sign_type) FROM oa_process_add_sign_task "
                + "WHERE process_id = " + processId + " AND status = 'PENDING'"));
        assertEquals(winner.assignees().size(), count(
                "SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = " + processId
                        + " AND status = 'PENDING' AND sign_type = '"
                        + (winner.signType() == 1 ? "BEFORE" : "AFTER") + "'"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'ADD_SIGN'"));
        assertEquals(winner.signType() == 2 ? 1 : 0,
                count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'APPROVE'"));
        assertEquals(winner.description(), processDescription(processId));
    }

    @Test
    void concurrentUrgesOnlySucceedOnceWithinCooldownOnPostgres() throws Exception {
        startUp(aliceToken, templateId, "conc-urge", "催办");
        long processId = processIdByKey("conc-urge");

        int parties = 4;
        Outcome[] outcomes = new Outcome[parties];
        List<Runnable> actions = new ArrayList<>();
        for (int i = 0; i < parties; i++) {
            int index = i;
            actions.add(() -> outcomes[index] = urgeOutcome(aliceToken, processId));
        }
        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        assertNoErrors(errors);

        long successes = 0;
        for (Outcome outcome : outcomes) {
            assertNotNull(outcome);
            if (outcome.code() == 200) {
                successes++;
            } else {
                assertEquals(201, outcome.code(), "频控内重复催办应 201 拒绝: " + outcome);
                assertEquals("24 小时内已催办过，请稍后再试", outcome.message());
            }
        }
        assertEquals(1L, successes, "并发催办只能成功一次");
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'URGE'"));
        assertEquals("张三", jdbcTemplate.queryForObject(
                "SELECT target_user_name FROM oa_process_record WHERE process_id = ? "
                        + "AND action_type = 'URGE'", String.class, processId));
    }

    @Test
    void approveAndAddSignWaitOnProcessRowLockAndContinueAfterRelease() throws Exception {
        startUp(aliceToken, templateId, "lock-approve", "行锁审批");
        long approveProcessId = processIdByKey("lock-approve");
        String approveTaskId = pendingTaskId(zhangsanToken, approveProcessId);

        Outcome approveOutcome = PostgresConcurrencySupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "oa_process", approveProcessId, "并发审批",
                () -> approveOutcome(zhangsanToken, approveProcessId, approveTaskId, 1));
        assertEquals(200, approveOutcome.code(), "释放行锁后审批应成功: " + approveOutcome);
        assertEquals(1, processStatus(approveProcessId));
        assertEquals(1, rows("/admin/process/findPending/1/10", lisiToken).size());

        startUp(aliceToken, templateId, "lock-addsign", "行锁加签");
        long signProcessId = processIdByKey("lock-addsign");
        String signTaskId = pendingTaskId(zhangsanToken, signProcessId);

        Outcome signOutcome = PostgresConcurrencySupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "oa_process", signProcessId, "并发加签",
                () -> addSignOutcome(zhangsanToken, signProcessId, signTaskId, 1, List.of(lisiId)));
        assertEquals(200, signOutcome.code(), "释放行锁后加签应成功: " + signOutcome);
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + signProcessId + " AND status = 'PENDING'"));
        assertEquals("等待李四加签", processDescription(signProcessId));
    }

    @Test
    void rejectWithoutEndEventRollsBackEngineAndLedgerTogether() throws Exception {
        startUp(aliceToken, noEndTemplateId, "no-end-1", "无结束");
        long processId = processIdByKey("no-end-1");
        String instanceId = processInstanceId(processId);
        String taskId = pendingTaskId(zhangsanToken, processId);

        mockMvc.perform(post("/admin/process/approve")
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approvePayload(processId, taskId, -1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("流程缺少结束节点，无法拒绝审批"));

        assertEquals(1, processStatus(processId), "失败路径不得改状态");
        assertEquals("等待张三审批", processDescription(processId), "失败路径不得改描述");
        assertEquals(List.of("INITIATE"), recordActionTypes(processId), "失败路径不得写审批账本");
        assertEquals(1, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"),
                "引擎任务必须随事务回滚保持活动");
        assertEquals(1L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count());
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertNull(historic.getEndTime());
        assertEquals(0, count("SELECT COUNT(*) FROM oa_process_add_sign_task"));

        // 校验先于写：超长表单 201 拒绝不产生审批行、账本与引擎实例。
        String huge = "x".repeat(66_000);
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":" + templateId
                                + ",\"formValues\":\"{\\\"formData\\\":{\\\"reason\\\":\\\"" + huge + "\\\"}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("表单内容过长"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process"));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record"));
        assertEquals(1L, runtimeService.createProcessInstanceQuery().count());
    }

    @Test
    void processBlockStoreRecoversFromConcurrentUniqueConflictOnPostgres() throws Exception {
        CountDownLatch holderInserted = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);
        TransactionTemplate holderTx = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<?> holder = pool.submit(() -> holderTx.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO oa_process_exception "
                            + "(process_id, process_template_id, applicant_id, phase, node_id, node_name, "
                            + "reason, status, is_deleted) VALUES (NULL, ?, ?, 'START', 'node_c1', '节点一', "
                            + "'旧原因', 'OPEN', 0)",
                    templateId, aliceId);
            holderInserted.countDown();
            ConcurrencyContractSupport.await(releaseHolder);
        }));
        try {
            assertTrue(holderInserted.await(10, TimeUnit.SECONDS), "持有唯一键冲突事务未就绪");
            ProcessException candidate = new ProcessException();
            candidate.setProcessTemplateId(templateId);
            candidate.setApplicantId(aliceId);
            candidate.setPhase("START");
            candidate.setNodeId("node_c1");
            candidate.setNodeName("节点一");
            candidate.setReason("新原因");
            candidate.setStatus("OPEN");

            Future<Throwable> writer = pool.submit(() -> {
                try {
                    processBlockStore.saveOrUpdateOpen(candidate);
                    return null;
                } catch (Throwable failure) {
                    return failure;
                }
            });
            String waiting = PostgresConcurrencySupport.awaitBlockedStatement(
                    jdbcTemplate, "oa_process_exception", "并发阻断写入");
            assertTrue(waiting.toLowerCase().contains("insert"), waiting);
            releaseHolder.countDown();
            holder.get(10, TimeUnit.SECONDS);
            Throwable failure = writer.get(20, TimeUnit.SECONDS);
            assertNull(failure, "PG 唯一冲突后必须在新事务恢复更新已有行，实际失败: " + failure);
        } finally {
            releaseHolder.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
            if (!holder.isDone()) {
                try {
                    holder.get(5, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 清理阶段只负责释放锁。
                }
            }
        }

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT reason, status FROM oa_process_exception WHERE applicant_id = ? "
                        + "AND process_template_id = ? AND phase = 'START' AND node_id = 'node_c1' "
                        + "AND is_deleted = 0", aliceId, templateId);
        assertEquals(1, rows.size(), "同一阻断键只应存在一行 OPEN 记录: " + rows);
        assertEquals("新原因", rows.get(0).get("reason"));
        assertEquals("OPEN", rows.get(0).get("status"));

        ProcessException update = new ProcessException();
        update.setProcessTemplateId(templateId);
        update.setApplicantId(aliceId);
        update.setPhase("START");
        update.setNodeId("node_c1");
        update.setNodeName("节点一");
        update.setReason("再次更新");
        update.setStatus("OPEN");
        processBlockStore.saveOrUpdateOpen(update);
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_exception WHERE applicant_id = "
                + aliceId + " AND node_id = 'node_c1' AND is_deleted = 0"));
        assertEquals("再次更新", jdbcTemplate.queryForObject(
                "SELECT reason FROM oa_process_exception WHERE applicant_id = ? AND node_id = 'node_c1'",
                String.class, aliceId));
    }

    @Test
    void duplicateTaskCreatedCarbonCopyEventStaysIdempotentInsideOuterTransaction() throws Exception {
        jdbcTemplate.update("INSERT INTO oa_process_cc_rule "
                + "(process_definition_key, task_definition_key, user_id, is_deleted) "
                + "VALUES ('approvalTwoStep', 'first', ?, 0)", eveId);
        startUp(aliceToken, templateId, "cc-dup", "抄送");
        long processId = processIdByKey("cc-dup");
        String taskId = pendingTaskId(zhangsanToken, processId);

        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc WHERE process_id = " + processId
                + " AND user_id = " + eveId + " AND source_type = 'TASK' AND task_id = '" + taskId + "'"));

        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        assertDoesNotThrow(() -> outer.executeWithoutResult(status -> {
            carbonCopyWriter.copyOnTaskCreated(
                    new CarbonCopyTrigger("approvalTwoStep", "first", taskId, String.valueOf(processId)));
            Integer live = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM oa_process_cc WHERE process_id = ? AND user_id = ?",
                    Integer.class, processId, eveId);
            assertEquals(1, live == null ? 0 : live.intValue(),
                    "重复 TASK_CREATED 事件不得重复授权，且外层事务在 PG 上必须保持可用");
        }));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_cc WHERE process_id = " + processId));
    }

    private void startUp(String token, long processTemplateId, String idempotencyKey, String reason)
            throws Exception {
        Outcome outcome = startUpOutcome(token, processTemplateId, idempotencyKey, reason);
        assertEquals(200, outcome.code(), "发起应成功: " + outcome);
    }

    private Outcome startUpOutcome(String token, long processTemplateId, String idempotencyKey,
                                   String reason) {
        try {
            MvcResult result = mockMvc.perform(post("/admin/process/startUp")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"processTemplateId\":" + processTemplateId
                                    + ",\"formValues\":\"{\\\"formData\\\":{\\\"reason\\\":\\\"" + reason
                                    + "\\\"}}\",\"idempotencyKey\":\"" + idempotencyKey + "\"}"))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException("发起请求失败", e);
        }
    }

    private Outcome approveOutcome(String token, long processId, String taskId, int status) {
        try {
            MvcResult result = mockMvc.perform(post("/admin/process/approve")
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(approvePayload(processId, taskId, status)))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException("审批请求失败", e);
        }
    }

    private Outcome withdrawOutcome(String token, long processId) {
        try {
            MvcResult result = mockMvc.perform(post("/admin/process/withdraw/" + processId)
                            .header("token", token))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException("撤回请求失败", e);
        }
    }

    private Outcome urgeOutcome(String token, long processId) {
        try {
            MvcResult result = mockMvc.perform(post("/admin/process/urge/" + processId)
                            .header("token", token))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException("催办请求失败", e);
        }
    }

    private Outcome addSignOutcome(String token, long processId, String taskId, int signType,
                                   List<Long> assignees) {
        try {
            StringBuilder ids = new StringBuilder();
            for (Long id : assignees) {
                if (ids.length() > 0) {
                    ids.append(',');
                }
                ids.append(id);
            }
            MvcResult result = mockMvc.perform(post("/admin/process/addSign/" + processId)
                            .header("token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"taskId\":\"" + taskId + "\",\"signType\":" + signType
                                    + ",\"assigneeIds\":[" + ids + "]}"))
                    .andReturn();
            return readOutcome(result);
        } catch (Exception e) {
            throw new IllegalStateException("加签请求失败", e);
        }
    }

    private Outcome readOutcome(MvcResult result) {
        try {
            String body = result.getResponse().getContentAsString();
            Integer code = JsonPath.read(body, "$.code");
            String message = body.contains("\"message\"") ? JsonPath.read(body, "$.message") : null;
            return new Outcome(result.getResponse().getStatus(), code, message);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "无法解析响应: HTTP " + result.getResponse().getStatus(), e);
        }
    }

    private static String approvePayload(long processId, String taskId, int status) {
        return "{\"processId\":" + processId + ",\"taskId\":\"" + taskId
                + "\",\"status\":" + status + "}";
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

    private List<String> recordActionTypes(long processId) {
        return jdbcTemplate.queryForList(
                "SELECT action_type FROM oa_process_record WHERE process_id = ? ORDER BY id",
                String.class, processId);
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
    private List<Map<String, Object>> rows(String url, String token) throws Exception {
        String body = mockMvc.perform(get(url).header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> data = JsonPath.read(body, "$.data");
        return (List<Map<String, Object>>) data.get("records");
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private static void assertNoErrors(List<Throwable> errors) {
        List<Throwable> failures = errors.stream().filter(java.util.Objects::nonNull).toList();
        assertTrue(failures.isEmpty(), "并发动作出现异常: " + failures);
    }

    private record Outcome(int httpStatus, int code, String message) {
    }
}
