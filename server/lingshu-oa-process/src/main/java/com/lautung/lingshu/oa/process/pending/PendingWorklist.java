package com.lautung.lingshu.oa.process.pending;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport.AddSignType;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTaskTimeoutRepository;
import com.lautung.lingshu.oa.vo.process.ProcessTaskVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 待处理 = 引擎 assignee + 引擎候选人 + 未决加签任务（#297，ADR 0076）；任务已有 assignee 时
 * 只认 assignee，候选人不再是处理人（#467）。本 module 拥有
 * 三源取数、并集、AFTER 批次排除、BEFORE 挂起标记、total 口径、合并排序与窗口、
 * pendingRow 的选择规则，以及待处理名单的姓名投影。
 *
 * <p><strong>内部域服务边界（#305，ADR 0076）：</strong>本类及同包类型仅供
 * {@code com.lautung.lingshu.oa.process} 模块内部非 Controller 类调用，不直接暴露给
 * Controller 或模块外类（由 {@code ArchitectureTest} 静态约束）。方法本身不做成员资格或
 * 单据可见性 gate，调用方须在进入前完成权限/可见性判定。
 */
@Service
public class PendingWorklist {

    /** 引擎任务源在合并排序里的位次（同刻时引擎行在前、加签行在后，保证翻页稳定）。 */
    private static final int SOURCE_RANK_ENGINE = 0;
    private static final int SOURCE_RANK_SIGN = 1;
    /** 单次 {@code IN (...)} 反查加签表的引擎任务 id 批上限（与 {@link PageWindow#MAX_LIMIT} 对齐）。 */
    static final int SIGN_TASK_BATCH_LIMIT = (int) PageWindow.MAX_LIMIT;

    private final ApprovalEngine approvalEngine;
    private final PendingSignTaskEvidence signTaskEvidence;
    private final OaProcessRepository processRepository;
    private final OaProcessRecordRepository processRecordRepository;
    private final OaProcessTaskTimeoutRepository timeoutRepository;
    private final SysUserService sysUserService;

    public PendingWorklist(
            ApprovalEngine approvalEngine,
            PendingSignTaskEvidence signTaskEvidence,
            OaProcessRepository processRepository,
            OaProcessRecordRepository processRecordRepository,
            OaProcessTaskTimeoutRepository timeoutRepository,
            SysUserService sysUserService) {
        this.approvalEngine = approvalEngine;
        this.signTaskEvidence = signTaskEvidence;
        this.processRepository = processRepository;
        this.processRecordRepository = processRecordRepository;
        this.timeoutRepository = timeoutRepository;
        this.sysUserService = sysUserService;
    }

