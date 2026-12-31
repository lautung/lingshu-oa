package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.approval.TestApprovalEngine;
import com.lautung.lingshu.oa.process.mapper.OaProcessMapper;
import com.lautung.lingshu.oa.process.membership.ApprovalMembership;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import org.flowable.engine.HistoryService;
import org.junit.jupiter.api.AfterEach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 转办与加签合同（#288，ADR 0068）：前/后加签全流程（多人全通过、任一拒绝整条拒绝、
 * 前签回原处理人、后签通过记录保留、批次后再加签、加签人不能再加签）、转办可见性与
 * 再转办、成员资格六关系读/补传/动作三档矩阵、待处理三源合成与 total、候选认领并发
 * 后到者拒绝、挂起行与候选人行呈现。201 拒绝一律钉 $.message。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(com.lautung.lingshu.oa.support.TestApprovalEngineConfig.class)
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
public class ApprovalTransferAddSignContractTest {

    private static final int 审批中 = 1;
    private static final int 已拒绝 = -1;
    private static final int 已通过 = 2;
    private static final String ADD_SIGN = "ADD_SIGN";
    private static final String APPROVE = "APPROVE";
    private static final String CANDIDATE = "CANDIDATE";

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private ApprovalMembershipResolver membershipResolver;

    @Autowired
    private OaProcessMapper processMapper;

