package com.lautung.lingshu.oa.process.pending;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.ProcessStartSupport;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTaskTimeoutRepository;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PendingWorklist} 的单测面（#297，ADR 0076）：三源并集、AFTER/BEFORE 判定、
 * pendingRow 优先级、姓名投影与窗口排序都钉在公开方法上；引擎与加签证据用假实现，
 * 用户服务与 Repository 用 mock（#456，ADR 0086），不启动 Spring。
 */
class PendingWorklistTest {

    private final FakeApprovalEngine engine = new FakeApprovalEngine();
    private final FakePendingSignTaskEvidence signEvidence = new FakePendingSignTaskEvidence();
    private final OaProcessRepository processRepository = mock(OaProcessRepository.class);
    private final OaProcessRecordRepository processRecordRepository =
            mock(OaProcessRecordRepository.class);
    private final OaProcessTaskTimeoutRepository timeoutRepository =
            mock(OaProcessTaskTimeoutRepository.class);
    private final SysUserService userService = mock(SysUserService.class);

    @Test
    void handlersReportEngineAndAddSignFactsWithoutResolvingNames() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of("bob")),
                new ApprovalEngine.CurrentTask("task-b", "carol", List.of("bob")),
                new ApprovalEngine.CurrentTask("task-c", null, List.of("bob"))));
        signEvidence.pending.addAll(List.of(
                new PendingSignTaskEvidence.SignTaskSnapshot(9002L, 42L, "task-a", "BEFORE", 4L, date(2)),
                new PendingSignTaskEvidence.SignTaskSnapshot(9001L, 42L, "task-a", "BEFORE", 5L, date(1)),
                new PendingSignTaskEvidence.SignTaskSnapshot(9003L, 42L, "task-b", "AFTER", 6L, date(3))));

        List<HandlerEntry> handlers = worklist().handlers(process(42L, "instance-1"));

        assertEquals(6, handlers.size());

        HandlerEntry assignee = handlers.get(0);
        assertEquals(HandlerEntry.Source.ENGINE_ASSIGNEE, assignee.source());
        assertEquals("alice", assignee.username());
        assertNull(assignee.userId());
        assertEquals("task-a", assignee.engineTaskId());
        assertNull(assignee.signTaskId());
        assertTrue(assignee.suspended());
        assertFalse(assignee.afterExcluded());
        assertNull(assignee.createTime());

        HandlerEntry afterAssignee = handlers.get(1);
        assertEquals(HandlerEntry.Source.ENGINE_ASSIGNEE, afterAssignee.source());
        assertEquals("carol", afterAssignee.username());
        assertFalse(afterAssignee.suspended());
        assertTrue(afterAssignee.afterExcluded());

        HandlerEntry candidate = handlers.get(2);
        assertEquals(HandlerEntry.Source.ENGINE_CANDIDATE, candidate.source());
        assertEquals("bob", candidate.username());
        assertEquals("task-c", candidate.engineTaskId());
        assertFalse(candidate.suspended());
        assertFalse(candidate.afterExcluded());

        HandlerEntry firstSign = handlers.get(3);
        assertEquals(HandlerEntry.Source.ADD_SIGN, firstSign.source());
        assertNull(firstSign.username());
        assertEquals(5L, firstSign.userId());
        assertEquals("task-a", firstSign.engineTaskId());
        assertEquals("sign:9001", firstSign.signTaskId());
        assertFalse(firstSign.suspended());
        assertFalse(firstSign.afterExcluded());
        assertEquals(date(1), firstSign.createTime());

        HandlerEntry secondSign = handlers.get(4);
        assertEquals(4L, secondSign.userId());
        assertEquals("sign:9002", secondSign.signTaskId());

        HandlerEntry afterSign = handlers.get(5);
        assertEquals(6L, afterSign.userId());
        assertEquals("task-b", afterSign.engineTaskId());
        assertEquals("sign:9003", afterSign.signTaskId());

        verifyNoInteractions(userService);
    }

    @Test
    void assignedTaskHandlersContainOnlyAssigneeAndUnassignedCandidatesRemain() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of("bob"))));

        List<HandlerEntry> handlers = worklist().handlers(process(42L, "instance-1"));

        assertEquals(1, handlers.size());
        assertEquals(HandlerEntry.Source.ENGINE_ASSIGNEE, handlers.get(0).source());
        assertEquals("alice", handlers.get(0).username());
    }

    @Test
    void pendingHandlerNamesKeepEngineOrderDedupeAndFallBackToUsername() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of("bob")),
                new ApprovalEngine.CurrentTask("task-b", "carol"),
                new ApprovalEngine.CurrentTask("task-c", null, List.of("bob"))));
        signEvidence.pending.addAll(List.of(
                new PendingSignTaskEvidence.SignTaskSnapshot(9002L, 42L, "task-a", "BEFORE", 4L, date(2)),
                new PendingSignTaskEvidence.SignTaskSnapshot(9001L, 42L, "task-a", "BEFORE", 5L, date(1)),
                new PendingSignTaskEvidence.SignTaskSnapshot(9003L, 42L, "task-b", "AFTER", 6L, date(3)),
                new PendingSignTaskEvidence.SignTaskSnapshot(9004L, 42L, "task-a", "BEFORE", 7L, date(4))));
        when(userService.listByUsernames(anyCollection())).thenReturn(List.of(user(3L, "alice", "张三")));
        when(userService.listByIds(anyList())).thenReturn(List.of(
                user(4L, "dave", "Dave"),
                user(5L, "alice", "张三"),
                user(7L, "", "   ")));

        List<String> names = worklist().pendingHandlerNames(process(42L, "instance-1"));

        // task-a 已有 assignee，候选人 bob 不重复计入；task-c 未指派，候选人 bob 进入名单。
        // carol 在 AFTER 批次里被排除；alice 与加签人 alice 按 username 去重；
        // bob 查无用户退回 username；缺用户（6）与空 username（7）的加签人跳过。
        assertIterableEquals(List.of("张三", "bob", "Dave"), names);

        verify(userService).listByUsernames(argThat(usernames ->
                new HashSet<>(usernames).equals(Set.of("alice", "bob"))));
        verify(userService).listByIds(argThat(ids ->
                new HashSet<>(ids).equals(Set.of(4L, 5L, 6L, 7L))));
    }

    @Test
    void pendingHandlerNamesResolvesEngineUsernamesInOneBatchQuery() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of("bob")),
                new ApprovalEngine.CurrentTask("task-b", null, List.of("bob", "carol"))));
        when(userService.listByUsernames(anyCollection())).thenReturn(List.of(
                user(3L, "alice", "张三"),
                user(4L, "bob", "小博")));

        List<String> names = worklist().pendingHandlerNames(process(42L, "instance-1"));

        assertIterableEquals(List.of("张三", "小博", "carol"), names);
        verify(userService).listByUsernames(argThat(usernames ->
                new HashSet<>(usernames).equals(Set.of("alice", "bob", "carol"))));
        verify(userService, never()).getUserByUserName(anyString());
    }

    @Test
    void pendingHandlerNamesExcludeCandidatesOfAssignedTask() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of("bob"))));
        when(userService.listByUsernames(anyCollection())).thenReturn(List.of(user(3L, "alice", "张三")));

        assertIterableEquals(List.of("张三"),
                worklist().pendingHandlerNames(process(42L, "instance-1")));
    }

    @Test
    void pendingHandlerNamesDedupeSameAssigneeAcrossEngineTasks() {
        // 并行网关把同一人分到两个活动任务：等待文案/摘要按 username 去重，只出现一次。
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice"),
                new ApprovalEngine.CurrentTask("task-b", "alice")));
        when(userService.listByUsernames(anyCollection())).thenReturn(List.of(user(3L, "alice", "张三")));

        assertIterableEquals(List.of("张三"),
                worklist().pendingHandlerNames(process(42L, "instance-1")));
    }

    @Test
    void pendingHandlerNamesSnapshotOverloadDoesNotReadEngine() {
        // #301：写路径交进自己已取的任务快照，投影不得为此再读一次引擎。
        // 引擎里的状态故意与快照不同——如果实现偷偷读引擎，断言的姓名会变成「张三」。
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-zzz", "alice")));
        when(userService.listByUsernames(anyCollection()))
                .thenReturn(List.of(user(4L, "snapshot-user", "快照人")));
        engine.currentTasksCalls = 0;

        List<String> names = worklist().pendingHandlerNames(
                process(42L, "instance-1"),
                List.of(new ApprovalEngine.CurrentTask("task-a", "snapshot-user")));

        assertIterableEquals(List.of("快照人"), names);
        assertEquals(0, engine.currentTasksCalls, "快照路径不得读引擎");
        verify(userService).listByUsernames(argThat(usernames ->
                new HashSet<>(usernames).equals(Set.of("snapshot-user"))));
    }

    @Test
    void handlersSnapshotOverloadDoesNotReadEngine() {
        // 引擎与快照给不同的任务 id，确保断言会被快照驱动而不是被引擎驱动。
        engine.currentTasks("instance-1", List.of(new ApprovalEngine.CurrentTask("task-engine", "alice")));
        signEvidence.pending.add(
                new PendingSignTaskEvidence.SignTaskSnapshot(9001L, 42L, "task-a", "BEFORE", 5L, date(1)));
        engine.currentTasksCalls = 0;

        List<HandlerEntry> handlers = worklist().handlers(
                process(42L, "instance-1"),
                List.of(new ApprovalEngine.CurrentTask("task-a", "snapshot-user")));

        assertEquals(2, handlers.size());
        assertEquals("snapshot-user", handlers.get(0).username());
        assertEquals("task-a", handlers.get(0).engineTaskId());
        assertTrue(handlers.get(0).suspended(), "批次标记来自快照里的 task-a");
        assertEquals(0, engine.currentTasksCalls, "快照路径不得读引擎");
    }

    @Test
    void nullSnapshotIsTreatedAsEmptyAndNeverFallsBackToEngine() {
        // null 与空列表同义：调用方已取、结果为空；不回落到读引擎。
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice")));
        engine.currentTasksCalls = 0;

        assertIterableEquals(List.of(), worklist().pendingHandlerNames(process(42L, "instance-1"), null));
        assertIterableEquals(List.of(),
                worklist().pendingHandlerNames(process(42L, "instance-1"), List.of()));
        assertEquals(0, engine.currentTasksCalls, "null/空快照不得读引擎");
        assertTrue(worklist().handlers(process(42L, "instance-1"), null).isEmpty());
        // 空名单的既有输出不变（ADR 0043 的等待文案口径）：空快照落到同一句「等待审批」。
        assertEquals("等待审批", ProcessStartSupport.waitingDescription(
                worklist().pendingHandlerNames(process(42L, "instance-1"), null)));
    }

    @Test
    void nullSnapshotStillReadsAddSignFacts() {
        // null 快照只表示「引擎侧没有当前任务」：加签任务事实照常按审批读取。
        signEvidence.pending.add(
                new PendingSignTaskEvidence.SignTaskSnapshot(9001L, 42L, "gone-task", "BEFORE", 5L, date(1)));
        when(userService.listByIds(anyList())).thenReturn(List.of(user(5L, "dave", "Dave")));
        engine.currentTasksCalls = 0;

        List<HandlerEntry> handlers = worklist().handlers(process(42L, "instance-1"), null);

        assertEquals(1, handlers.size());
        assertEquals(HandlerEntry.Source.ADD_SIGN, handlers.get(0).source());
        assertEquals(0, engine.currentTasksCalls);
        assertIterableEquals(List.of("Dave"),
                worklist().pendingHandlerNames(process(42L, "instance-1"), null));
    }

    @Test
    void pendingSynthesizesThreeSourcesAndSortsWithinTheWindow() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(3, List.of(
                pendingTask("task-b", "43", "alice", date(4)),
                pendingTask("task-a", "42", "alice", date(2)),
                pendingTask("task-c", "44", "bob", date(1))));
        signEvidence.pending.addAll(List.of(
                signTask(9002L, 46L, "task-other", "BEFORE", 3L, date(5)),
                signTask(9001L, 45L, "task-other", "BEFORE", 3L, date(3))));
        rowsById(row(42), row(43), row(44), row(45), row(46));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 2), alice);

        assertEquals(5, page.getTotal());
        assertEquals(2, page.getRecords().size());
        ProcessVo first = page.getRecords().get(0);
        assertEquals(46L, first.getId());
        assertEquals("sign:9002", first.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN, first.getActionKind());
        assertFalse(first.getSuspended());
        ProcessVo second = page.getRecords().get(1);
        assertEquals(43L, second.getId());
        assertEquals("task-b", second.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE, second.getActionKind());
        assertFalse(second.getSuspended());

        // 窗口从两个源各取到 firstResult+size 行；全局排序 createTime desc → 源位次 → 源内 id。
        // 本例 engineTotal=3 > windowBottom=2，还会补查窗口外 [2, 3) 的任务反查 AFTER 排除数。
        assertEquals(List.of(
                new FakeApprovalEngine.PendingTasksQuery(0, 2),
                new FakeApprovalEngine.PendingTasksQuery(2, 1)),
                engine.pendingTasksQueries);
        assertEquals(0L, signEvidence.lastOffset);
        assertEquals(2L, signEvidence.lastLimit);
    }

    @Test
    void pendingPageTwoUsesFirstResultPlusSizeWindowAndGlobalOrder() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(3, List.of(
                pendingTask("task-b", "43", "alice", date(4)),
                pendingTask("task-a", "42", "alice", date(2)),
                pendingTask("task-c", "44", "bob", date(1))));
        signEvidence.pending.addAll(List.of(
                signTask(9002L, 46L, "task-other", "BEFORE", 3L, date(5)),
                signTask(9001L, 45L, "task-other", "BEFORE", 3L, date(3))));
        rowsById(row(42), row(43), row(44), row(45), row(46));

        IPage<ProcessVo> page = worklist().pending(new Page<>(2, 2), alice);

        assertEquals(5, page.getTotal());
        assertEquals(2, page.getRecords().size());
        assertEquals(45L, page.getRecords().get(0).getId());
        assertEquals("sign:9001", page.getRecords().get(0).getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN,
                page.getRecords().get(0).getActionKind());
        assertEquals(42L, page.getRecords().get(1).getId());
        assertEquals("task-a", page.getRecords().get(1).getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE,
                page.getRecords().get(1).getActionKind());

        assertEquals(List.of(new FakeApprovalEngine.PendingTasksQuery(0, 4)),
                engine.pendingTasksQueries);
        assertEquals(0L, signEvidence.lastOffset);
        assertEquals(4L, signEvidence.lastLimit);
    }

    @Test
    void pendingBreaksTiesBySourceRankThenSignIdDesc() {
        // 同刻行：引擎源在前；同为加签源时按源内 id 倒序。V137 的 create_time 是秒精度，
        // 同一批次的多行天然同刻，tie-break 不能只靠测试数据的日期差。
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(1, List.of(pendingTask("task-a", "42", "alice", date(1))));
        signEvidence.pending.addAll(List.of(
                signTask(9001L, 43L, "task-x", "BEFORE", 3L, date(1)),
                signTask(9002L, 44L, "task-y", "BEFORE", 3L, date(1))));
        rowsById(row(42), row(43), row(44));

        List<ProcessVo> records = worklist().pending(new Page<>(1, 10), alice).getRecords();

        assertEquals(3, records.size());
        assertEquals(List.of("task-a", "sign:9002", "sign:9001"),
                records.stream().map(ProcessVo::getTaskId).toList());
    }

    @Test
    void pendingExposesAllEngineTasksForSameUserInPendingTasks() {
        // #597：同一人承担同一审批的多个并行任务时，行内 pendingTasks 列出全部任务（含名称），
        // 主行字段仍按合并排序取一个，total 仍按每人每审批一行。
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(2, List.of(
                new ApprovalEngine.PendingTask("task-a", "instance-42", "42", "alice", date(2), "一审"),
                new ApprovalEngine.PendingTask("task-b", "instance-42", "42", "alice", date(1), "二审")));
        rowsById(row(42));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        assertEquals(1, page.getTotal(), "同一审批仍每人一行");
        ProcessVo row = page.getRecords().get(0);
        assertEquals("task-a", row.getTaskId(), "主行取合并排序最优的任务");
        assertEquals(2, row.getPendingTasks().size());
        assertEquals(List.of("task-a", "task-b"),
                row.getPendingTasks().stream().map(task -> task.getTaskId()).toList());
        assertEquals(List.of("一审", "二审"),
                row.getPendingTasks().stream().map(task -> task.getTaskName()).toList());
        assertEquals(List.of(ProcessApprovalSupport.ACTION_KIND_APPROVE, ProcessApprovalSupport.ACTION_KIND_APPROVE),
                row.getPendingTasks().stream().map(task -> task.getActionKind()).toList());
        assertTrue(row.getPendingTasks().stream().allMatch(task -> Boolean.FALSE.equals(task.getSuspended())));
    }

    @Test
    void pendingMarksOverdueAndAutoUrgedPerTaskWithoutMarkingFutureBranches() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(2, List.of(
                new ApprovalEngine.PendingTask("task-a", "instance-42", "42", "alice", date(2), "一审"),
                new ApprovalEngine.PendingTask("task-b", "instance-42", "42", "alice", date(1), "二审")));
        rowsById(row(42));
        ProcessTaskTimeout overdue = timeout("task-a",
                Date.from(Instant.parse("2020-01-01T00:00:00Z")), new Date());
        ProcessTaskTimeout future = timeout("task-b",
                Date.from(Instant.parse("2099-01-01T00:00:00Z")), null);
        when(timeoutRepository.listByTaskIds(anyCollection())).thenReturn(List.of(overdue, future));

        ProcessVo row = worklist().pending(new Page<>(1, 10), alice).getRecords().get(0);

        assertTrue(row.getOverdue(), "同一审批存在到期任务时行带超时标记");
        assertTrue(row.getAutoUrged(), "到期任务最近 24 小时自动催办过时行带自动催办标记");
        assertTrue(row.getPendingTasks().get(0).getOverdue());
        assertTrue(row.getPendingTasks().get(0).getAutoUrged());
        assertFalse(row.getPendingTasks().get(1).getOverdue(), "未到期分支不显示超时标记");
        assertFalse(row.getPendingTasks().get(1).getAutoUrged(), "未到期分支不显示自动催办标记");
    }

    @Test
    void pendingRowFlagsOverdueSelectedTaskOnlyForItsOwnBranch() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "alice", List.of(), "二审")));
        rowsById(row(42));
        when(timeoutRepository.listByTaskIds(anyCollection())).thenReturn(List.of(
                timeout("task-a", Date.from(Instant.parse("2020-01-01T00:00:00Z")), null),
                timeout("task-b", Date.from(Instant.parse("2099-01-01T00:00:00Z")), null)));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertTrue(row.getPendingTasks().get(0).getOverdue());
        assertFalse(row.getPendingTasks().get(1).getOverdue());
        assertTrue(row.getOverdue());
        assertFalse(row.getAutoUrged());
    }

    @Test
    void pendingHandlerNamesForEngineTaskKeepsOnlyThatTaskActionableHandlers() {
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "bob", List.of(), "二审")));
        // task-a 处于前加签挂起：原处理人 alice 出局，加签人李四保留。
        signEvidence.pending.add(
                new PendingSignTaskEvidence.SignTaskSnapshot(9001L, 42L, "task-a", "BEFORE", 4L, date(1)));
        when(userService.listByIds(anyList())).thenReturn(List.of(user(4L, "lisi", "李四")));
        when(userService.listByUsernames(anyCollection())).thenReturn(List.of(user(3L, "alice", "小艾")));
        List<ApprovalEngine.CurrentTask> tasks = List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "bob", List.of(), "二审"));

        assertIterableEquals(List.of("李四"),
                worklist().pendingHandlerNamesForEngineTask(process(42L, "instance-1"), tasks, "task-a"));
        assertIterableEquals(List.of("bob"),
                worklist().pendingHandlerNamesForEngineTask(process(42L, "instance-1"), tasks, "task-b"));
    }

    @Test
    void pendingRowExposesAllEngineAndSignTasksForSameUser() {
        // #597：详情 pendingRow 同样携带全部待处理任务（引擎任务序 + 加签任务 id 倒序）。
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "alice", List.of(), "二审")));
        signEvidence.pending.add(
                signTask(9001L, 42L, "task-other", "BEFORE", 3L, date(1)));
        rowsById(row(42));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertEquals("task-a", row.getTaskId());
        assertEquals(3, row.getPendingTasks().size());
        assertEquals(List.of("task-a", "task-b", "sign:9001"),
                row.getPendingTasks().stream().map(task -> task.getTaskId()).toList());
        assertEquals("一审", row.getPendingTasks().get(0).getTaskName());
        assertEquals("二审", row.getPendingTasks().get(1).getTaskName());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN,
                row.getPendingTasks().get(2).getActionKind());
    }

    @Test
    void pendingKeepsSignTaskWhoseNumericIdEqualsEngineTaskId() {
        // 评审 OCR2 S3：引擎任务与加签任务都用自增数字字符串，命名空间化后两者不再互相吞掉。
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(1, List.of(
                new ApprovalEngine.PendingTask("9001", "instance-42", "42", "alice", date(1), "一审")));
        engine.currentTasks("instance-42", List.of(
                new ApprovalEngine.CurrentTask("9001", "alice", List.of(), "一审")));
        signEvidence.pending.add(signTask(9001L, 42L, "9001", "BEFORE", 3L, date(1)));
        rowsById(row(42));

        ProcessVo pageRow = worklist().pending(new Page<>(1, 10), alice).getRecords().get(0);
        assertEquals(1, pageRow.getPendingTasks().size() - 1,
                "引擎任务与同名数字加签任务必须并列保留");
        assertEquals(List.of("9001", "sign:9001"),
                pageRow.getPendingTasks().stream().map(task -> task.getTaskId()).toList());

        ProcessVo detailRow = worklist().pendingRow(alice, process(42L, "instance-42"));
        assertEquals(List.of("9001", "sign:9001"),
                detailRow.getPendingTasks().stream().map(task -> task.getTaskId()).toList());
    }

    @Test
    void pendingRowSkipsAfterExcludedTaskButKeepsOtherActionableTask() {
        // #597：本人一个任务处于 AFTER 批次被排除时，另一个可动作任务仍要可见，不能被误判为无待处理行。
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "alice", List.of(), "二审")));
        signEvidence.pending.addAll(List.of(
                signTask(9001L, 42L, "task-a", "AFTER", 4L, date(1)),
                signTask(9002L, 42L, "task-b", "BEFORE", 5L, date(2))));
        rowsById(row(42));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertEquals("task-b", row.getTaskId());
        assertTrue(row.getSuspended(), "task-b 处于前加签挂起");
        assertEquals(1, row.getPendingTasks().size());
        assertEquals("task-b", row.getPendingTasks().get(0).getTaskId());
    }

    @Test
    void pendingMergesSameProcessHitByEngineAndAddSignSourcesIntoOneEngineRow() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(2, List.of(
                pendingTask("task-a", "42", "alice", date(2)),
                pendingTask("task-b", "43", "alice", date(1))));
        // 加签任务落在本审批的另一个引擎任务上，但 assignee 与引擎 assignee 是同一人：
        // 该审批同时命中引擎源与加签源，每人每审批仍只应一行（引擎源优先）。
        signEvidence.pending.add(signTask(9001L, 42L, "task-other", "BEFORE", 3L, date(3)));
        rowsById(row(42), row(43));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        assertEquals(2, page.getTotal(), "同一审批同时命中两源不得重复计数");
        assertEquals(2, page.getRecords().size(), "同一审批同时命中两源不得产生重复行");
        ProcessVo merged = page.getRecords().stream()
                .filter(row -> Long.valueOf(42L).equals(row.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals("task-a", merged.getTaskId(), "字段被加签源覆盖：应保留引擎任务 id");
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE, merged.getActionKind());
        assertFalse(merged.getSuspended());
        ProcessVo other = page.getRecords().stream()
                .filter(row -> Long.valueOf(43L).equals(row.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals("task-b", other.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE, other.getActionKind());
    }

    @Test
    void pendingExcludesAfterBatchesFromRowsAndTotalButKeepsBeforeSuspended() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(2, List.of(
                pendingTask("task-a", "42", "alice", date(2)),
                pendingTask("task-b", "43", "alice", date(1))));
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 42L, "task-a", "BEFORE", 4L, date(2)),
                signTask(9102L, 43L, "task-b", "AFTER", 5L, date(1))));
        rowsById(row(42), row(43));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        // AFTER 批次的原处理人已记账通过：行与 total 都不收；BEFORE 行保留并挂起。
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        ProcessVo only = page.getRecords().get(0);
        assertEquals(42L, only.getId());
        assertEquals("task-a", only.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE, only.getActionKind());
        assertTrue(only.getSuspended());
    }

    @Test
    void pendingMarksCandidateRowsWithCandidateActionKind() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(1, List.of(
                pendingTask("task-a", "42", null, date(1))));
        rowsById(row(42));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        assertEquals("task-a", page.getRecords().get(0).getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_CANDIDATE,
                page.getRecords().get(0).getActionKind());
        assertFalse(page.getRecords().get(0).getSuspended());
    }

    @Test
    void pendingRowPrefersEngineSourceAndKeepsBeforeSuspended() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice"),
                new ApprovalEngine.CurrentTask("task-b", "bob")));
        engine.currentTasks("instance-2", List.of(
                new ApprovalEngine.CurrentTask("task-c", null, List.of("alice"))));
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 42L, "task-a", "BEFORE", 4L, date(2)),
                signTask(9001L, 42L, "task-a", "BEFORE", 3L, date(1))));
        rowsById(row(42), row(43));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertEquals("task-a", row.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_APPROVE, row.getActionKind());
        assertTrue(row.getSuspended());
        assertFalse(row.getUrged());

        ProcessVo candidateRow = worklist().pendingRow(alice, process(43L, "instance-2"));

        assertEquals("task-c", candidateRow.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_CANDIDATE, candidateRow.getActionKind());
        assertFalse(candidateRow.getSuspended());
    }

    @Test
    void pendingRowReturnsNullForCandidateOfAssignedTask() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "bob", List.of("alice"))));
        rowsById(row(42));

        assertNull(worklist().pendingRow(alice, process(42L, "instance-1")),
                "任务已有 assignee 时，候选人不再有可处理的待处理行");
    }

    @Test
    void pendingRowKeepsPendingSignTaskWhenEngineTaskIsAfterExcluded() {
        // 评审 OCR2 S5：持有 AFTER 批次引擎任务的同时在另一任务上有未决加签任务，
        // pendingRow 不得提前返回 null，详情仍应拿到待办行与 pendingTasks。
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice", List.of(), "一审"),
                new ApprovalEngine.CurrentTask("task-b", "bob", List.of(), "二审")));
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 42L, "task-a", "AFTER", 4L, date(1)),
                signTask(9102L, 42L, "task-b", "BEFORE", 3L, date(2))));
        rowsById(row(42));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertNotNull(row);
        assertEquals("sign:9102", row.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN, row.getActionKind());
        assertEquals(List.of("sign:9102"),
                row.getPendingTasks().stream().map(task -> task.getTaskId()).toList());
    }

    @Test
    void pendingRowReturnsNullOnAfterBatchWithoutFallingBackToSignSource() {
        // #302：引擎任务同时存在 BEFORE（甚至分派给本人）与 AFTER 批次时，无论查询行序如何，
        // pendingRow 都按 AFTER 优先直接返回 null，不回落到加签源。
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice")));
        PendingSignTaskEvidence.SignTaskSnapshot after =
                signTask(9102L, 42L, "task-a", "AFTER", 4L, date(2));
        PendingSignTaskEvidence.SignTaskSnapshot ownBefore =
                signTask(9001L, 42L, "task-a", "BEFORE", 3L, date(1));
        rowsById(row(42));

        forBothBatchOrders(ownBefore, after, orderLabel ->
                assertNull(worklist().pendingRow(alice, process(42L, "instance-1")),
                        orderLabel + "：命中双批次必须直接返回 null，不回落到加签源"));
    }

    @Test
    void pendingRowFallsBackToLatestPendingSignTaskForTheUser() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "bob")));
        signEvidence.pending.addAll(List.of(
                signTask(9003L, 42L, "task-a", "BEFORE", 3L, date(3)),
                signTask(9001L, 42L, "task-a", "BEFORE", 3L, date(1)),
                signTask(9002L, 42L, "task-a", "BEFORE", 4L, date(2))));
        rowsById(row(42));

        ProcessVo row = worklist().pendingRow(alice, process(42L, "instance-1"));

        assertEquals("sign:9003", row.getTaskId());
        assertEquals(ProcessApprovalSupport.ACTION_KIND_ADD_SIGN, row.getActionKind());
        assertFalse(row.getSuspended());
    }

    @Test
    void pendingAndPendingRowPreferAfterOverBeforeRegardlessOfBatchOrder() {
        // #302：同一 engine_task_id 同时存在 BEFORE 与 AFTER 未决批次时，无论查询先返回哪条，
        // pending() 的 records 与 total、以及 pendingRow() 都确定性按 AFTER 优先排除原处理人。
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(1, List.of(pendingTask("task-a", "42", "alice", date(2))));
        engine.currentTasks("instance-1", List.of(
                new ApprovalEngine.CurrentTask("task-a", "alice")));
        PendingSignTaskEvidence.SignTaskSnapshot before =
                signTask(9001L, 42L, "task-a", "BEFORE", 4L, date(1));
        PendingSignTaskEvidence.SignTaskSnapshot after =
                signTask(9002L, 42L, "task-a", "AFTER", 5L, date(2));
        rowsById(row(42));

        forBothBatchOrders(before, after, orderLabel -> {
            IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);
            assertEquals(0, page.getTotal(), orderLabel + "：total 必须按 AFTER 排除原处理人");
            assertTrue(page.getRecords().isEmpty(),
                    orderLabel + "：records 必须按 AFTER 排除原处理人，不能保留挂起行");
            assertNull(worklist().pendingRow(alice, process(42L, "instance-1")),
                    orderLabel + "：pendingRow 必须按 AFTER 优先返回 null");
        });
    }

    @Test
    void handlersAndPendingHandlerNamesPreferAfterOverBeforeRegardlessOfBatchOrder() {
        // #302：双批次下 handlers() 保留全部原始条目（不删条目），但 suspended 与 afterExcluded 互斥：
        // AFTER 优先 → afterExcluded=true, suspended=false；pendingHandlerNames() 确定性剔除原处理人、保留加签人。
        when(userService.listByIds(anyList())).thenReturn(List.of(
                user(4L, "lisi", "李四"),
                user(5L, "eve", "小叶")));
        List<ApprovalEngine.CurrentTask> tasks = List.of(
                new ApprovalEngine.CurrentTask("task-a", null, List.of("alice", "bob")));
        engine.currentTasks("instance-1", tasks);
        PendingSignTaskEvidence.SignTaskSnapshot before =
                signTask(9001L, 42L, "task-a", "BEFORE", 4L, date(1));
        PendingSignTaskEvidence.SignTaskSnapshot after =
                signTask(9002L, 42L, "task-a", "AFTER", 5L, date(2));
        Process proc = process(42L, "instance-1");

        forBothBatchOrders(before, after, orderLabel -> {
            for (List<HandlerEntry> handlers : List.of(
                    worklist().handlers(proc),
                    worklist().handlers(proc, tasks))) {
                assertEquals(4, handlers.size(), orderLabel + "：handlers 不得删除原始条目");
                HandlerEntry firstCandidate = handlers.get(0);
                assertEquals(HandlerEntry.Source.ENGINE_CANDIDATE, firstCandidate.source());
                assertEquals("alice", firstCandidate.username());
                assertTrue(firstCandidate.afterExcluded(), orderLabel + "：AFTER 优先置 afterExcluded=true");
                assertFalse(firstCandidate.suspended(), orderLabel + "：AFTER 优先时 suspended 必须互斥为 false");

                HandlerEntry candidate = handlers.get(1);
                assertEquals(HandlerEntry.Source.ENGINE_CANDIDATE, candidate.source());
                assertEquals("bob", candidate.username());
                assertTrue(candidate.afterExcluded(), orderLabel + "：候选人同任务 afterExcluded=true");
                assertFalse(candidate.suspended(), orderLabel + "：候选人同任务 suspended=false");

                assertEquals(HandlerEntry.Source.ADD_SIGN, handlers.get(2).source());
                assertEquals("sign:9001", handlers.get(2).signTaskId());
                assertEquals(HandlerEntry.Source.ADD_SIGN, handlers.get(3).source());
                assertEquals("sign:9002", handlers.get(3).signTaskId());
            }

            assertIterableEquals(List.of("李四", "小叶"),
                    worklist().pendingHandlerNames(proc),
                    orderLabel + "：pendingHandlerNames 确定性排除原处理人、保留加签人");
            assertIterableEquals(List.of("李四", "小叶"),
                    worklist().pendingHandlerNames(proc, tasks),
                    orderLabel + "：快照重载与自取路径判定一致");
        });
    }

    private void forBothBatchOrders(
            PendingSignTaskEvidence.SignTaskSnapshot before,
            PendingSignTaskEvidence.SignTaskSnapshot after,
            Consumer<String> assertion) {
        for (boolean beforeFirst : new boolean[]{true, false}) {
            signEvidence.pending.clear();
            signEvidence.pending.addAll(beforeFirst ? List.of(before, after) : List.of(after, before));
            assertion.accept(beforeFirst ? "BEFORE 在前" : "AFTER 在前");
        }
    }

    @Test
    void pendingRefillsPastMissingApprovalRowsWithinTheWindow() {
        // #461 review：#468 的物化窗口不能因为窗口内审批行已删/缺失就返回短页并跳过后续有效行。
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(6, List.of(
                pendingTask("task-0", "1000", "alice", date(6)),
                pendingTask("task-1", "1001", "alice", date(5)),
                pendingTask("task-2", "1002", "alice", date(4)),
                pendingTask("task-3", "1003", "alice", date(3)),
                pendingTask("task-4", "1004", "alice", date(2)),
                pendingTask("task-5", "1005", "alice", date(1))));
        // 1002 的审批行缺失（已删）：全局第 3 行不可物化。
        rowsById(row(1000), row(1001), row(1003), row(1004), row(1005));

        IPage<ProcessVo> second = worklist().pending(new Page<>(2, 2), alice);
        assertEquals(List.of(1003L, 1004L),
                second.getRecords().stream().map(ProcessVo::getId).toList(),
                "第 2 页必须补齐 size 行，且不能跳过窗口后的有效行");

        IPage<ProcessVo> third = worklist().pending(new Page<>(3, 2), alice);
        assertEquals(List.of(1005L),
                third.getRecords().stream().map(ProcessVo::getId).toList(),
                "后续有效行不得因窗口内缺失行被跳过");
    }

    @Test
    void pendingSkipsBatchLookupAndExtraEngineQueryWhenEngineTotalIsZero() {
        SysUser alice = user(3L, "alice", "小艾");
        // 即使系统里存在其他任务的未决 AFTER 批次，engineTotal == 0 时也不得全表扫描或反查加签表。
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 99L, "other-task", "AFTER", 8L, date(1)),
                signTask(9001L, 42L, "task-x", "BEFORE", 3L, date(2))));
        rowsById(row(42));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        assertEquals(0, signEvidence.pendingByEngineTaskIdsCalls,
                "engineTotal == 0 时不得调用 pendingByEngineTaskIds");
        assertTrue(engine.pendingTasksCalls <= 1,
                "engineTotal == 0 时不得重复调用 approvalEngine.pendingTasks");
    }

    @Test
    void pendingWithinWindowReusesSingleEngineAndBatchLookupForAfterAndDualBatch() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(3, List.of(
                pendingTask("task-a", "42", "alice", date(3)),
                pendingTask("task-b", "43", "alice", date(2)),
                pendingTask("task-c", "44", "alice", date(1))));
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 42L, "task-a", "BEFORE", 4L, date(3)),
                signTask(9102L, 43L, "task-b", "AFTER", 5L, date(2)),
                signTask(9103L, 44L, "task-c", "BEFORE", 6L, date(1)),
                signTask(9104L, 44L, "task-c", "AFTER", 7L, date(1))));
        rowsById(row(42), row(43), row(44));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 10), alice);

        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        assertEquals(42L, page.getRecords().get(0).getId());
        assertTrue(page.getRecords().get(0).getSuspended());
        assertEquals(1, engine.pendingTasksCalls,
                "0 < engineTotal <= windowBottom 时只应调用一次 approvalEngine.pendingTasks");
        assertEquals(1, signEvidence.pendingByEngineTaskIdsCalls,
                "0 < engineTotal <= windowBottom 时只应调用一次 pendingByEngineTaskIds");
    }

    @Test
    void pendingBeyondWindowDeductsAllOverflowAfterTasksAndChunksBatchLookups() {
        SysUser alice = user(3L, "alice", "小艾");
        int totalEngineTasks = PendingWorklist.SIGN_TASK_BATCH_LIMIT + 12;
        List<ApprovalEngine.PendingTask> tasks = new ArrayList<>();
        List<ProcessVo> rows = new ArrayList<>();
        for (int i = 0; i < totalEngineTasks; i++) {
            String taskId = "task-" + i;
            long processId = 1000L + i;
            tasks.add(pendingTask(taskId, String.valueOf(processId), "alice",
                    new Date(1_700_000_000_000L - i * 1_000L)));
            rows.add(row(processId));
        }
        engine.pendingTasks(totalEngineTasks, tasks);
        rowsById(rows.toArray(ProcessVo[]::new));

        // 窗口外落有 2 条 AFTER 批次（一条在第 2 页位置、一条在第 2 批分块末尾）和 1 条 BEFORE 批次。
        signEvidence.pending.addAll(List.of(
                signTask(9101L, 1003L, "task-3", "AFTER", 4L, date(1)),
                signTask(9102L, 1000L + PendingWorklist.SIGN_TASK_BATCH_LIMIT + 5,
                        "task-" + (PendingWorklist.SIGN_TASK_BATCH_LIMIT + 5), "AFTER", 5L, date(1)),
                signTask(9103L, 1004L, "task-4", "BEFORE", 6L, date(1))));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 2), alice);

        assertEquals(totalEngineTasks - 2L, page.getTotal(),
                "超窗的 AFTER 任务（含第 2 页及之后）必须从 total 精确扣减，BEFORE 不扣减");
        assertEquals(2, page.getRecords().size());
        assertEquals(List.of(
                new FakeApprovalEngine.PendingTasksQuery(0, 2),
                new FakeApprovalEngine.PendingTasksQuery(2, totalEngineTasks - 2)),
                engine.pendingTasksQueries);
        // 窗口内 2 条 1 批 + 窗口外 (SIGN_TASK_BATCH_LIMIT + 10) 条分 2 批 = 共 3 批，每批不超过上限。
        assertEquals(3, signEvidence.pendingByEngineTaskIdsCalls);
        assertEquals(List.of(2, PendingWorklist.SIGN_TASK_BATCH_LIMIT, 10),
                signEvidence.pendingByEngineTaskIdBatches.stream().map(List::size).toList());
    }

    @Test
    void pendingWithZeroWindowBottomStillCountsOverflowAfterTasks() {
        SysUser alice = user(3L, "alice", "小艾");
        engine.pendingTasks(2, List.of(
                pendingTask("task-a", "42", "alice", date(2)),
                pendingTask("task-b", "43", "alice", date(1))));
        signEvidence.pending.add(signTask(9101L, 43L, "task-b", "AFTER", 4L, date(1)));

        IPage<ProcessVo> page = worklist().pending(new Page<>(1, 0), alice);

        assertEquals(1, page.getTotal());
        assertTrue(page.getRecords().isEmpty());
        assertEquals(List.of(new FakeApprovalEngine.PendingTasksQuery(0, 2)),
                engine.pendingTasksQueries);
        assertEquals(1, signEvidence.pendingByEngineTaskIdsCalls);
    }

    @Test
    void pendingRejectsOversizedPageNumberWithoutOverflowingOrZeroing() {
        SysUser alice = user(3L, "alice", "小艾");

        BusinessException rejected = assertThrows(
                BusinessException.class,
                () -> worklist().pending(new Page<>(Long.MAX_VALUE, 10), alice));

        assertEquals(201, rejected.getCode());
        assertEquals("页码必须在 1 到 100000 之间", rejected.getMsg());
        assertTrue(engine.pendingTasksQueries.isEmpty());
    }

    private PendingWorklist worklist() {
        return new PendingWorklist(
                engine, signEvidence, processRepository, processRecordRepository,
                timeoutRepository, userService);
    }

    private static Process process(Long id, String processInstanceId) {
        Process process = new Process();
        process.setId(id);
        process.setProcessInstanceId(processInstanceId);
        return process;
    }

    private static ProcessVo row(long id) {
        ProcessVo row = new ProcessVo();
        row.setId(id);
        return row;
    }

    private void rowsById(ProcessVo... rows) {
        Map<Long, ProcessVo> byId = new HashMap<>();
        for (ProcessVo row : rows) {
            byId.put(row.getId(), row);
        }
        when(processRepository.listRowsByIds(anyList())).thenAnswer(invocation -> {
            List<Long> ids = invocation.getArgument(0);
            return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        });
    }

    private static ApprovalEngine.PendingTask pendingTask(
            String taskId, String businessKey, String assignee, Date createTime) {
        return new ApprovalEngine.PendingTask(
                taskId, "instance-" + businessKey, businessKey, assignee, createTime);
    }

    private static PendingSignTaskEvidence.SignTaskSnapshot signTask(
            Long id, Long processId, String engineTaskId, String signType, Long assigneeId, Date createTime) {
        return new PendingSignTaskEvidence.SignTaskSnapshot(
                id, processId, engineTaskId, signType, assigneeId, createTime);
    }

    private static Date date(int day) {
        return new Date(1_700_000_000_000L + day * 86_400_000L);
    }

    private static ProcessTaskTimeout timeout(String taskId, Date dueAt, Date lastAutoUrgeAt) {
        ProcessTaskTimeout timeout = new ProcessTaskTimeout();
        timeout.setProcessId(42L);
        timeout.setTaskId(taskId);
        timeout.setDueAt(dueAt);
        timeout.setLastAutoUrgeAt(lastAutoUrgeAt);
        return timeout;
    }

    private static SysUser user(Long id, String username) {
        return user(id, username, null);
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    /** 引擎假实现：读侧按窗口切片，写侧一律不支持。 */
    private static final class FakeApprovalEngine implements ApprovalEngine {

        private final List<PendingTask> pending = new ArrayList<>();
        private final Map<String, List<CurrentTask>> currentByInstance = new HashMap<>();
        private long pendingCount;
        private final List<PendingTasksQuery> pendingTasksQueries = new ArrayList<>();
        private int pendingTasksCalls;
        /** currentTasks 被调用次数（#301）：快照路径不得读引擎。 */
        private int currentTasksCalls;

        record PendingTasksQuery(int firstResult, int maxResults) {
        }

        void pendingTasks(long total, List<PendingTask> tasks) {
            this.pendingCount = total;
            pending.clear();
            pending.addAll(tasks);
        }

        void currentTasks(String processInstanceId, List<CurrentTask> tasks) {
            currentByInstance.put(processInstanceId, tasks);
        }

        @Override
        public String start(String processDefinitionId, String businessKey, Map<String, Object> variables) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void complete(String taskId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void claim(String taskId, String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void rejectToEnd(String taskId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void cancel(String processInstanceId, String reason) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void reassign(String taskId, String fromUsername, String toUsername) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<PendingTask> pendingTasks(String username, int firstResult, int maxResults) {
            pendingTasksCalls++;
            pendingTasksQueries.add(new PendingTasksQuery(firstResult, maxResults));
            if (firstResult >= pending.size() || maxResults <= 0) {
                return List.of();
            }
            int to = (int) Math.min((long) firstResult + maxResults, pending.size());
            return pending.subList(firstResult, to);
        }

        @Override
        public long pendingCount(String username) {
            return pendingCount;
        }

        @Override
        public List<CurrentTask> currentTasks(String processInstanceId) {
            currentTasksCalls++;
            return currentByInstance.getOrDefault(processInstanceId, List.of());
        }
    }

    /** 加签任务证据假实现：同一份未决快照服务全部读方法。 */
    private static final class FakePendingSignTaskEvidence implements PendingSignTaskEvidence {

        private final List<SignTaskSnapshot> pending = new ArrayList<>();
        private Long pendingTotal;
        private Long lastAssigneeId;
        private long lastOffset;
        private long lastLimit;
        private int pendingByEngineTaskIdsCalls;
        private final List<List<String>> pendingByEngineTaskIdBatches = new ArrayList<>();

        void pendingTotal(long total) {
            this.pendingTotal = total;
        }

        @Override
        public List<SignTaskSnapshot> pendingForUser(Long assigneeId, long offset, long limit) {
            lastAssigneeId = assigneeId;
            lastOffset = offset;
            lastLimit = limit;
            List<SignTaskSnapshot> mine = pending.stream()
                    .filter(task -> Objects.equals(task.assigneeId(), assigneeId))
                    .toList();
            if (offset >= mine.size() || limit <= 0) {
                return List.of();
            }
            int to = (int) Math.min(offset + limit, mine.size());
            return mine.subList((int) offset, to);
        }

        @Override
        public long countPendingForUser(Long assigneeId) {
            if (pendingTotal != null) {
                return pendingTotal;
            }
            return pending.stream()
                    .filter(task -> Objects.equals(task.assigneeId(), assigneeId))
                    .count();
        }

        @Override
        public List<SignTaskSnapshot> pendingForProcess(Long processId) {
            return pending.stream()
                    .filter(task -> Objects.equals(task.processId(), processId))
                    .toList();
        }

        @Override
        public List<SignTaskSnapshot> pendingByEngineTaskIds(List<String> engineTaskIds) {
            pendingByEngineTaskIdsCalls++;
            pendingByEngineTaskIdBatches.add(List.copyOf(engineTaskIds));
            return pending.stream()
                    .filter(task -> engineTaskIds.contains(task.engineTaskId()))
                    .toList();
        }
    }
}