    /**
     * 待处理页（#297，ADR 0076，口径原样承接 #288）：引擎 assignee/候选人与 PENDING 加签任务
     * 三源合成，每人每审批一行。两个源各自从第一页取到窗口底（firstResult+size），跨源按
     * （创建时间倒序、源位次、源内 id）合并后切窗口。total = 引擎源行数 + 加签源行数 −
     * 两源同审批重叠数，其中引擎源行数 = 引擎任务数 − AFTER 批次排除数 − 同一审批的重复任务数，
     * 加签源行数 = 加签任务数 − 同一审批的重复任务数（#468）。
     */
    public IPage<ProcessVo> pending(Page<ProcessVo> page, SysUser user) {
        long firstResult = PageWindow.firstResult(page);
        int windowBottom = (int) Math.max(0L, Math.min(firstResult + page.getSize(), Integer.MAX_VALUE));

        long engineTotal = approvalEngine.pendingCount(user.getUsername());
        List<ApprovalEngine.PendingTask> windowEngineTasks = (windowBottom > 0 && engineTotal > 0)
                ? approvalEngine.pendingTasks(user.getUsername(), 0, windowBottom)
                : List.of();
        List<PendingSignTaskEvidence.SignTaskSnapshot> windowSignTasks = windowBottom > 0
                ? signTaskEvidence.pendingForUser(user.getId(), 0, windowBottom)
                : List.of();
        long signTotal = signTaskEvidence.countPendingForUser(user.getId());

        // 挂起与收口判定（按本人引擎任务反查，#302 归约为 AFTER 优先于 BEFORE，#305 消除全局 AFTER 扫描）：
        // AFTER 原处理人不再进待处理，仅 BEFORE 时行保留并带挂起标记。
        List<String> engineTaskIds = distinctTaskIds(windowEngineTasks);
        Map<String, AddSignType> batchTypeByEngineTask =
                effectiveBatchTypesForTaskIds(engineTaskIds);

        // total 收口例外：后加签批次进行中，原处理人已记账通过，其引擎行既不进待处理行也不进 total。
        // engineTotal == 0 时直接为 0；engineTotal <= windowBottom 时复用窗口内已取任务与批次映射；
        // engineTotal > windowBottom 时仅补查窗口外引擎任务并按批上限反查。
        List<ApprovalEngine.PendingTask> allEngineTasks = new ArrayList<>();
        for (ApprovalEngine.PendingTask task : windowEngineTasks) {
            if (task != null) {
                allEngineTasks.add(task);
            }
        }
        Map<String, AddSignType> allBatchTypeByEngineTask = new HashMap<>(batchTypeByEngineTask);
        long afterExcluded = countAfterExcluded(windowEngineTasks, batchTypeByEngineTask);
        if (engineTotal > 0 && engineTotal > windowBottom) {
            int remaining = (int) Math.min(engineTotal - windowBottom, Integer.MAX_VALUE);
            Set<String> windowTaskIdSet = new HashSet<>(engineTaskIds);
            List<ApprovalEngine.PendingTask> overflowTasks =
                    approvalEngine.pendingTasks(user.getUsername(), windowBottom, remaining).stream()
                            .filter(task -> task != null && !windowTaskIdSet.contains(task.taskId()))
                            .toList();
            Map<String, AddSignType> overflowBatchTypes =
                    effectiveBatchTypesForTaskIds(distinctTaskIds(overflowTasks));
            afterExcluded += countAfterExcluded(overflowTasks, overflowBatchTypes);
            allEngineTasks.addAll(overflowTasks);
            overflowBatchTypes.forEach(allBatchTypeByEngineTask::putIfAbsent);
        }

        // 加签源同样取全量（窗口 + 超窗），以便按 processId 与引擎源合并去重并算准 total（#468）。
        List<PendingSignTaskEvidence.SignTaskSnapshot> allSignTasks = new ArrayList<>();
        for (PendingSignTaskEvidence.SignTaskSnapshot signTask : windowSignTasks) {
            if (signTask != null) {
                allSignTasks.add(signTask);
            }
        }
        if (signTotal > 0 && signTotal > windowBottom) {
            int remaining = (int) Math.min(signTotal - windowBottom, Integer.MAX_VALUE);
            Set<Long> windowSignIds = allSignTasks.stream()
                    .map(PendingSignTaskEvidence.SignTaskSnapshot::id)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            List<PendingSignTaskEvidence.SignTaskSnapshot> overflowSignTasks =
                    signTaskEvidence.pendingForUser(user.getId(), windowBottom, remaining).stream()
                            .filter(task -> task != null
                                    && (task.id() == null || !windowSignIds.contains(task.id())))
                            .toList();
            allSignTasks.addAll(overflowSignTasks);
        }

        Map<String, String> engineTaskNames = new HashMap<>();
        for (ApprovalEngine.PendingTask task : allEngineTasks) {
            if (task != null && StringUtils.hasText(task.taskId()) && StringUtils.hasText(task.name())) {
                engineTaskNames.putIfAbsent(task.taskId(), task.name());
            }
        }
        TimeoutSnapshot timeouts = timeoutSnapshotForPendingTasks(allEngineTasks, allSignTasks);

        // 引擎候选（每人每审批一行）：按 businessKey→processId 去重、AFTER 批次排除；
        // 同一审批同时命中引擎源与加签源时引擎源优先（与 pendingRow 规则一致），字段不互相覆盖。
        // 同一审批上的多个任务全部收进行内 pendingTasks（#597），供客户端明确选择，不默认只留第一项。
        Map<Long, List<SynthesizedRow>> engineRowsByProcess = new LinkedHashMap<>();
        Set<Long> engineProcessIds = new HashSet<>();
        long mappedEngineRows = 0;
        for (ApprovalEngine.PendingTask task : allEngineTasks) {
            AddSignType batchType = allBatchTypeByEngineTask.get(task.taskId());
            if (batchType == AddSignType.AFTER) {
                continue;
            }
            if (!StringUtils.hasText(task.businessKey())) {
                continue;
            }
            long processId = Long.parseLong(task.businessKey());
            mappedEngineRows++;
            engineProcessIds.add(processId);
            boolean assignee = user.getUsername() != null && user.getUsername().equals(task.assignee());
            SynthesizedRow candidate = new SynthesizedRow(
                    task.createTime(),
                    SOURCE_RANK_ENGINE,
                    task.taskId(),
                    processId,
                    task.taskId(),
                    task.taskId(),
                    task.name(),
                    assignee
                            ? ProcessApprovalSupport.ACTION_KIND_APPROVE
                            : ProcessApprovalSupport.ACTION_KIND_CANDIDATE,
                    batchType == AddSignType.BEFORE);
            engineRowsByProcess.computeIfAbsent(processId, ignored -> new ArrayList<>()).add(candidate);
        }

        Map<Long, List<SynthesizedRow>> signRowsByProcess = new LinkedHashMap<>();
        Set<Long> signProcessIds = new HashSet<>();
        long mappedSignRows = 0;
        for (PendingSignTaskEvidence.SignTaskSnapshot signTask : allSignTasks) {
            Long processId = signTask.processId();
            if (processId == null) {
                continue;
            }
            mappedSignRows++;
            signProcessIds.add(processId);
            String signTaskId = ProcessApprovalSupport.signTaskId(signTask.id());
            SynthesizedRow candidate = new SynthesizedRow(
                    signTask.createTime(),
                    SOURCE_RANK_SIGN,
                    signTaskId,
                    processId,
                    signTaskId,
                    signTask.engineTaskId(),
                    engineTaskNames.get(signTask.engineTaskId()),
                    ProcessApprovalSupport.ACTION_KIND_ADD_SIGN,
                    false);
            signRowsByProcess.computeIfAbsent(processId, ignored -> new ArrayList<>()).add(candidate);
        }

        long engineDuplicates = Math.max(0L, mappedEngineRows - engineProcessIds.size());
        long signDuplicates = Math.max(0L, mappedSignRows - signProcessIds.size());
        long crossSourceOverlap = engineProcessIds.stream()
                .filter(signProcessIds::contains)
                .count();
        long engineRows = Math.max(0L, engineTotal - afterExcluded - engineDuplicates);
        long signRows = Math.max(0L, signTotal - signDuplicates);
        long total = Math.max(0L, engineRows + signRows - crossSourceOverlap);

        // 同一审批的全部候选任务按合并排序收集：主行字段取排序最优者（引擎源优先，与 pendingRow 一致），
        // pendingTasks 保留全部任务供明确选择（#597）。
        Map<Long, List<SynthesizedRow>> candidatesByProcess = new LinkedHashMap<>();
        engineRowsByProcess.forEach((processId, rows) ->
                candidatesByProcess.put(processId, new ArrayList<>(rows)));
        signRowsByProcess.forEach((processId, rows) ->
                candidatesByProcess.computeIfAbsent(processId, ignored -> new ArrayList<>()).addAll(rows));
        List<SynthesizedRow> merged = new ArrayList<>();
        for (Map.Entry<Long, List<SynthesizedRow>> entry : candidatesByProcess.entrySet()) {
            List<SynthesizedRow> rows = entry.getValue();
            rows.sort(SynthesizedRow.ORDER);
            // 主行字段仍按原口径：引擎源优先于加签源（#468），同源内按合并排序取最优。
            int primaryIndex = 0;
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).sourceRank() == SOURCE_RANK_ENGINE) {
                    primaryIndex = i;
                    break;
                }
            }
            SynthesizedRow primary = rows.get(primaryIndex);
            if (primaryIndex > 0) {
                rows.remove(primaryIndex);
                rows.add(0, primary);
            }
            merged.add(primary);
        }
        merged.sort(SynthesizedRow.ORDER);

        // 行本体只回查当前窗口候选涉及的审批行（独立实例按 processId 唯一，不再复用同一 ProcessVo）；
        // 跳过已删/缺失的审批行后继续向后物化，直到凑满 firstResult+size 条有效行或候选耗尽——
        // 窗口内缺失行不得造成短页或跳行（#461 review）；每批只回查一批候选 id，不一次取全量。
        int pageSize = (int) Math.max(0L, Math.min(page.getSize(), Integer.MAX_VALUE));
        long needed = Math.max(0L, firstResult) + pageSize;
        List<ProcessVo> materialized = new ArrayList<>();
        int cursor = 0;
        while (materialized.size() < needed && cursor < merged.size()) {
            int batchEnd = (int) Math.min(merged.size(),
                    Math.max((long) cursor + Math.max(pageSize, 1), needed));
            Map<Long, ProcessVo> rows = rowsById(merged.subList(cursor, batchEnd).stream()
                    .map(SynthesizedRow::processId)
                    .toList());
            for (int index = cursor; index < batchEnd; index++) {
                SynthesizedRow synthesized = merged.get(index);
                ProcessVo row = rows.get(synthesized.processId());
                if (row == null) {
                    continue;
                }
                row.setTaskId(synthesized.taskId());
                row.setActionKind(synthesized.actionKind());
                row.setSuspended(synthesized.suspended());
                List<ProcessTaskVo> options =
                        taskOptions(candidatesByProcess.get(synthesized.processId()), timeouts);
                row.setPendingTasks(options);
                row.setOverdue(anyOverdue(options));
                row.setAutoUrged(anyAutoUrged(options));
                materialized.add(row);
            }
            cursor = batchEnd;
        }

        int start = (int) Math.min(firstResult, materialized.size());
        int end = (int) Math.min(materialized.size(), start + pageSize);
        List<ProcessVo> records = new ArrayList<>(materialized.subList(start, end));
        markRecentUrges(records);
        return pageOf(page, total, records);
    }

    /**
     * 单条待处理行（#297，ADR 0076；#597 增 pendingTasks）：引擎源优先；本人引擎任务命中但处于
     * AFTER 批次时直接返回 {@code null}，不落到加签源；否则取本人最新一条 PENDING 加签任务
     * （id 倒序）。行上带 actionKind/挂起标记/催办标记，并把查看者在本审批上的全部待处理任务
     * 收进 {@code pendingTasks}（引擎任务按任务序、加签任务按 id 倒序），供详情明确选择。
     */
    public ProcessVo pendingRow(SysUser user, Process process) {
        if (user == null || user.getId() == null || process == null || process.getId() == null) {
            return null;
        }
        String username = user.getUsername();
        List<ApprovalEngine.CurrentTask> currentTasks = StringUtils.hasText(process.getProcessInstanceId())
                ? approvalEngine.currentTasks(process.getProcessInstanceId())
                : List.of();
        List<PendingSignTaskEvidence.SignTaskSnapshot> signTasks = new ArrayList<>(
                signTaskEvidence.pendingForProcess(process.getId()));
        signTasks.removeIf(Objects::isNull);
        Map<String, AddSignType> effectiveBatchByEngineTask = effectiveBatchTypes(signTasks);
        TimeoutSnapshot timeouts = timeoutSnapshotForCurrentTasks(currentTasks, signTasks);

        List<ProcessTaskVo> engineOptions = new ArrayList<>();
        boolean afterExcluded = false;
        if (StringUtils.hasText(username)) {
            for (ApprovalEngine.CurrentTask task : currentTasks) {
                if (task == null || !StringUtils.hasText(task.taskId())) {
                    continue;
                }
                boolean hasAssignee = StringUtils.hasText(task.assignee());
                boolean assignee = hasAssignee && username.equals(task.assignee());
                boolean mine = hasAssignee
                        ? assignee
                        : task.candidates().contains(username);
                if (!mine) {
                    continue;
                }
                AddSignType effectiveType = effectiveBatchByEngineTask.get(task.taskId());
                if (effectiveType == AddSignType.AFTER) {
                    // 后加签批次进行中：原处理人已记账通过，不再有可动作的任务面。
                    afterExcluded = true;
                    continue;
                }
                engineOptions.add(ProcessTaskVo.of(
                        task.taskId(),
                        task.name(),
                        assignee
                                ? ProcessApprovalSupport.ACTION_KIND_APPROVE
                                : ProcessApprovalSupport.ACTION_KIND_CANDIDATE,
                        effectiveType == AddSignType.BEFORE,
                        timeouts.overdue(task.taskId()),
                        timeouts.autoUrged(task.taskId())));
            }
        }
        List<ProcessTaskVo> signOptions = signTasks.stream()
                .filter(task -> task.id() != null)
                .filter(task -> effectiveBatchByEngineTask.get(task.engineTaskId()) != AddSignType.AFTER)
                .filter(task -> user.getId().equals(task.assigneeId()))
                .sorted(Comparator.comparing(PendingSignTaskEvidence.SignTaskSnapshot::id).reversed())
                .map(task -> ProcessTaskVo.of(
                        ProcessApprovalSupport.signTaskId(task.id()), null,
                        ProcessApprovalSupport.ACTION_KIND_ADD_SIGN, false,
                        timeouts.overdue(task.engineTaskId()),
                        timeouts.autoUrged(task.engineTaskId())))
                .toList();
        // 评审 OCR2 S5：AFTER 只跳过该引擎任务本身，不能因它提前返回而吞掉同一审批上仍可动作的加签任务。
        if (engineOptions.isEmpty() && signOptions.isEmpty()) {
            return null;
        }
        List<ProcessTaskVo> options = new ArrayList<>(engineOptions);
        options.addAll(signOptions);
        ProcessTaskVo primary = options.get(0);
        ProcessVo row = rowsById(List.of(process.getId())).get(process.getId());
        if (row == null) {
            return null;
        }
        row.setTaskId(primary.getTaskId());
        row.setActionKind(primary.getActionKind());
        row.setSuspended(Boolean.TRUE.equals(primary.getSuspended()));
        row.setPendingTasks(options);
        row.setOverdue(anyOverdue(options));
        row.setAutoUrged(anyAutoUrged(options));
        row.setUrged(recentUrgeProcessIds(Set.of(process.getId())).contains(process.getId()));
        return row;
    }

    /** 行内待处理任务清单：按候选排序去重（同一 taskId 只保留首次出现）。 */
    private static List<ProcessTaskVo> taskOptions(
            List<SynthesizedRow> rows, TimeoutSnapshot timeouts) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        List<ProcessTaskVo> tasks = new ArrayList<>();
        for (SynthesizedRow row : rows) {
            if (!StringUtils.hasText(row.taskId()) || !seen.add(row.taskId())) {
                continue;
            }
            tasks.add(ProcessTaskVo.of(
                    row.taskId(), row.taskName(), row.actionKind(), row.suspended(),
                    timeouts.overdue(row.engineTaskId()),
                    timeouts.autoUrged(row.engineTaskId())));
        }
        return tasks;
    }

    private static boolean anyOverdue(List<ProcessTaskVo> options) {
        return options.stream().anyMatch(option -> Boolean.TRUE.equals(option.getOverdue()));
    }

    private static boolean anyAutoUrged(List<ProcessTaskVo> options) {
        return options.stream().anyMatch(option -> Boolean.TRUE.equals(option.getAutoUrged()));
    }

    /**
     * 任务超时与自动催办标记（#603）：按计时行批量回读，把「已到期未完成」与「最近 24 小时
     * 内被超时自动催办」投影到任务上。缺计时行的旧任务/不限时节点保持未超时；加签任务沿用
     * 所属引擎任务的节点计时，非超时并行分支不显示标记。
     */
    private TimeoutSnapshot timeoutSnapshotForPendingTasks(
            List<ApprovalEngine.PendingTask> engineTasks,
            List<PendingSignTaskEvidence.SignTaskSnapshot> signTasks) {
        Set<String> taskIds = new HashSet<>();
        if (engineTasks != null) {
            for (ApprovalEngine.PendingTask task : engineTasks) {
                if (task != null && StringUtils.hasText(task.taskId())) {
                    taskIds.add(task.taskId());
                }
            }
        }
        if (signTasks != null) {
            for (PendingSignTaskEvidence.SignTaskSnapshot signTask : signTasks) {
                if (signTask != null && StringUtils.hasText(signTask.engineTaskId())) {
                    taskIds.add(signTask.engineTaskId());
                }
            }
        }
        return timeoutSnapshot(taskIds);
    }

    private TimeoutSnapshot timeoutSnapshotForCurrentTasks(
            List<ApprovalEngine.CurrentTask> engineTasks,
            List<PendingSignTaskEvidence.SignTaskSnapshot> signTasks) {
        Set<String> taskIds = new HashSet<>();
        if (engineTasks != null) {
            for (ApprovalEngine.CurrentTask task : engineTasks) {
                if (task != null && StringUtils.hasText(task.taskId())) {
                    taskIds.add(task.taskId());
                }
            }
        }
        if (signTasks != null) {
            for (PendingSignTaskEvidence.SignTaskSnapshot signTask : signTasks) {
                if (signTask != null && StringUtils.hasText(signTask.engineTaskId())) {
                    taskIds.add(signTask.engineTaskId());
                }
            }
        }
        return timeoutSnapshot(taskIds);
    }

    private TimeoutSnapshot timeoutSnapshot(Set<String> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return TimeoutSnapshot.EMPTY;
        }
        Date now = new Date();
        Date autoUrgeSince = new Date(now.getTime() - ProcessApprovalSupport.AUTO_URGE_INTERVAL.toMillis());
        Map<String, Boolean> overdue = new HashMap<>();
        Map<String, Boolean> autoUrged = new HashMap<>();
        for (ProcessTaskTimeout timeout : timeoutRepository.listByTaskIds(taskIds)) {
            if (timeout == null || !StringUtils.hasText(timeout.getTaskId())) {
                continue;
            }
            overdue.put(timeout.getTaskId(), timeout.getDueAt() != null && !timeout.getDueAt().after(now));
            autoUrged.put(timeout.getTaskId(), timeout.getLastAutoUrgeAt() != null
                    && timeout.getLastAutoUrgeAt().after(autoUrgeSince));
        }
        return new TimeoutSnapshot(overdue, autoUrged);
    }

    private record TimeoutSnapshot(Map<String, Boolean> overdueByTaskId,
                                   Map<String, Boolean> autoUrgedByTaskId) {
        private static final TimeoutSnapshot EMPTY = new TimeoutSnapshot(Map.of(), Map.of());

        private static boolean overdue(TimeoutSnapshot snapshot, String taskId) {
            return Boolean.TRUE.equals(snapshot.overdueByTaskId().get(taskId));
        }

        private static boolean autoUrged(TimeoutSnapshot snapshot, String taskId) {
            return Boolean.TRUE.equals(snapshot.autoUrgedByTaskId().get(taskId));
        }

        boolean overdue(String taskId) {
            return TimeoutSnapshot.overdue(this, taskId);
        }

        boolean autoUrged(String taskId) {
            return TimeoutSnapshot.autoUrged(this, taskId);
        }
    }

    /**
     * 处理人事实（#297，ADR 0076）：引擎当前任务的 assignee/候选人与 PENDING 加签任务。
     * 任务已有 assignee 时只收 assignee，未指派任务才收候选人（#467）；按引擎任务序
     * （每任务 assignee 先、候选人后）+ 加签任务 id 排列。不解析姓名、不查用户。
     *
     * <p>无内置 gate：调用方须先完成成员资格或单据可见性判定。
     */
    public List<HandlerEntry> handlers(Process process) {
        if (process == null) {
            return List.of();
        }
        return handlers(process.getId(), process.getProcessInstanceId());
    }

    /**
     * 处理人事实的快照重载（#301）：调用方已经取到引擎当前任务时交进来复用，本方法不再读引擎。
     * {@code null} 与空列表同义——都表示「已取、结果为空」，不回落到读引擎。语义与
     * {@link #handlers(Process)} 完全一致。
     *
     * <p>无内置 gate：调用方须先完成成员资格或单据可见性判定。
     */
    public List<HandlerEntry> handlers(Process process, List<ApprovalEngine.CurrentTask> currentTasks) {
        if (process == null) {
            return List.of();
        }
        return handlers(process.getId(), currentTasks);
    }

    private List<HandlerEntry> handlers(Long processId, String processInstanceId) {
        if (processId == null) {
            return List.of();
        }
        List<ApprovalEngine.CurrentTask> currentTasks = StringUtils.hasText(processInstanceId)
                ? approvalEngine.currentTasks(processInstanceId)
                : List.of();
        return handlers(processId, currentTasks);
    }

    /**
     * 取数之后的唯一核心（#301）：读引擎的门只有 {@link #handlers(Long, String)} 一个，
     * 快照路径与自取路径都落到这里，批次标记与加签事实的合并因此只有一份。
     */
    private List<HandlerEntry> handlers(Long processId, List<ApprovalEngine.CurrentTask> currentTasks) {
        if (processId == null) {
            return List.of();
        }
        List<ApprovalEngine.CurrentTask> validTasks = currentTasks == null
                ? List.of()
                : currentTasks.stream()
                        .filter(task -> task != null && StringUtils.hasText(task.taskId()))
                        .toList();

        // 批次标记与加签人事实同读一份按审批取回的未决快照：不再为 engineTaskIds 另查一次
        // （后者是这份快照的子集），成员资格热路径只留一条加签表 SQL。
        // 同一引擎任务同时存在 BEFORE/AFTER 时统一按 AFTER 优先归约（#302），suspended 与 afterExcluded 互斥。
        List<PendingSignTaskEvidence.SignTaskSnapshot> signTasks =
                new ArrayList<>(signTaskEvidence.pendingForProcess(processId));
        signTasks.removeIf(Objects::isNull);
        Map<String, AddSignType> effectiveBatchByEngineTask = effectiveBatchTypes(signTasks);

        List<HandlerEntry> handlers = new ArrayList<>();
        for (ApprovalEngine.CurrentTask task : validTasks) {
            AddSignType effectiveType = effectiveBatchByEngineTask.get(task.taskId());
            boolean afterExcluded = effectiveType == AddSignType.AFTER;
            boolean suspended = effectiveType == AddSignType.BEFORE;
            boolean hasAssignee = StringUtils.hasText(task.assignee());
            if (hasAssignee) {
                // 已指派任务只认实际 assignee：候选人（认领后/转办后仍留在链接里的旧候选）不是处理人。
                handlers.add(new HandlerEntry(task.assignee(), null, HandlerEntry.Source.ENGINE_ASSIGNEE,
                        task.taskId(), null, suspended, afterExcluded, null));
                continue;
            }
            for (String candidate : task.candidates()) {
                if (!StringUtils.hasText(candidate)) {
                    continue;
                }
                handlers.add(new HandlerEntry(candidate, null, HandlerEntry.Source.ENGINE_CANDIDATE,
                        task.taskId(), null, suspended, afterExcluded, null));
            }
        }

        signTasks.sort(Comparator.comparing(
                PendingSignTaskEvidence.SignTaskSnapshot::id,
                Comparator.nullsLast(Comparator.naturalOrder())));
        for (PendingSignTaskEvidence.SignTaskSnapshot signTask : signTasks) {
            handlers.add(new HandlerEntry(
                    null,
                    signTask.assigneeId(),
                    HandlerEntry.Source.ADD_SIGN,
                    signTask.engineTaskId(),
                    signTask.id() == null ? null : ProcessApprovalSupport.signTaskId(signTask.id()),
                    false,
                    false,
                    signTask.createTime()));
        }
        return handlers;
    }

    /**
     * 待处理名单的显示名（#297，ADR 0076）：{@link #handlers(Process)} 去掉 AFTER 批次排除的
     * 引擎条目，按 username 去重后的顺序。引擎条目按去重后的 username 一次批量查 SysUserService
     * （#468），找不到用户或空名退回 username；加签人按 userId 一次批查用户名，查无用户或
     * 空 username 的条目跳过。
     *
     * <p>无内置 gate：内部域服务投影，不直接暴露给 Controller；调用方须先完成成员资格或单据可见性判定。
     */
    public List<String> pendingHandlerNames(Process process) {
        if (process == null) {
            return List.of();
        }
        return pendingHandlerNames(handlers(process.getId(), process.getProcessInstanceId()));
    }

    /**
     * 待处理名单显示名的快照重载（#301）：写路径已取到引擎当前任务时交进来复用，本方法不再
     * 读引擎。{@code null} 与空列表同义，都表示「引擎侧已取、没有当前任务」——加签任务事实
     * 仍按审批照常读取，只是引擎条目为空。语义与 {@link #pendingHandlerNames(Process)} 相同。
     *
     * <p>无内置 gate：内部域服务投影，不直接暴露给 Controller；调用方须先完成成员资格或单据可见性判定。
     */
    public List<String> pendingHandlerNames(
            Process process, List<ApprovalEngine.CurrentTask> currentTasks) {
        if (process == null) {
            return List.of();
        }
        return pendingHandlerNames(handlers(process.getId(), currentTasks));
    }

    /**
     * 待处理名单显示名的窄重载（#298）：持有 {@code ProcessVo} 的读侧（业务摘要）不必为投影
     * 构造 {@code Process} 壳，也不把 VO 类型带进本包。语义与 {@link #pendingHandlerNames(Process)} 相同。
     *
     * <p>无内置 gate：调用方须先完成单据可见性/成员资格 gate；传入的 {@code processId} 与
     * {@code processInstanceId} 必须来自同一审批行，本方法不另行查库校验配对。
     */
    public List<String> pendingHandlerNames(Long processId, String processInstanceId) {
        return pendingHandlerNames(handlers(processId, processInstanceId));
    }

    /**
     * 单个引擎任务上的待处理人显示名（#603 超时自动催办目标）：只取该任务上仍可动作的
     * 待处理条目——前加签挂起的原处理人与后加签已记账通过的原处理人出局，加签人保留；
     * 并行路径/会签的每个任务各自计算，未超时分支的人不会被带入。
     *
     * <p>无内置 gate：内部域服务投影，不直接暴露给 Controller；调用方须先完成成员资格或
     * 单据可见性判定。
     */
    public List<String> pendingHandlerNamesForEngineTask(
            Process process, List<ApprovalEngine.CurrentTask> currentTasks, String engineTaskId) {
        if (process == null || process.getId() == null || !StringUtils.hasText(engineTaskId)) {
            return List.of();
        }
        List<HandlerEntry> entries = handlers(process.getId(), currentTasks).stream()
                .filter(entry -> engineTaskId.equals(entry.engineTaskId()))
                .filter(entry -> !entry.afterExcluded() && !entry.suspended())
                .toList();
        return pendingHandlerNames(entries);
    }

    private List<String> pendingHandlerNames(List<HandlerEntry> handlers) {
        if (handlers.isEmpty()) {
            return List.of();
        }
        List<Long> signUserIds = handlers.stream()
                .filter(handler -> handler.source() == HandlerEntry.Source.ADD_SIGN)
                .map(HandlerEntry::userId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, SysUser> signUsersById = new HashMap<>();
        if (!signUserIds.isEmpty()) {
            List<SysUser> signUsers = sysUserService.listByIds(signUserIds);
            if (signUsers != null) {
                for (SysUser signUser : signUsers) {
                    if (signUser != null && signUser.getId() != null) {
                        signUsersById.putIfAbsent(signUser.getId(), signUser);
                    }
                }
            }
        }

        Set<String> engineUsernames = handlers.stream()
                .filter(handler -> handler.source() != HandlerEntry.Source.ADD_SIGN)
                .filter(handler -> !handler.afterExcluded())
                .map(HandlerEntry::username)
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, String> displayNameByUsername = new HashMap<>();
        if (!engineUsernames.isEmpty()) {
            List<SysUser> engineUsers = sysUserService.listByUsernames(engineUsernames);
            if (engineUsers != null) {
                for (SysUser engineUser : engineUsers) {
                    if (engineUser != null && StringUtils.hasText(engineUser.getUsername())) {
                        displayNameByUsername.putIfAbsent(engineUser.getUsername(),
                                StringUtils.hasText(engineUser.getName())
                                        ? engineUser.getName()
                                        : engineUser.getUsername());
                    }
                }
            }
        }

        Set<String> seenUsernames = new HashSet<>();
        List<String> names = new ArrayList<>();
        for (HandlerEntry handler : handlers) {
            if (handler.afterExcluded()) {
                continue;
            }
            String username;
            String displayName;
            if (handler.source() == HandlerEntry.Source.ADD_SIGN) {
                SysUser signUser = handler.userId() == null ? null : signUsersById.get(handler.userId());
                if (signUser == null || !StringUtils.hasText(signUser.getUsername())) {
                    continue;
                }
                username = signUser.getUsername();
                displayName = StringUtils.hasText(signUser.getName())
                        ? signUser.getName()
                        : username;
            } else {
                username = handler.username();
                if (!StringUtils.hasText(username)) {
                    continue;
                }
                displayName = displayNameByUsername.getOrDefault(username, username);
            }
            if (seenUsernames.add(username)) {
                names.add(displayName);
            }
        }
        return names;
    }

    /**
     * 催办标记（process 级判定）：最近 24 小时内该审批存在 URGE 账本行，当页全部待处理行
     * （含挂起行与加签行）带上标记；URGE target 侧是姓名清单，与标记无关。
     */
    private void markRecentUrges(List<ProcessVo> records) {
        if (records.isEmpty()) {
            return;
        }
        Set<Long> processIds = records.stream()
                .map(ProcessVo::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Long> urged = recentUrgeProcessIds(processIds);
        for (ProcessVo row : records) {
            row.setUrged(urged.contains(row.getId()));
        }
    }

    private Set<Long> recentUrgeProcessIds(Set<Long> processIds) {
        if (processIds.isEmpty()) {
            return Set.of();
        }
        Date since = Date.from(Instant.now().minus(ProcessApprovalSupport.URGE_MARK_WINDOW));
        return processRecordRepository.listByProcessIdsAndActionAfter(
                        processIds,
                        ProcessApprovalSupport.ApprovalActionType.URGE.name(),
                        since)
                .stream()
                .map(ProcessRecord::getProcessId)
                .collect(Collectors.toSet());
    }

    private Map<Long, ProcessVo> rowsById(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return processRepository.listRowsByIds(distinct).stream()
                .collect(Collectors.toMap(ProcessVo::getId, Function.identity(), (first, second) -> first));
    }

    private IPage<ProcessVo> pageOf(Page<ProcessVo> page, long total, List<ProcessVo> records) {
        IPage<ProcessVo> result = new Page<>(page.getCurrent(), page.getSize(), total);
        result.setRecords(records);
        return result;
    }

    /**
     * 归约同一引擎任务上的未决加签批次类型（#302）：AFTER 优先于 BEFORE，与输入行序无关。
     * 存在任意未决 AFTER 判定为 AFTER（原处理人排除）；仅存在 BEFORE 判定为 BEFORE（挂起）；
     * 无合法批次类型则不入表。
     */
    private static Map<String, AddSignType> effectiveBatchTypes(
            List<PendingSignTaskEvidence.SignTaskSnapshot> snapshots) {
        Map<String, AddSignType> result = new HashMap<>();
        if (snapshots == null) {
            return result;
        }
        for (PendingSignTaskEvidence.SignTaskSnapshot snapshot : snapshots) {
            if (snapshot == null || !StringUtils.hasText(snapshot.engineTaskId())) {
                continue;
            }
            AddSignType candidate = AddSignType.parseOrNull(snapshot.signType());
            if (candidate == null) {
                continue;
            }
            result.merge(snapshot.engineTaskId(), candidate, AddSignType::preferAfter);
        }
        return result;
    }

    private static List<String> distinctTaskIds(List<ApprovalEngine.PendingTask> tasks) {
        return tasks.stream()
                .map(ApprovalEngine.PendingTask::taskId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    private Map<String, AddSignType> effectiveBatchTypesForTaskIds(List<String> engineTaskIds) {
        if (engineTaskIds.isEmpty()) {
            return Map.of();
        }
        if (engineTaskIds.size() <= SIGN_TASK_BATCH_LIMIT) {
            return effectiveBatchTypes(signTaskEvidence.pendingByEngineTaskIds(engineTaskIds));
        }
        List<PendingSignTaskEvidence.SignTaskSnapshot> snapshots = new ArrayList<>();
        for (int start = 0; start < engineTaskIds.size(); start += SIGN_TASK_BATCH_LIMIT) {
            int end = Math.min(engineTaskIds.size(), start + SIGN_TASK_BATCH_LIMIT);
            snapshots.addAll(signTaskEvidence.pendingByEngineTaskIds(
                    List.copyOf(engineTaskIds.subList(start, end))));
        }
        return effectiveBatchTypes(snapshots);
    }

    private static long countAfterExcluded(
            List<ApprovalEngine.PendingTask> tasks,
            Map<String, AddSignType> batchTypeByEngineTask) {
        long excluded = 0;
        for (ApprovalEngine.PendingTask task : tasks) {
            if (task != null && batchTypeByEngineTask.get(task.taskId()) == AddSignType.AFTER) {
                excluded++;
            }
        }
        return excluded;
    }
    /** 合并排序的行：创建时间倒序、引擎源在前、源内 id 倒序（只求确定，不另设语义）。 */
    private record SynthesizedRow(Date sortTime, int sourceRank, String nativeId, Long processId,
                                  String taskId, String engineTaskId, String taskName,
                                  String actionKind, boolean suspended) {

        private static final Comparator<SynthesizedRow> ORDER =
                Comparator.comparing(SynthesizedRow::sortTime,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(SynthesizedRow::sourceRank)
                        .thenComparing(SynthesizedRow::nativeId, Comparator.reverseOrder());
    }
}