    @Autowired
    private AttachmentService attachmentService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestApprovalEngine testApprovalEngine;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    public void deployPublishedTemplateEngineDefinition() throws Exception {
        LoginUserInfoHelper.removeUserId();
        LoginUserInfoHelper.removeUsername();
        clearEngineInstances();
        testApprovalEngine.reset();
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("approvalTwoStep")
                .list()
                .forEach(definition -> repositoryService.deleteDeployment(definition.getDeploymentId(), true));
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        ProcessTemplate template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalTwoStep.zip", "application/zip", approvalTwoStepZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    @Test
    public void beforeAddSignFreezesHandlerUntilBatchPassesAndAllowsAnotherBatch() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        assertEquals(APPROVE, engineRow.getActionKind());
        assertFalse(engineRow.getSuspended());

        // 前加签：1..N 人（会签口径），原任务保持活动但冻结；复用同一次成员资格解析，只读一次引擎（#306）。
        testApprovalEngine.resetCurrentTasksCalls();
        Approval.AddSignOutcome batch =
                approval.addSign(zhangsan, processId, addSignVo(engineRow.getTaskId(), 1, List.of(4L, 5L)));
        assertEquals(1, testApprovalEngine.currentTasksCalls(), "前加签只读一次引擎");
        assertEquals(1, batch.batchNo());
        assertEquals(2, batch.signTaskIds().size());

        // 账本：ADD_SIGN 行（operator=发起人、target=加签人清单）；等待文案指向加签人。
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'ADD_SIGN' AND operate_user_id = 3 AND target_user_name = '李四、小叶'"));
        assertEquals("等待李四,小叶加签", processDescription(processId));

        // 原处理人挂起：仍在待处理、可读可补传、不可动作；详情隐藏动作面并带挂起标记。
        ProcessVo suspendedRow = pending(zhangsan).getRecords().get(0);
        assertEquals(1, pending(zhangsan).getTotal(), "挂起行保留在待处理");
        assertEquals(APPROVE, suspendedRow.getActionKind());
        assertTrue(suspendedRow.getSuspended(), "挂起标记必须下发");
        assertEquals(engineRow.getTaskId(), suspendedRow.getTaskId(), "挂起行仍是配对引擎任务");
        assertEquals("等待加签人处理", pendingStateLabel(zhangsan, processId));
        ApprovalMembership suspended = membership(zhangsan, processId);
        assertTrue(suspended.canRead());
        assertTrue(suspended.canUpload(), "挂起中的原处理人可补传");
        assertFalse(suspended.canAct(suspendedRow.getTaskId()));
        assertFalse(suspended.hasActionableTask());
        assertEquals(Boolean.FALSE, show(zhangsan, processId).get("isApprove"), "挂起行详情无动作面");
        BusinessException frozenAct = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(suspendedRow, 1)));
        assertEquals(403, frozenAct.getCode());
        BusinessException frozenTransfer = assertThrows(BusinessException.class,
                () -> approval.transfer(zhangsan, processId, transferVo(engineRow.getTaskId(), 5L)));
        assertEquals(201, frozenTransfer.getCode());
        assertEquals("加签处理中，暂不能转办", frozenTransfer.getMessage());

        // 加签人行：actionKind=ADD_SIGN，taskId 是加签任务 id，正常可动作。
        ProcessVo lisiRow = pending(lisi).getRecords().get(0);
        assertEquals(ADD_SIGN, lisiRow.getActionKind());
        assertEquals(ProcessApprovalSupport.signTaskId(batch.signTaskIds().get(0)), lisiRow.getTaskId());
        assertFalse(lisiRow.getSuspended());
        // 加签人不能再加签（没有可动作引擎任务）。
        BusinessException signerAddSign = assertThrows(BusinessException.class,
                () -> approval.addSign(lisi, processId, addSignVo(lisiRow.getTaskId(), 1, List.of(5L))));
        assertEquals(201, signerAddSign.getCode());
        assertEquals("只有当前处理人可以加签", signerAddSign.getMessage());
        // 同一批次进行中不能再加签（发起人被挂起挡住；批次判定显式断言：1..N 个未决行并行）。
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_add_sign_task "
                + "WHERE engine_task_id = '" + engineRow.getTaskId() + "' AND status = 'PENDING'"));

        // 多人全通过前：批次未收口（李四通过后小叶仍在）。
        approval.approve(lisi, decision(lisiRow, 1));
        assertEquals(1, processed(lisi).getTotal(), "加签通过是处理，进已处理白名单");
        assertTrue(pending(zhangsan).getRecords().get(0).getSuspended(), "批次未收口前原处理人仍挂起");

        // 小叶通过 → 批次收口：解挂回原处理人，等待文案复原。
        approval.approve(eve, decision(pending(eve).getRecords().get(0), 1));
        ProcessVo restoredRow = pending(zhangsan).getRecords().get(0);
        assertFalse(restoredRow.getSuspended(), "加签人全部通过后原任务解挂");
        assertEquals("等待张三审批", processDescription(processId));
        assertTrue(membership(zhangsan, processId).canAct(restoredRow.getTaskId()));

        // 回到原处理人后可再来一批（批次号递增），再走一遍全通过。
        Approval.AddSignOutcome secondBatch =
                approval.addSign(zhangsan, processId, addSignVo(restoredRow.getTaskId(), 1, List.of(4L)));
        assertEquals(2, secondBatch.batchNo(), "前加签回原处理人后可再来一批");
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        assertFalse(pending(zhangsan).getRecords().get(0).getSuspended());

        // 原处理人回待处理并可动作：通过进二审，二审通过整条完成。
        approval.approve(zhangsan, decision(pending(zhangsan).getRecords().get(0), 1));
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        assertEquals(已通过, processStatus(processId));
        assertEquals(0, pending(zhangsan).getTotal());
        assertEquals(0, pending(lisi).getTotal());
    }

    @Test
    public void afterAddSignRecordsApprovalAndCompletesTheNodeOnlyAfterBatchPasses() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        String instanceId = engineRow.getProcessInstanceId();

        testApprovalEngine.resetCurrentTasksCalls();
        approval.addSign(zhangsan, processId, addSignVo(engineRow.getTaskId(), 2, List.of(4L, 5L)));
        assertEquals(1, testApprovalEngine.currentTasksCalls(), "后加签只读一次引擎");

        // 后加签：原处理人的通过先记账（APPROVE 账本行进已处理白名单），引擎任务不完成。
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'APPROVE' AND operate_user_id = 3 AND description = '已通过'"));
        assertEquals(1, processed(zhangsan).getTotal(), "已记账的通过进已处理");
        assertEquals(审批中, processStatus(processId));
        assertEquals(0, approvalListReader.pending(new Page<>(1, 10), zhangsan).getTotal(),
                "后加签原处理人通过后不再进待处理");
        assertEquals(1, taskService.createTaskQuery()
                .processInstanceId(instanceId).taskAssignee("zhangsan").count(),
                "引擎任务未完成，仍在原处理人名下");
        assertEquals("等待李四,小叶加签", processDescription(processId));

        // 批次未收口：加签人逐个通过，节点不前移。
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        approval.approve(eve, decision(pending(eve).getRecords().get(0), 1));
        // 加签人全部通过 → 用已记账的通过完成当前节点进入下一节点（二审 lisi）。
        assertEquals("等待李四审批", processDescription(processId));
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(0, pending(zhangsan).getTotal());

        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        assertEquals(已通过, processStatus(processId));
    }

    @Test
    public void afterAddSignBatchSettleReadsCurrentTasksOnce() {
        // #301：批次收口在 complete 之后取下一任务，等待文案复用同一份快照，只读一次。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        approval.addSign(zhangsan, processId, addSignVo(row.getTaskId(), 2, List.of(4L)));

        // 加签人通过 → 批次收口，complete 后进入二审；这一步是 settleBatchIfComplete 的 AFTER 分支。
        testApprovalEngine.resetCurrentTasksCalls();
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));

        assertEquals("等待李四审批", processDescription(processId));
        assertEquals(1, testApprovalEngine.currentTasksCalls(), "后加签收口只读一次引擎");
    }

    @Test
    public void anySignerRejectionRejectsWholeApprovalAndDestroysRemainingSignTasks() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        // 后加签 + 拒绝：原处理人已记账的通过保留。
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo first = pending(zhangsan).getRecords().get(0);
        Long firstProcessId = first.getId();
        approval.addSign(zhangsan, firstProcessId, addSignVo(first.getTaskId(), 2, List.of(4L, 5L)));
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), -1));

        assertEquals(已拒绝, processStatus(firstProcessId), "任一加签人拒绝即整条审批拒绝");
        assertEquals("审批完成（拒绝）", processDescription(firstProcessId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + firstProcessId
                + " AND action_type = 'APPROVE' AND operate_user_id = 3"), "后加签原处理人已记账的通过保留");
        assertEquals(0, pending(eve).getTotal(), "剩余加签任务销毁，不进任何人待处理");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + firstProcessId + " AND status = 'PENDING'"));

        // 前加签 + 拒绝：配对引擎任务走 rejectToEnd，整条拒绝。
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo second = pending(zhangsan).getRecords().get(0);
        Long secondProcessId = second.getId();
        approval.addSign(zhangsan, secondProcessId, addSignVo(second.getTaskId(), 1, List.of(4L, 5L)));
        approval.approve(eve, decision(pending(eve).getRecords().get(0), -1));
        assertEquals(已拒绝, processStatus(secondProcessId));
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(0, pending(zhangsan).getTotal());
        // 时间线（从留下拒绝记录的加签人读）：最后一行是 REJECT，加签记录仍在。
        List<String> timeline = recordDescriptions(eve, secondProcessId);
        assertEquals("已拒绝", timeline.get(timeline.size() - 1));
        assertTrue(timeline.contains("已加签"));
        // 加签发起人（账本 ADD_SIGN）保留只读：能看详情与附件、不能补传不能动作（ADR 0011 修订）。
        assertNotNull(show(zhangsan, secondProcessId).get("process"), "加签发起人能看详情");
        assertFalse(attachmentService.listForProcess(zhangsan, secondProcessId).canUpload(),
                "加签发起人不能补传");
        ApprovalMembership initiator = membership(zhangsan, secondProcessId);
        assertTrue(initiator.isAddSignInitiator());
        assertTrue(initiator.canRead());
        assertFalse(initiator.canUpload());
        assertFalse(initiator.canAct(second.getTaskId()));
        BusinessException initiatorReadOnly = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(second, -1)));
        assertEquals(403, initiatorReadOnly.getCode());
    }

    @Test
    public void addSignAndTransferRefusalsAreNamedAndNeverWrite() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String taskId = row.getTaskId();

        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(3L))),
                "不能加签给自己");
        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(2L))),
                "不能加签给申请人");
        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(999L))),
                "加签人不存在或已停用");
        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 0, List.of(4L))),
                "加签类型只能为 1（前加签）或 2（后加签）");
        assertNamed201(() -> approval.transfer(zhangsan, processId, transferVo(taskId, 3L)), "不能转办给自己");
        assertNamed201(() -> approval.transfer(zhangsan, processId, transferVo(taskId, 2L)), "不能转办给申请人");
        assertNamed201(() -> approval.transfer(zhangsan, processId, transferVo(taskId, 999L)), "转办目标不存在或已停用");
        assertNamed201(() -> approval.transfer(alice, processId, transferVo(taskId, 5L)), "只有当前处理人可以转办");
        assertNamed201(() -> approval.addSign(alice, processId, addSignVo(taskId, 1, List.of(4L))),
                "只有当前处理人可以加签");
        assertNamed201(() -> approval.transfer(zhangsan, 4321L, transferVo(taskId, 5L)), "审批不存在");

        // 非审批中：终态后整条不可转办/加签。
        approval.approve(zhangsan, decision(pending(zhangsan).getRecords().get(0), -1));
        assertNamed201(() -> approval.transfer(zhangsan, processId, transferVo(taskId, 5L)), "只有审批中的审批可以转办");
        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(4L))),
                "只有审批中的审批可以加签");

        // 全部拒绝路径零写入：无加签任务、无 TRANSFER 账本、无状态档变化。
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = " + processId));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'TRANSFER'"));
        assertEquals(已拒绝, processStatus(processId));
    }

    @Test
    public void transferMovesApprovalPermanentlyAndKeepsOriginalHandlerReadOnly() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();

        testApprovalEngine.resetCurrentTasksCalls();
        approval.transfer(zhangsan, processId, transferVo(engineRow.getTaskId(), 5L));
        assertEquals(2, testApprovalEngine.currentTasksCalls(), "转办写前鉴权 1 次 + 写后等待文案 1 次");
        assertEquals(1, testApprovalEngine.currentTasksCallsAtEngineWrite(), "转办鉴权读必须在引擎改派之前");

        // 账本与文案：TRANSFER 行 target=目标；等待文案指向新处理人。
        Map<String, Object> transferRow = jdbcTemplate.queryForMap(
                "SELECT operate_user_id, target_user_id, target_user_name, description FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'TRANSFER'", processId);
        assertEquals(3L, ((Number) transferRow.get("operate_user_id")).longValue());
        assertEquals(5L, ((Number) transferRow.get("target_user_id")).longValue());
        assertEquals("小叶", transferRow.get("target_user_name"));
        assertEquals("已转办", transferRow.get("description"));
        assertEquals("等待小叶审批", processDescription(processId));
        assertEquals(审批中, processStatus(processId), "转办不改变审批状态");

        // 原处理人成为转办经手人：只读（能看详情与附件、不能处理不能补传）。
        assertNotNull(show(zhangsan, processId).get("process"), "转办经手人能看详情");
        assertFalse(attachmentService.listForProcess(zhangsan, processId).canUpload(), "转办经手人不能补传");
        assertTrue(attachmentService.listForProcess(zhangsan, processId).attachments().isEmpty());
        assertEquals(0, pending(zhangsan).getTotal(), "转办经手人不再有待处理行");
        ApprovalMembership handler = membership(zhangsan, processId);
        assertTrue(handler.isTransferHandler());
        assertTrue(handler.canRead());
        assertFalse(handler.canUpload());
        assertFalse(handler.canAct(engineRow.getTaskId()));
        BusinessException readOnly = assertThrows(BusinessException.class,
                () -> approval.approve(zhangsan, decision(engineRow, 1)));
        assertEquals(403, readOnly.getCode());

        // 目标成为当前处理人：可动作。
        ProcessVo eveRow = pending(eve).getRecords().get(0);
        assertEquals(APPROVE, eveRow.getActionKind());
        assertEquals(eveRow.getTaskId(), pending(eve).getRecords().get(0).getTaskId());

        // 可再次转办（不设转回与接受态）：小叶转给李四，李四处理后整条继续。
        approval.transfer(eve, processId, transferVo(eveRow.getTaskId(), 4L));
        assertEquals("等待李四审批", processDescription(processId));
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'TRANSFER'"));
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        assertEquals(已通过, processStatus(processId));
    }

    @Test
    public void membershipRelationMatrixCoversReadUploadAct() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");
        SysUser ccReader = user(6L, "cc-reader", "抄送阅读人");
        approval.startUp(alice, publishedLeaveForm());
        Long processId = pending(zhangsan).getRecords().get(0).getId();
        String engineTaskId = pending(zhangsan).getRecords().get(0).getTaskId();
        jdbcTemplate.update(
                "INSERT INTO oa_process_cc (process_id, user_id, source_type, source_key, is_deleted) "
                        + "VALUES (?, 6, 'START', ?, 0)", processId, String.valueOf(processId));

        // 申请人：读/补传 ✓，动作 ✗。当前处理人（assignee）：三档全 ✓。
        assertMatrix(membership(alice, processId), true, false);
        assertMatrix(membership(zhangsan, processId), true, true);

        // 前加签挂起的原处理人：读/补传 ✓、动作 ✗（不可动作标记）。
        approval.addSign(zhangsan, processId, addSignVo(engineTaskId, 1, List.of(5L)));
        ApprovalMembership suspendedHandler = membership(zhangsan, processId);
        assertMatrix(suspendedHandler, true, false);
        assertTrue(suspendedHandler.isSuspended());
        // 加签人：读/补传 ✓、动作只对加签任务 id。
        ApprovalMembership signAssignee = membership(eve, processId);
        assertMatrix(signAssignee, true, true);
        assertTrue(signAssignee.canAct(pending(eve).getRecords().get(0).getTaskId()));
        assertFalse(signAssignee.canAct(engineTaskId), "加签人对配对引擎任务不可动作");

        // 批次收口后原处理人通过进二审；历史处理人（账本 APPROVE）只读。
        approval.approve(eve, decision(pending(eve).getRecords().get(0), 1));
        approval.approve(zhangsan, decision(pending(zhangsan).getRecords().get(0), 1));
        ApprovalMembership pastApprover = membership(zhangsan, processId);
        assertTrue(pastApprover.isPastApprover());
        assertMatrix(pastApprover, false, false);

        // 转办经手人（账本 TRANSFER 推导）：只读。
        approval.transfer(lisi, processId, transferVo(pending(lisi).getRecords().get(0).getTaskId(), 5L));
        ApprovalMembership transferHandler = membership(lisi, processId);
        assertTrue(transferHandler.isTransferHandler());
        assertMatrix(transferHandler, false, false);
        // 抄送人：只读。局外人：连详情都不可读（canRead=false 的行为面）。
        assertMatrix(membership(ccReader, processId), false, false);
        SysUser outsider = user(9L, "outsider", "局外人");
        BusinessException invisible = assertThrows(BusinessException.class,
                () -> approval.show(outsider, processId));
        assertEquals(403, invisible.getCode());
    }

    @Test
    public void assignedTaskCandidateIsNotHandlerAndCannotReadOrAct() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        String taskId = engineRow.getTaskId();
        // 引擎任务已有 assignee 时仍存在的候选链接（认领后/转办后会出现）：候选人不再是处理人。
        taskService.addUserIdentityLink(taskId, "lisi", IdentityLinkType.CANDIDATE);

        Process process = processMapper.selectById(processId);
        ApprovalMembership candidate = membershipResolver.resolve(lisi, process);
        assertFalse(candidate.isCurrentApprover(), "已指派任务的候选人不算当前处理人");
        assertFalse(candidate.canAct(taskId));
        assertFalse(candidate.hasActionableTask());
        assertFalse(candidate.canRead(), "已指派任务的候选人不具备成员资格");
        assertNull(approvalListReader.pendingRow(lisi, process), "候选人不产生待处理行");
        assertEquals(0, pending(lisi).getTotal(), "候选人不进待处理列表");
        BusinessException invisible = assertThrows(BusinessException.class,
                () -> approval.show(lisi, processId));
        assertEquals(403, invisible.getCode());
        assertEquals("等待张三审批", processDescription(processId), "责任人只含实际 assignee");
    }

    @Test
    public void oldCandidateOfTransferredTaskCannotActAfterTransfer() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        String taskId = engineRow.getTaskId();
        taskService.addUserIdentityLink(taskId, "lisi", IdentityLinkType.CANDIDATE);

        approval.transfer(zhangsan, processId, transferVo(taskId, 5L));

        // 转办后任务已有新 assignee：原候选人不能处理、不能读、没有待处理行。
        BusinessException refused = assertThrows(BusinessException.class,
                () -> approval.approve(lisi, decision(engineRow, 1)));
        assertEquals(403, refused.getCode(), "转办后原候选人不能再处理");
        Process process = processMapper.selectById(processId);
        ApprovalMembership oldCandidate = membershipResolver.resolve(lisi, process);
        assertFalse(oldCandidate.isCurrentApprover());
        assertFalse(oldCandidate.canAct(taskId));
        assertFalse(oldCandidate.hasActionableTask());
        assertNull(approvalListReader.pendingRow(lisi, process));
        assertEquals(0, pending(lisi).getTotal());
        assertEquals(1, pending(eve).getTotal());
        assertEquals(APPROVE, pending(eve).getRecords().get(0).getActionKind());
        assertEquals("等待小叶审批", processDescription(processId), "转办后责任人只含新 assignee");
        assertEquals(审批中, processStatus(processId));
    }

    @Test
    public void pendingSynthesisCoversThreeSourcesTotalsAndUrgeMarks() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        // 审批 A：引擎 assignee 行（第一源）+ 催办标记（process 级判定，24h 窗口）。
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        assertFalse(pending(zhangsan).getRecords().get(0).getUrged());
        approval.urge(alice, processId);
        assertTrue(pending(zhangsan).getRecords().get(0).getUrged());
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'URGE'"));

        // 审批 B：引擎候选人行（第二源）。认领前候选人与 assignee 同查（处理即认领）；
        // 催办标记不跨审批（process 级）。
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo secondEngineRow = pending(zhangsan).getRecords().stream()
                .filter(row -> !row.getId().equals(processId)).findFirst().orElseThrow();
        Long secondProcessId = secondEngineRow.getId();
        taskService.unclaim(secondEngineRow.getTaskId());
        taskService.addUserIdentityLink(secondEngineRow.getTaskId(), "lisi", IdentityLinkType.CANDIDATE);
        taskService.addUserIdentityLink(secondEngineRow.getTaskId(), "eve", IdentityLinkType.CANDIDATE);
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(CANDIDATE, pending(lisi).getRecords().get(0).getActionKind());
        assertFalse(pending(lisi).getRecords().get(0).getUrged(), "催办标记不跨审批");
        assertEquals("候选人之一，处理即认领", pendingStateLabel(lisi, secondProcessId));

        // 第三源加签：原处理人认领后前加签 → 挂起行（APPROVE+suspended）；候选人行随认领消失，
        // 加签行接管李四的待处理（每人每审批一行）。
        taskService.claim(secondEngineRow.getTaskId(), "zhangsan");
        approval.addSign(zhangsan, secondProcessId, addSignVo(secondEngineRow.getTaskId(), 1, List.of(4L)));
        ProcessVo suspendedRow = pending(zhangsan).getRecords().stream()
                .filter(row -> row.getId().equals(secondProcessId)).findFirst().orElseThrow();
        assertTrue(suspendedRow.getSuspended());
        assertEquals(APPROVE, suspendedRow.getActionKind());
        assertEquals("等待加签人处理", pendingStateLabel(zhangsan, secondProcessId));
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(ADD_SIGN, pending(lisi).getRecords().get(0).getActionKind());
        assertNotEquals(secondEngineRow.getTaskId(), pending(lisi).getRecords().get(0).getTaskId());

        // total 按合成行数：zhangsan 两个审批各一行（A 行带催办标记、B 行挂起）。
        assertEquals(2, pending(zhangsan).getTotal());
    }

    @Test
    public void urgeTargetsIncludePendingAddSignAssignees() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        // 前加签批次进行中：加签人 eve 属当前处理人（ADR 0068「对象是当前全部处理人」），
        // 催办对象在引擎 assignee/候选人之外必须补上 PENDING 加签任务的加签人。
        approval.addSign(zhangsan, processId, addSignVo(engineRow.getTaskId(), 1, List.of(5L)));

        approval.urge(alice, processId);

        String targets = jdbcTemplate.queryForObject(
                "SELECT target_user_name FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'URGE'", String.class, processId);
        assertTrue(targets.contains("张三"), "引擎 assignee 在催办对象里：" + targets);
        assertTrue(targets.contains("小叶"), "PENDING 加签任务的加签人在催办对象里：" + targets);
    }

    @Test
    public void urgeTargetsExcludeAfterBatchOriginalHandler() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        // 后加签：原处理人的通过已记账，引擎任务仍活动等加签人。催办对象等于待处理名单，
        // 已无可动作面的原处理人不再被催（ADR 0076）。
        approval.addSign(zhangsan, processId, addSignVo(row.getTaskId(), 2, List.of(4L)));

        approval.urge(alice, processId);

        String targets = jdbcTemplate.queryForObject(
                "SELECT target_user_name FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'URGE'", String.class, processId);
        assertEquals("李四", targets, "AFTER 批次的原处理人已记账通过，不再出现在催办对象里");
    }

    @Test
    public void candidateClaimsConcurrentlyAndLatecomerIsRefused() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan()).getRecords().get(0);
        // 认领前：候选人与 assignee 同查——先到者处理即认领，后到者被拒（并发面由
        // ApprovalContractTest 的 complete 屏障用例钉 201；此处钉认领后资格面的拒绝）。
        taskService.unclaim(engineRow.getTaskId());
        taskService.addUserIdentityLink(engineRow.getTaskId(), "lisi", IdentityLinkType.CANDIDATE);
        taskService.addUserIdentityLink(engineRow.getTaskId(), "eve", IdentityLinkType.CANDIDATE);
        assertEquals(1, pending(lisi).getTotal());
        assertEquals(1, pending(eve).getTotal());

        approval.approve(lisi, decision(pending(lisi).getRecords().get(0), 1));
        BusinessException latecomer = assertThrows(BusinessException.class,
                () -> approval.approve(eve, decision(engineRow, 1)));
        assertEquals(403, latecomer.getCode(), "后到者已不是当前处理人（任务被认领并处理）");
        assertEquals(0, pending(eve).getTotal(), "二审是 lisi，eve 的候选行随认领消失");
    }

    @Test
    public void httpActionEnvelopesPinRefusalMessagesAndSignTaskApproves() throws Exception {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String engineTaskId = row.getTaskId();
        String aliceToken = loginToken("alice");
        String zhangsanToken = loginToken("zhangsan");
        String lisiToken = loginToken("lisi");

        // 选人端点：启用用户、排除申请人；登录即可（不挂页面 gate）。
        mockMvc.perform(get("/admin/process/actionTargets/" + processId).header("token", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(5))
                .andExpect(jsonPath("$.data[?(@.id == 2)]").isEmpty());

        // 加签（前加签李四）后，加签任务 id 走同一 approve 端点；重复提交命名拒绝。
        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"signType\":1,\"assigneeIds\":[4]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/process/addSign/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"signType\":3,\"assigneeIds\":[4]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("加签处理中，暂不能加签"));
        String signTaskId = pending(lisi).getRecords().get(0).getTaskId();
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + signTaskId
                                + "\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + signTaskId
                                + "\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该审批已被其他人处理"));

        // 转办：目标非法 201 钉 $.message；合法转办后原处理人 201。
        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"targetUserId\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("不能转办给申请人"));
        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"targetUserId\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/process/transfer/" + processId)
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + engineTaskId + "\",\"targetUserId\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有当前处理人可以转办"));
    }

    @Test
    public void concurrentAddSignWaitsOnProcessRowLockAndRefusesSecondBatch() throws Exception {
        // #302：第一次加签持 oa_process 行锁尚未提交时，并发到达的第二次加签（不同类型与加签人）
        // 必须等待行锁释放，随后读到已有未决批次并按 201 命名拒绝，不得写出双批次或重复账本。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        String engineTaskId = engineRow.getTaskId();

        CountDownLatch firstAddSignDone = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch competitorStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<Approval.AddSignOutcome> first = executor.submit(() -> transaction.execute(status -> {
            Approval.AddSignOutcome outcome = approval.addSign(zhangsan, processId, addSignVo(engineTaskId, 1, List.of(4L)));
            firstAddSignDone.countDown();
            awaitLatch(allowCommit);
            return outcome;
        }));
        Future<Approval.AddSignOutcome> second;
        try {
            assertTrue(firstAddSignDone.await(10, TimeUnit.SECONDS));
            second = executor.submit(() -> {
                competitorStarted.countDown();
                return approval.addSign(zhangsan, processId, addSignVo(engineTaskId, 2, List.of(5L)));
            });
            assertTrue(competitorStarted.await(10, TimeUnit.SECONDS));
            String waiting = ConcurrencyContractSupport.awaitBlockedStatement(
                    jdbcTemplate, "oa_process", "并发第二次加签");
            assertTrue(waiting.toUpperCase(Locale.ROOT).contains("FOR UPDATE"),
                    "并发第二次加签必须阻塞在 oa_process 行锁上，直到第一次提交: " + waiting);
            allowCommit.countDown();

            Approval.AddSignOutcome won = first.get(10, TimeUnit.SECONDS);
            assertEquals(1, won.batchNo());
            assertEquals(1, won.signTaskIds().size());

            ExecutionException refused = assertThrows(ExecutionException.class,
                    () -> second.get(10, TimeUnit.SECONDS));
            assertNamed201Cause(refused, "加签处理中，暂不能加签");
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }

        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task "
                + "WHERE engine_task_id = '" + engineTaskId + "' AND status = 'PENDING'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task "
                + "WHERE engine_task_id = '" + engineTaskId
                + "' AND status = 'PENDING' AND sign_type = 'BEFORE' AND batch_no = 1 AND assignee_id = 4"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'ADD_SIGN'"));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'APPROVE'"), "被拒的后加签不得写入 APPROVE 账本行");
        assertEquals("等待李四加签", processDescription(processId), "等待文案不得被失败的并发请求覆盖");
    }

    @Test
    public void multiThreadedConcurrentAddSignAcrossCandidatesAndMixedTypesAllowsOnlyOneBatch() throws Exception {
        // #302：同任务多候选人、同/不同加签人、BEFORE/AFTER 混合多线程并发发起加签，
        // 仅允许一个批次成功创建，其余全部收到 201「加签处理中，暂不能加签」，账本与描述无重复覆盖。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo engineRow = pending(zhangsan).getRecords().get(0);
        Long processId = engineRow.getId();
        String engineTaskId = engineRow.getTaskId();
        taskService.unclaim(engineTaskId);
        taskService.addUserIdentityLink(engineTaskId, "zhangsan", IdentityLinkType.CANDIDATE);
        taskService.addUserIdentityLink(engineTaskId, "lisi", IdentityLinkType.CANDIDATE);

        record Attempt(SysUser actor, int signType, List<Long> assignees, String expectedDescription) {
        }
        List<Attempt> attempts = List.of(
                new Attempt(zhangsan, 1, List.of(5L), "等待小叶加签"),
                new Attempt(zhangsan, 2, List.of(6L), "等待抄送阅读人加签"),
                new Attempt(lisi, 1, List.of(5L, 6L), "等待小叶,抄送阅读人加签"),
                new Attempt(lisi, 2, List.of(5L), "等待小叶加签"));

        List<Callable<Approval.AddSignOutcome>> tasks = attempts.stream()
                .<Callable<Approval.AddSignOutcome>>map(attempt -> () -> approval.addSign(
                        attempt.actor(), processId, addSignVo(engineTaskId, attempt.signType(), attempt.assignees())))
                .toList();
        List<ConcurrentResult<Approval.AddSignOutcome>> results = runConcurrently(tasks);

        Attempt winner = null;
        Approval.AddSignOutcome wonOutcome = null;
        int refusedCount = 0;
        for (int i = 0; i < attempts.size(); i++) {
            ConcurrentResult<Approval.AddSignOutcome> result = results.get(i);
            if (result.failure() == null) {
                assertNull(wonOutcome, "并发加签只允许成功一次");
                winner = attempts.get(i);
                wonOutcome = result.value();
            } else {
                assertNamed201Failure(result.failure(), "加签处理中，暂不能加签");
                refusedCount++;
            }
        }
        assertNotNull(winner, "必须有且仅有一个并发加签胜出");
        assertEquals(attempts.size() - 1, refusedCount);
        assertEquals(1, wonOutcome.batchNo());
        assertEquals(winner.assignees().size(), wonOutcome.signTaskIds().size());

        String expectedType = winner.signType() == 1 ? "BEFORE" : "AFTER";
        assertEquals(1L, count("SELECT COUNT(DISTINCT batch_no) FROM oa_process_add_sign_task "
                + "WHERE engine_task_id = '" + engineTaskId + "' AND status = 'PENDING'"));
        assertEquals(1L, count("SELECT COUNT(DISTINCT sign_type) FROM oa_process_add_sign_task "
                + "WHERE engine_task_id = '" + engineTaskId + "' AND status = 'PENDING'"));
        assertEquals((long) winner.assignees().size(),
                count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE engine_task_id = '"
                        + engineTaskId + "' AND status = 'PENDING' AND sign_type = '" + expectedType + "'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'ADD_SIGN'"));
        assertEquals(winner.signType() == 2 ? 1L : 0L,
                count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                        + " AND action_type = 'APPROVE'"));
        assertEquals(winner.expectedDescription(), processDescription(processId));
    }

    @Test
    public void concurrentSignTaskSettlementDoesNotDeadlockAndSettlesOnce() throws Exception {
        // #302：多人后加签最后两人并发通过，approveSignTask 按 oa_process -> oa_process_add_sign_task
        // 统一锁序串行收口，不死锁、不重复 complete、节点正常前移。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");
        SysUser eve = user(5L, "eve", "小叶");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        approval.addSign(zhangsan, processId, addSignVo(row.getTaskId(), 2, List.of(4L, 5L)));
        ProcessVo lisiRow = pending(lisi).getRecords().get(0);
        ProcessVo eveRow = pending(eve).getRecords().get(0);

        List<ConcurrentResult<Approval.DecisionOutcome>> results = runConcurrently(List.of(
                () -> approval.approve(lisi, decision(lisiRow, 1)),
                () -> approval.approve(eve, decision(eveRow, 1))));
        for (ConcurrentResult<Approval.DecisionOutcome> result : results) {
            assertNull(result.failure(), "并发收口不应失败: " + result.failure());
        }

        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'PENDING'"));
        assertEquals(2L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'APPROVED'"));
        assertEquals(3L, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = "
                + processId + " AND action_type = 'APPROVE'"));
        assertEquals("等待李四审批", processDescription(processId));
        assertEquals(1, pending(lisi).getTotal());
    }

    @Test
    public void concurrentWithdrawAndApproveSignTaskDoNotDeadlockAndAgreeOnTerminalState() throws Exception {
        // #302（F1 回归）：申请人撤回与加签人拒绝并发，双方首条 SQL 均锁 oa_process 主行，
        // 统一 oa_process -> 其余表锁序；不得出现 ACT_RU_* <-> oa_process 反向锁环死锁，
        // 恰好一方落终态，另一方收到命名 201 拒绝。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        approval.addSign(zhangsan, processId, addSignVo(row.getTaskId(), 1, List.of(4L)));
        ProcessVo lisiRow = pending(lisi).getRecords().get(0);

        List<ConcurrentResult<String>> results = runConcurrently(List.of(
                () -> {
                    approval.withdraw(alice, processId);
                    return "WITHDRAW_OK";
                },
                () -> {
                    approval.approve(lisi, decision(lisiRow, -1));
                    return "REJECT_OK";
                }));
        ConcurrentResult<String> withdrawResult = results.get(0);
        ConcurrentResult<String> rejectResult = results.get(1);

        boolean withdrawWon = withdrawResult.failure() == null && rejectResult.failure() != null;
        boolean rejectWon = rejectResult.failure() == null && withdrawResult.failure() != null;
        assertTrue(withdrawWon ^ rejectWon,
                "撤回与加签拒绝必须恰好一方成功、另一方拒绝；withdraw=" + withdrawResult + ", reject=" + rejectResult);
        Throwable loser = withdrawWon ? rejectResult.failure() : withdrawResult.failure();
        assertTrue(loser instanceof BusinessException && ((BusinessException) loser).getCode() == 201,
                "后到者应收到 201 命名拒绝，实际: " + loser);
        assertEquals(withdrawWon ? -2 : -1, processStatus(processId));
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND status = 'PENDING'"));
    }

    @Test
    public void concurrentApproveEngineTaskAndWithdrawDoNotDeadlockAndAgreeOnOutcome() throws Exception {
        // #302：引擎任务审批与申请人撤回并发，双方首条 SQL 均锁 oa_process 主行，
        // 消除 ACT_RU_* <-> oa_process 反向锁环死锁；恰好一方成功，另一方被业务拒绝。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo zhangsanRow = pending(zhangsan).getRecords().get(0);
        Long processId = zhangsanRow.getId();

        List<ConcurrentResult<String>> results = runConcurrently(List.of(
                () -> {
                    approval.approve(zhangsan, decision(zhangsanRow, -1));
                    return "APPROVE_REJECT_OK";
                },
                () -> {
                    approval.withdraw(alice, processId);
                    return "WITHDRAW_OK";
                }));
        ConcurrentResult<String> approveResult = results.get(0);
        ConcurrentResult<String> withdrawResult = results.get(1);

        boolean approveWon = approveResult.failure() == null && withdrawResult.failure() != null;
        boolean withdrawWon = withdrawResult.failure() == null && approveResult.failure() != null;
        assertTrue(approveWon ^ withdrawWon,
                "引擎审批与撤回必须恰好一方成功、另一方拒绝；approve=" + approveResult + ", withdraw=" + withdrawResult);
        Throwable loser = approveWon ? withdrawResult.failure() : approveResult.failure();
        assertTrue(loser instanceof BusinessException, "后到者应收到业务拒绝，实际: " + loser);
        assertEquals(approveWon ? -1 : -2, processStatus(processId));
    }

    @Test
    public void concurrentTransferAndAddSignSerializeOnProcessRowLock() throws Exception {
        // #302（F3 回归）：转办与加签并发，双方首条 SQL 均锁 oa_process 主行，
        // 恰好一方成功，另一方被串行阻塞并在锁释放后按命名 201 拒绝。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String taskId = row.getTaskId();

        List<ConcurrentResult<String>> results = runConcurrently(List.of(
                () -> {
                    approval.transfer(zhangsan, processId, transferVo(taskId, 5L));
                    return "TRANSFER_OK";
                },
                () -> {
                    approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(4L)));
                    return "ADD_SIGN_OK";
                }));
        ConcurrentResult<String> transferResult = results.get(0);
        ConcurrentResult<String> addSignResult = results.get(1);

        boolean transferWon = transferResult.failure() == null && addSignResult.failure() != null;
        boolean addSignWon = addSignResult.failure() == null && transferResult.failure() != null;
        assertTrue(transferWon ^ addSignWon,
                "转办与加签必须恰好一方成功、另一方拒绝；transfer=" + transferResult + ", addSign=" + addSignResult);
        if (transferWon) {
            assertNamed201Failure(addSignResult.failure(), "只有当前处理人可以加签");
        } else {
            assertNamed201Failure(transferResult.failure(), "加签处理中，暂不能转办");
        }
    }

    private record ConcurrentResult<T>(T value, Throwable failure) {
    }

    private static <T> List<ConcurrentResult<T>> runConcurrently(List<Callable<T>> tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        List<Future<ConcurrentResult<T>>> futures = new ArrayList<>(tasks.size());
        try {
            for (Callable<T> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    awaitLatch(start);
                    try {
                        return new ConcurrentResult<>(task.call(), null);
                    } catch (Throwable failure) {
                        return new ConcurrentResult<>(null, failure);
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<ConcurrentResult<T>> results = new ArrayList<>(tasks.size());
            for (Future<ConcurrentResult<T>> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private static void assertNamed201Failure(Throwable failure, String expectedMessage) {
        assertTrue(failure instanceof BusinessException, "并发失败应为业务拒绝，实际: " + failure);
        BusinessException refused = (BusinessException) failure;
        assertEquals(201, refused.getCode());
        assertEquals(expectedMessage, refused.getMessage());
    }

    @Test
    public void addSignRejectsTooManyAssigneesWithoutWriting() {
        // #302（F4 回归）：单次加签超过 MAX_ASSIGNEES 人，入参阶段即 201 拒绝，零写入。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String taskId = row.getTaskId();
        List<Long> tooMany = new java.util.ArrayList<>();
        for (long id = 100L; id <= 100L + AddSignVo.MAX_ASSIGNEES; id++) {
            tooMany.add(id);
        }

        assertNamed201(
                () -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, tooMany)),
                "单次加签人数不能超过" + AddSignVo.MAX_ASSIGNEES + "人");
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = " + processId));
    }

    @Test
    public void softDeletedProcessIsRefusedByLockedAddSignAndApprove() {
        // #302（存活过滤回归）：oa_process.is_deleted = 1 时，selectByIdForUpdate 必须过滤，
        // addSign 返回 201「审批不存在」，加签路径 approve 返回 403。
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String taskId = row.getTaskId();
        approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(4L)));
        ProcessVo lisiRow = pending(lisi).getRecords().get(0);
        jdbcTemplate.update("UPDATE oa_process SET is_deleted = 1 WHERE id = ?", processId);

        assertNamed201(() -> approval.addSign(zhangsan, processId, addSignVo(taskId, 1, List.of(5L))), "审批不存在");
        BusinessException approveRefused = assertThrows(BusinessException.class,
                () -> approval.approve(lisi, decision(lisiRow, 1)));
        assertEquals(403, approveRefused.getCode());
    }

    @Test
    public void addSignSupportsUpToFiftyAssigneesWithTwentyCharNames() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        approval.startUp(alice, publishedLeaveForm());
        ProcessVo row = pending(zhangsan).getRecords().get(0);
        Long processId = row.getId();
        String taskId = row.getTaskId();

        List<Long> fiftyIds = new ArrayList<>(50);
        try {
            for (int i = 1; i <= 50; i++) {
                long uid = 1000L + i;
                String name = String.format("加签测试人员名称编号%02d号用户", i); // 13..20 chars, let's pad to exact 20 chars
                name = (name + "一二三四五六七八九十").substring(0, 20);
                jdbcTemplate.update(
                        "INSERT INTO sys_user (id, username, password, name, phone, status, is_deleted) "
                                + "VALUES (?, ?, '', ?, ?, 1, 0)",
                        uid, "sign50-" + i, name, "1390000" + String.format("%04d", i));
                fiftyIds.add(uid);
            }

            Approval.AddSignOutcome outcome = approval.addSign(zhangsan, processId, addSignVo(taskId, 1, fiftyIds));
            assertEquals(50, outcome.signTaskIds().size());

            String description = processDescription(processId);
            assertTrue(description.length() > 1000, "等待文案应完整容纳 50 人姓名: " + description.length());
            String targetUserName = jdbcTemplate.queryForObject(
                    "SELECT target_user_name FROM oa_process_record WHERE process_id = ? AND action_type = 'ADD_SIGN'",
                    String.class, processId);
            assertNotNull(targetUserName);
            assertTrue(targetUserName.length() > 1000,
                    "target_user_name 应完整容纳 50 人姓名: " + targetUserName.length());
        } finally {
            jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id = ?", processId);
            jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 1001 AND 1050");
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发加签合同等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发加签合同被中断", e);
        }
    }

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public org.springframework.data.redis.core.RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    // ---- 夹具与 helpers（与 ApprovalActionContractTest 同款形状） ----

    private void assertNamed201(Runnable action, String expectedMessage) {
        BusinessException refused = assertThrows(BusinessException.class, action::run);
        assertEquals(201, refused.getCode());
        assertEquals(expectedMessage, refused.getMessage());
    }

    private void assertNamed201Cause(ExecutionException exception, String expectedMessage) {
        assertTrue(exception.getCause() instanceof BusinessException,
                "并发失败应为业务拒绝，实际: " + exception.getCause());
        BusinessException refused = (BusinessException) exception.getCause();
        assertEquals(201, refused.getCode());
        assertEquals(expectedMessage, refused.getMessage());
    }

    private void assertMatrix(ApprovalMembership membership, boolean canUpload, boolean hasActionable) {
        assertTrue(membership.canRead(), "六种关系皆可读");
        assertEquals(canUpload, membership.canUpload());
        assertEquals(hasActionable, membership.hasActionableTask());
    }

    private ApprovalMembership membership(SysUser user, Long processId) {
        com.lautung.lingshu.oa.model.process.Process process =
                approval.requireApprovalMember(processId, user);
        return membershipResolver.resolve(user, process);
    }

    /** 行状态呈现语义（#288）：挂起行/候选人行/加签行的文案与客户端共用同一映射。 */
    private String pendingStateLabel(SysUser user, Long processId) {
        Object row = show(user, processId).get("pendingRow");
        if (row == null) {
            return "";
        }
        ProcessVo pendingRow = (ProcessVo) row;
        if (Boolean.TRUE.equals(pendingRow.getSuspended())) {
            return "等待加签人处理";
        }
        if (CANDIDATE.equals(pendingRow.getActionKind())) {
            return "候选人之一，处理即认领";
        }
        return "";
    }

    private Map<String, Object> show(SysUser user, Long processId) {
        return approval.show(user, processId);
    }

    private List<String> recordDescriptions(SysUser user, Long processId) {
        @SuppressWarnings("unchecked")
        List<ProcessRecord> records =
                (List<ProcessRecord>) approval.show(user, processId).get("processRecordList");
        return records.stream().map(ProcessRecord::getDescription).toList();
    }

    private String processDescription(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT description FROM oa_process WHERE id = ?", String.class, processId);
    }

    private int processStatus(Long processId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private String loginToken(String username) throws Exception {
        String loginBody = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(loginBody, "$.data.token");
    }

    private IPage<ProcessVo> pending(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user);
    }

    private IPage<ProcessVo> processed(SysUser user) {
        return approvalListReader.processed(new Page<>(1, 10), user);
    }

    private ApprovalVo decision(ProcessVo pending, int status) {
        ApprovalVo approvalVo = new ApprovalVo();
        approvalVo.setProcessId(pending.getId());
        approvalVo.setTaskId(pending.getTaskId());
        approvalVo.setStatus(status);
        return approvalVo;
    }

    private static AddSignVo addSignVo(String taskId, int signType, List<Long> assigneeIds) {
        AddSignVo vo = new AddSignVo();
        vo.setTaskId(taskId);
        vo.setSignType(signType);
        vo.setAssigneeIds(assigneeIds);
        return vo;
    }

    private static TransferVo transferVo(String taskId, Long targetUserId) {
        TransferVo vo = new TransferVo();
        vo.setTaskId(taskId);
        vo.setTargetUserId(targetUserId);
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

    private SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private void clearEngineInstances() {
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "contract-reset"));
    }

    private static byte[] approvalTwoStepZip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream bpmn = ApprovalTransferAddSignContractTest.class.getClassLoader()
                     .getResourceAsStream("process/approval-two-step.bpmn20.xml");
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (bpmn == null) throw new IllegalStateException("审批合同 BPMN 不存在");
            zip.putNextEntry(new ZipEntry("approval-two-step.bpmn20.xml"));
            bpmn.transferTo(zip);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    @AfterEach
    void clearFlowableEngineState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

}
