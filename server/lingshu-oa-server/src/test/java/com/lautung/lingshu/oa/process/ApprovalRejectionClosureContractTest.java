package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.approval.TestApprovalEngine;
import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整实例拒绝收尾合同（#598，ADR 0068/0087）：普通拒绝与加签拒绝都立即终结整条审批——
 * 取消其他并行路径的活动任务与未完成加签、记录取消原因、保留先前决定；被取消任务不可再
 * 操作，取消不计为其他人的拒绝；串行拒绝语义保持兼容。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:lingshu_oa_rejection_closure_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP"
})
@ActiveProfiles("test")
@Import(com.lautung.lingshu.oa.support.TestApprovalEngineConfig.class)
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/business-approval-contract-schema.sql"})
public class ApprovalRejectionClosureContractTest {

    private static final int 审批中 = 1;
    private static final int 已拒绝 = -1;
    private static final String REJECT_CANCEL_REASON = "审批被拒绝";

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestApprovalEngine testApprovalEngine;

    @Autowired
    private BusinessApprovalStarter businessApprovalStarter;

    @BeforeEach
    public void deployParallelTemplate() throws Exception {
        testApprovalEngine.reset();
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        ProcessTemplate template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalParallel.zip", "application/zip", parallelZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    @Test
    public void rejectInParallelCancelsOtherPathTaskRecordsReasonAndDoesNotCountAsOtherReject() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        approval.approve(zhangsan, decision(processId, firstTaskId, 已拒绝));

        assertEquals(已拒绝, processStatus(processId));
        assertEquals("审批完成（拒绝）", processDescription(processId));
        assertEquals(0, pending(zhangsan).getTotal(), "拒绝人不再有待处理");
        assertEquals(0, pending(lisi).getTotal(), "其他路径的待办必须取消，不得残留");
        assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count(),
                "整实例不应再有活动任务");
        assertEquals(0L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count(),
                "整实例应结束");
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        assertNotNull(historic.getEndTime());
        assertEquals("completed", historic.getState(),
                "拒绝仍以结束节点完成流程（ADR 0087），不是撤回的 cancelled 语义");

        HistoricTaskInstance cancelled = historyService.createHistoricTaskInstanceQuery()
                .taskId(secondTaskId).singleResult();
        assertEquals(REJECT_CANCEL_REASON, cancelled.getDeleteReason(), "被取消任务必须记录取消原因");

        // 取消不计为其他人的拒绝：李四没有 REJECT 账本行、不进已处理。
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id = 4"), "取消不得记成李四拒绝");
        assertEquals(0, processed(lisi).getTotal(), "被取消者不进已处理");
        assertEquals(1, processed(zhangsan).getTotal(), "实际拒绝人进已处理");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id = 3"));

