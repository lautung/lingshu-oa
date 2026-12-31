package com.lautung.lingshu.oa.process.timeout;

import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import com.lautung.lingshu.oa.process.pending.PendingWorklist;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTaskTimeoutRepository;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * 超时自动催办调度扫描（#603，审批二期 P5a）：复用 Spring 调度，扫描已到期且未被关闭的
 * 任务计时行，逐条在独立事务内按全局锁序 {@code oa_process} → 计时行 处理：
 *
 * <ol>
 *   <li>先锁 {@code oa_process} 主行，再复核审批仍为审批中、任务仍是引擎当前活动任务；</li>
 *   <li>只按该任务当前仍可动作的待处理人写一条 {@code AUTO_URGE} 系统账本（与手动整单
 *       {@code URGE} 区分来源），未到期分支与其他任务的处理人不被带入；</li>
 *   <li>计时行的 {@code last_auto_urge_at} 以条件更新抢占（未关闭且从未催办或距上次满 24
 *       小时），多实例并发扫描同一任务时数据库层只允许一个赢家，保证单次生效；</li>
 *   <li>任务已完成或审批已终态时只条件关闭计时行，不写催办记录；</li>
 *   <li>任一条异常只记日志并回滚该条，不阻断其余任务。</li>
 * </ol>
 */
@Service
public class ProcessTimeoutAutoUrgeRunner {

    private static final Logger log = LoggerFactory.getLogger(ProcessTimeoutAutoUrgeRunner.class);
    private static final long AUTO_URGE_INTERVAL_MS = ProcessApprovalSupport.AUTO_URGE_INTERVAL.toMillis();

    private final OaProcessTaskTimeoutRepository timeoutRepository;
    private final OaProcessRepository processRepository;
    private final ApprovalEngine approvalEngine;
    private final PendingWorklist pendingWorklist;
    private final OaProcessRecordService processRecordService;
    private final TransactionTemplate transactionTemplate;

    public ProcessTimeoutAutoUrgeRunner(
            OaProcessTaskTimeoutRepository timeoutRepository,
            OaProcessRepository processRepository,
            ApprovalEngine approvalEngine,
            PendingWorklist pendingWorklist,
            OaProcessRecordService processRecordService,
            PlatformTransactionManager transactionManager) {
        this.timeoutRepository = timeoutRepository;
        this.processRepository = processRepository;
        this.approvalEngine = approvalEngine;
        this.pendingWorklist = pendingWorklist;
        this.processRecordService = processRecordService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(
            fixedDelayString = "${lingshu.oa.process.timeout-urge.interval-ms:60000}",
            initialDelayString = "${lingshu.oa.process.timeout-urge.interval-ms:60000}")
    public void runDueAutoUrges() {
        try {
            executeDue(new Date());
        } catch (RuntimeException failure) {
            log.warn("Unable to scan overdue approval tasks", failure);
        }
    }

    /**
     * 处理所有到期待自动催办的任务计时行，返回本次真正写入自动催办记录的数量。
     * 测试可直接传入固定业务时刻，不依赖调度线程；两个实例/线程共享数据库时同一任务同一
     * 24 小时窗口只有一条记录会落库。
     */
    public int executeDue(Date now) {
        if (now == null) {
            return 0;
        }
        Date threshold = new Date(now.getTime() - AUTO_URGE_INTERVAL_MS);
        List<ProcessTaskTimeout> due = timeoutRepository.listDue(now, threshold);
        int urged = 0;
        for (ProcessTaskTimeout row : due) {
            if (row == null || row.getId() == null || row.getProcessId() == null) {
                continue;
            }
            try {
                Boolean written = transactionTemplate.execute(
                        status -> autoUrgeOne(row, now, threshold));
                if (Boolean.TRUE.equals(written)) {
                    urged++;
                }
            } catch (RuntimeException failure) {
                log.warn("Overdue task auto urge failed timeoutId={} taskId={}",
                        row.getId(), row.getTaskId(), failure);
            }
        }
        return urged;
    }

    /** 单条计时行的自动催办事务；返回 true 表示本次成功写入 AUTO_URGE 账本。 */
    private boolean autoUrgeOne(ProcessTaskTimeout timeout, Date now, Date threshold) {
        // 获锁前无非锁读：事务内第一条 DB 查询即锁 oa_process 主行（与审批动作同一锁序）。
        Process process = processRepository.findByIdForUpdate(timeout.getProcessId()).orElse(null);
        if (process == null || !Integer.valueOf(1).equals(process.getStatus())
                || !StringUtils.hasText(process.getProcessInstanceId())) {
            timeoutRepository.closeIfOpen(timeout.getId(), now);
            return false;
        }
        List<ApprovalEngine.CurrentTask> currentTasks =
                approvalEngine.currentTasks(process.getProcessInstanceId());
        boolean stillPending = currentTasks.stream()
                .anyMatch(task -> task != null && timeout.getTaskId().equals(task.taskId()));
        if (!stillPending) {
            // 任务已完成：只关闭计时行，不再提醒已完成的任务。
            timeoutRepository.closeIfOpen(timeout.getId(), now);
            return false;
        }
        List<String> targetNames = pendingWorklist.pendingHandlerNamesForEngineTask(
                process, currentTasks, timeout.getTaskId());
        if (targetNames.isEmpty()) {
            return false;
        }
        if (!timeoutRepository.claimAutoUrge(timeout.getId(), threshold, now)) {
            // 条件更新未命中：另一实例已抢占该 24 小时窗口，本侧确定不写记录。
            return false;
        }
        String joinedTargetNames = ProcessApprovalSupport.truncateTargetNames(
                String.join("、", targetNames));
        processRecordService.recordSystem(
                timeout.getProcessId(),
                ProcessApprovalSupport.ApprovalAction.autoUrge(joinedTargetNames));
        return true;
    }
}