        // 已取消任务不可再操作。
        BusinessException stale = assertThrows(BusinessException.class,
                () -> approval.approve(lisi, decision(processId, secondTaskId, 1)));
        assertEquals(403, stale.getCode());
    }

    @Test
    public void rejectAfterOtherBranchApprovedPreservesPriorDecisionAndCancelsJoinWaiter() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        // 李四先通过二审，分支执行停在汇合网关等待；随后张三拒绝一审。
        approval.approve(lisi, decision(processId, secondTaskId, 1));
        assertEquals(审批中, processStatus(processId));
        assertEquals(0, pending(lisi).getTotal());

        approval.approve(zhangsan, decision(processId, firstTaskId, 已拒绝));

        assertEquals(已拒绝, processStatus(processId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count(),
                "等待汇合的并行执行也必须随拒绝收尾结束");
        assertEquals(0, pending(zhangsan).getTotal());
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'APPROVE' AND operate_user_id = 4"), "先前决定保留不改写");
        assertEquals(1, processed(lisi).getTotal(), "先前通过的已处理行保留");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id = 4"));
    }

    @Test
    public void engineTaskRejectAlsoDestroysPendingAddSignTasksAcrossBranches() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        // 李四分支上有未完成的前加签批次；张三在一审路径拒绝。
        approval.addSign(lisi, processId, addSignVo(secondTaskId, 1, List.of(5L)));
        assertEquals(1, pending(eve).getTotal());

        approval.approve(zhangsan, decision(processId, firstTaskId, 已拒绝));

        assertEquals(已拒绝, processStatus(processId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count());
        assertEquals(0, pending(zhangsan).getTotal());
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(0, pending(eve).getTotal(), "未完成加签任务必须随整实例拒绝取消");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'PENDING'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'DESTROYED' AND cancel_reason = '" + REJECT_CANCEL_REASON + "'"),
                "未完成加签任务必须记录取消原因");
        assertEquals(REJECT_CANCEL_REASON, historyService.createHistoricTaskInstanceQuery()
                .taskId(secondTaskId).singleResult().getDeleteReason());

        // 被取消的加签人不能再处理，也不被计为拒绝。
        BusinessException cancelledSigner = assertThrows(BusinessException.class,
                () -> approval.approve(eve, decision(processId,
                        ProcessApprovalSupport.signTaskId(signTaskId(processId)), 1)));
        assertEquals(201, cancelledSigner.getCode());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id IN (4, 5)"));
        assertEquals(0, processed(lisi).getTotal());
        assertEquals(0, processed(eve).getTotal());
    }

    @Test
    public void addSignRejectInParallelCancelsOtherPathAndUnfinishedAddSignTasks() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");
        SysUser frank = user(6L, "cc-reader", "弗兰克");

        Approval.StartOutcome started = approval.startUp(alice, publishedLeaveForm());
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        // 李四分支前加签小叶、弗兰克；小叶拒绝加签任务。
        approval.addSign(lisi, processId, addSignVo(secondTaskId, 1, List.of(5L, 6L)));
        ProcessVo eveRow = pending(eve).getRecords().get(0);
        ProcessVo frankRow = pending(frank).getRecords().get(0);
        approval.approve(eve, decision(processId, eveRow.getTaskId(), 已拒绝));

        assertEquals(已拒绝, processStatus(processId));
        assertEquals("审批完成（拒绝）", processDescription(processId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count(),
                "加签拒绝同样必须终结整条审批");
        assertEquals(0, pending(zhangsan).getTotal(), "其他路径的活动任务必须取消");
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(0, pending(frank).getTotal(), "同批次未完成加签任务必须取消");
        assertEquals(REJECT_CANCEL_REASON, historyService.createHistoricTaskInstanceQuery()
                .taskId(firstTaskId).singleResult().getDeleteReason(), "其他路径取消记录原因");
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'REJECTED' AND assignee_id = 5"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'DESTROYED' AND assignee_id = 6 AND cancel_reason = '"
                + REJECT_CANCEL_REASON + "'"));

        // 取消不计为其他人的拒绝：只有小叶有 REJECT 行；张三、李四、弗兰克都不在已处理。
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id = 5"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT' AND operate_user_id IN (3, 4, 6)"));
        assertEquals(0, processed(zhangsan).getTotal());
        assertEquals(0, processed(lisi).getTotal());
        assertEquals(0, processed(frank).getTotal());
        assertEquals(1, processed(eve).getTotal());

        // 被取消的引擎任务与剩余加签任务都不可再操作。
        BusinessException cancelledEngineTask = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(processId, firstTaskId, 1)));
        assertEquals(403, cancelledEngineTask.getCode());
        BusinessException cancelledSignTask = assertThrows(BusinessException.class,
                () -> approval.approve(frank, decision(processId, frankRow.getTaskId(), 1)));
        assertEquals(201, cancelledSignTask.getCode());
        assertEquals("该审批已被其他人处理", cancelledSignTask.getMessage());
    }

    @Test
    public void rejectRollsBackCancelledOtherBranchWhenBusinessTerminalConflicts() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', business_type = 'test.leave' "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = 1)");
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES ('test.leave', 1)");
        // 单据已是 APPROVED（模拟另一条审批先通过）：本次拒绝回调异值，整个拒绝动作必须回滚。
        jdbcTemplate.update("INSERT INTO business_approval_stub_doc (business_id, status) VALUES (801, 'APPROVED')");

        Approval.StartOutcome started = businessApprovalStarter.start(new BusinessApprovalStart(
                alice, "test.leave", 801L, "biz-reject-conflict", "摘要", List.of()));
        Long processId = started.processId();
        String instanceId = started.processInstanceId();
        String firstTaskId = taskIdByKey(instanceId, "first");
        String secondTaskId = taskIdByKey(instanceId, "second");

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(processId, firstTaskId, 已拒绝)));
        assertEquals(201, conflict.getCode());

        assertEquals(审批中, processStatus(processId), "拒绝失败必须回滚状态档");
        assertEquals(1L, runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).count(),
                "拒绝失败必须回滚引擎收尾");
        assertEquals(1L, taskService.createTaskQuery().taskId(firstTaskId).count(), "拒绝任务保持活动");
        assertEquals(1L, taskService.createTaskQuery().taskId(secondTaskId).count(),
                "被取消的其他路径任务必须随事务回滚恢复");
        assertEquals(1, pending(zhangsan).getTotal());
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'REJECT'"));
        assertEquals(0L, count("SELECT COUNT(*) FROM business_approval_stub_callback_log "
                + "WHERE business_id = 801"), "回调日志行必须随动作回滚");
    }

    @Test
    public void concurrentRejectAndApproveRaceLeavesNoPendingAndWritesBusinessTerminalOnce() throws Exception {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', business_type = 'test.leave' "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = 1)");
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES ('test.leave', 1)");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 6; round++) {
                long businessId = 701L + round;
                Approval.StartOutcome started = businessApprovalStarter.start(new BusinessApprovalStart(
                        alice, "test.leave", businessId, "biz-reject-race-" + round, "摘要", List.of()));
                Long processId = started.processId();
                String instanceId = started.processInstanceId();
                String firstTaskId = taskIdByKey(instanceId, "first");
                String secondTaskId = taskIdByKey(instanceId, "second");

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<Throwable> rejectFuture = executor.submit(() -> {
                    ready.countDown();
                    awaitLatch(go);
                    try {
                        approval.approve(zhangsan, decision(processId, firstTaskId, 已拒绝));
                        return null;
                    } catch (Throwable failure) {
                        return failure;
                    }
                });
                Future<Throwable> approveFuture = executor.submit(() -> {
                    ready.countDown();
                    awaitLatch(go);
                    try {
                        approval.approve(lisi, decision(processId, secondTaskId, 1));
                        return null;
                    } catch (Throwable failure) {
                        return failure;
                    }
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS), "并发双方应同时就绪");
                go.countDown();

                Throwable rejectFailure = rejectFuture.get(10, TimeUnit.SECONDS);
                Throwable approveFailure = approveFuture.get(10, TimeUnit.SECONDS);
                assertNull(rejectFailure, "并行另一路径的通过竞态不应阻止拒绝收尾: " + rejectFailure);
                if (approveFailure != null) {
                    assertTrue(approveFailure instanceof BusinessException,
                            "后到通过应以业务失败拒绝: " + approveFailure);
                }

                assertEquals(已拒绝, processStatus(processId), "拒绝与通过竞态最终必须是整条拒绝");
                assertEquals(0L, runtimeService.createProcessInstanceQuery()
                        .processInstanceId(instanceId).count(), "无残留运行时实例");
                assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count(),
                        "无残留活动任务");
                assertEquals(0, pending(zhangsan).getTotal(), "拒绝人无残留待办");
                assertEquals(0, pending(lisi).getTotal(), "另一路径无残留待办");
                assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'REJECT'"), "拒绝账本只写一次");
                assertTrue(count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'APPROVE'") <= 1L, "先前通过决定至多保留一条");
                assertEquals(1L, count("SELECT COUNT(*) FROM business_approval_stub_callback_log "
                        + "WHERE business_id = " + businessId + " AND outcome = 'REJECTED'"),
                        "业务终态只回写一次");
                assertEquals("REJECTED", jdbcTemplate.queryForObject(
                        "SELECT status FROM business_approval_stub_doc WHERE business_id = ?",
                        String.class, businessId));
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void concurrentLastTwoApprovalsTriggerBusinessTerminalOnce() throws Exception {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', business_type = 'test.leave' "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = 1)");
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id) "
                + "VALUES ('test.leave', 1)");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 6; round++) {
                long businessId = 901L + round;
                Approval.StartOutcome started = businessApprovalStarter.start(new BusinessApprovalStart(
                        alice, "test.leave", businessId, "biz-approve-race-" + round, "摘要", List.of()));
                Long processId = started.processId();
                String instanceId = started.processInstanceId();
                String firstTaskId = taskIdByKey(instanceId, "first");
                String secondTaskId = taskIdByKey(instanceId, "second");

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<Throwable> firstFuture = executor.submit(() -> {
                    ready.countDown();
                    awaitLatch(go);
                    try {
                        approval.approve(zhangsan, decision(processId, firstTaskId, 1));
                        return null;
                    } catch (Throwable failure) {
                        return failure;
                    }
                });
                Future<Throwable> secondFuture = executor.submit(() -> {
                    ready.countDown();
                    awaitLatch(go);
                    try {
                        approval.approve(lisi, decision(processId, secondTaskId, 1));
                        return null;
                    } catch (Throwable failure) {
                        return failure;
                    }
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS), "并发双方应同时就绪");
                go.countDown();

                Throwable firstFailure = firstFuture.get(10, TimeUnit.SECONDS);
                Throwable secondFailure = secondFuture.get(10, TimeUnit.SECONDS);
                assertNull(firstFailure, "最后两人并发通过都应成功: " + firstFailure);
                assertNull(secondFailure, "最后两人并发通过都应成功: " + secondFailure);

                assertEquals(2, processStatus(processId), "全部路径通过后审批完成");
                assertEquals(0L, runtimeService.createProcessInstanceQuery()
                        .processInstanceId(instanceId).count(), "无残留运行时实例");
                assertEquals(0L, taskService.createTaskQuery().processInstanceId(instanceId).count(),
                        "无残留活动任务");
                assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'APPROVE' AND operate_user_id = 3"), "张三通过留痕一次");
                assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'APPROVE' AND operate_user_id = 4"), "李四通过留痕一次");
                assertEquals(1L, count("SELECT COUNT(*) FROM business_approval_stub_callback_log "
                        + "WHERE business_id = " + businessId + " AND outcome = 'APPROVED'"),
                        "业务终态只回写一次");
                assertEquals("APPROVED", jdbcTemplate.queryForObject(
                        "SELECT status FROM business_approval_stub_doc WHERE business_id = ?",
                        String.class, businessId));
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", e);
        }
    }

    private Long signTaskId(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_add_sign_task WHERE process_id = ? ORDER BY id LIMIT 1",
                Long.class, processId);
    }

    private String taskIdByKey(String processInstanceId, String taskDefinitionKey) {
        return taskService.createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(taskDefinitionKey)
                .singleResult()
                .getId();
    }

    private IPage<ProcessVo> pending(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user);
    }

    private IPage<ProcessVo> processed(SysUser user) {
        return approvalListReader.processed(new Page<>(1, 10), user);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? 0 : status;
    }

    private String processDescription(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId);
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private static ApprovalVo decision(Long processId, String taskId, int status) {
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(processId);
        vo.setTaskId(taskId);
        vo.setStatus(status);
        return vo;
    }

    private static AddSignVo addSignVo(String taskId, int signType, List<Long> assigneeIds) {
        AddSignVo vo = new AddSignVo();
        vo.setTaskId(taskId);
        vo.setSignType(signType);
        vo.setAssigneeIds(assigneeIds);
        return vo;
    }

    private static ProcessFormVo publishedLeaveForm() {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(1L);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"days\":1},\"formShowData\":{\"请假天数\":1}}");
        return form;
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private static byte[] parallelZip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream bpmn = ApprovalRejectionClosureContractTest.class.getClassLoader()
                     .getResourceAsStream("process/approval-parallel.bpmn20.xml");
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (bpmn == null) {
                throw new IllegalStateException("并行审批合同 BPMN 不存在");
            }
            zip.putNextEntry(new ZipEntry("approval-parallel.bpmn20.xml"));
            bpmn.transferTo(zip);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }

        @Bean
        @Primary
        public TestAttachmentObjectStore testAttachmentObjectStore() {
            return new TestAttachmentObjectStore();
        }

        @Bean
        public BusinessApprovalContractTest.StubLeaveCallback stubLeaveCallback(JdbcTemplate jdbcTemplate) {
            return new BusinessApprovalContractTest.StubLeaveCallback(jdbcTemplate);
        }
    }

    @AfterEach
    void clearFlowableEngineState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }
}
