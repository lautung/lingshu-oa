package com.lautung.lingshu.oa.process.approval;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test adapter for the approval engine port: delegates to the real Flowable adapter, and can
 * assert write order at the engine boundary or fail the next command.
 */
public class TestApprovalEngine implements ApprovalEngine {

    private final FlowableApprovalEngine delegate;
    private final JdbcTemplate jdbcTemplate;

    private boolean failNextStart;
    private boolean failNextComplete;
    private boolean checkStartOrder;
    private int expectedAttachmentCount = -1;
    private boolean checkDecisionRecordBeforeCurrentTasks;
    private boolean skipNextCurrentTasksCheck;
    private Long expectedRecordlessProcessId;

    /** currentTasks 调用次数（#301）：钉写路径「同一时刻只读一次引擎」。 */
    private final AtomicInteger currentTasksCalls = new AtomicInteger();
    /** 进入引擎写（complete / rejectToEnd / reassign）那一刻的 currentTasks 次数（#301/#306）：钉「授权读在引擎写之前」。 */
    private final AtomicInteger currentTasksCallsAtEngineWrite = new AtomicInteger(-1);

    public TestApprovalEngine(FlowableApprovalEngine delegate, JdbcTemplate jdbcTemplate) {
        this.delegate = delegate;
        this.jdbcTemplate = jdbcTemplate;
    }

    public void reset() {
        failNextStart = false;
        failNextComplete = false;
        checkStartOrder = false;
        expectedAttachmentCount = -1;
        checkDecisionRecordBeforeCurrentTasks = false;
        skipNextCurrentTasksCheck = false;
        expectedRecordlessProcessId = null;
        currentTasksCalls.set(0);
        currentTasksCallsAtEngineWrite.set(-1);
    }

    /** 引擎任务读的累计次数（#301），断言前先 {@link #resetCurrentTasksCalls()} 归零。 */
    public int currentTasksCalls() {
        return currentTasksCalls.get();
    }

    public void resetCurrentTasksCalls() {
        currentTasksCalls.set(0);
        currentTasksCallsAtEngineWrite.set(-1);
    }

    /**
     * 进入引擎写之前的 currentTasks 次数（#301）：处理审批/转办的授权读必须在 {@code complete}、
     * {@code rejectToEnd} 或 {@code reassign} 之前，这个值等于 1 才说明没有为了凑「每请求一次」把授权挪到写之后。
     *
     * @throws IllegalStateException 引擎写从未发生——用哨兵值 -1 会让「没走到写」和
     *     「写前读了 0 次」混成同一个断言失败，指错方向
     */
    public int currentTasksCallsAtEngineWrite() {
        int calls = currentTasksCallsAtEngineWrite.get();
        if (calls < 0) {
            throw new IllegalStateException(
                    "引擎写尚未发生（complete / rejectToEnd / reassign 都没调用），无法断言写前的引擎读次数");
        }
        return calls;
    }

    public void failNextStart() {
        failNextStart = true;
    }

    public void failNextComplete() {
        failNextComplete = true;
    }

    public void expectLedgerAndAttachmentsBeforeStart(int attachmentCount) {
        checkStartOrder = true;
        expectedAttachmentCount = attachmentCount;
    }

    public void expectDecisionRecordBeforeCurrentTasks() {
        checkDecisionRecordBeforeCurrentTasks = true;
        // Membership resolves first through the same engine seam; the ordered read is the next-task read.
        skipNextCurrentTasksCheck = true;
    }

    public void expectNoDecisionRecordBeforeComplete(Long processId) {
        expectedRecordlessProcessId = processId;
    }

    @Override
    public String start(String processDefinitionId, String businessKey, Map<String, Object> variables) {
        if (failNextStart) {
            failNextStart = false;
            throw new IllegalStateException("Approval engine start failed for test");
        }
        if (checkStartOrder) {
            Long processCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM oa_process WHERE id = ?", Long.class, Long.valueOf(businessKey));
            if (processCount == null || processCount != 1L) {
                throw new AssertionError("engine start 前账本尚未写入");
            }
            if (expectedAttachmentCount >= 0) {
                Long attachedCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM oa_attachment WHERE process_id = ? AND status = 'ATTACHED'",
                        Long.class,
                        Long.valueOf(businessKey));
                if (attachedCount == null || attachedCount != expectedAttachmentCount) {
                    throw new AssertionError("engine start 前附件尚未全部绑定");
                }
            }
            Long recordCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ?",
                    Long.class,
                    Long.valueOf(businessKey));
            if (recordCount == null || recordCount != 0L) {
                throw new AssertionError("engine start 前不应写入流转记录");
            }
        }
        return delegate.start(processDefinitionId, businessKey, variables);
    }

    @Override
    public void claim(String taskId, String username) {
        delegate.claim(taskId, username);
    }

    @Override
    public void complete(String taskId) {
        // 进入引擎写那一刻的读次数（#301）：处理审批的授权读必须在写之前完成。
        currentTasksCallsAtEngineWrite.set(currentTasksCalls.get());
        if (failNextComplete) {
            failNextComplete = false;
            throw new IllegalStateException("Approval engine complete failed for test");
        }
        if (expectedRecordlessProcessId != null) {
            Long decisionCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM oa_process_record WHERE process_id = ? "
                            + "AND description IN ('已通过', '已拒绝')",
                    Long.class,
                    expectedRecordlessProcessId);
            if (decisionCount == null || decisionCount != 0L) {
                throw new AssertionError("engine complete 前不应写入本次处理记录");
            }
        }
        delegate.complete(taskId);
    }

    @Override
    public void rejectToEnd(String taskId) {
        // 与 complete 同口径（#301）：拒绝也是引擎写，授权读必须在它之前。
        currentTasksCallsAtEngineWrite.set(currentTasksCalls.get());
        delegate.rejectToEnd(taskId);
    }

    @Override
    public void rejectToEnd(String taskId, String cancelReason) {
        // 与 complete 同口径（#301）：拒绝也是引擎写，授权读必须在它之前。
        currentTasksCallsAtEngineWrite.set(currentTasksCalls.get());
        delegate.rejectToEnd(taskId, cancelReason);
    }

    @Override
    public void cancel(String processInstanceId, String reason) {
        delegate.cancel(processInstanceId, reason);
    }

    @Override
    public List<CurrentTask> currentTasks(String processInstanceId) {
        currentTasksCalls.incrementAndGet();
        if (checkDecisionRecordBeforeCurrentTasks) {
            if (skipNextCurrentTasksCheck) {
                skipNextCurrentTasksCheck = false;
            } else {
                Long decisionCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM oa_process_record r "
                                + "JOIN oa_process p ON p.id = r.process_id "
                                + "WHERE p.process_instance_id = ? AND r.description IN ('已通过', '已拒绝')",
                        Long.class,
                        processInstanceId);
                if (decisionCount == null || decisionCount == 0) {
                    throw new AssertionError("读取下一任务前本次处理记录尚未写入");
                }
            }
        }
        return delegate.currentTasks(processInstanceId);
    }

    @Override
    public List<PendingTask> pendingTasks(String username, int firstResult, int maxResults) {
        return delegate.pendingTasks(username, firstResult, maxResults);
    }

    @Override
    public long pendingCount(String username) {
        return delegate.pendingCount(username);
    }

    @Override
    public java.util.Map<String, List<CurrentTask>> currentTasksByProcessInstanceIds(
            java.util.Collection<String> processInstanceIds) {
        return delegate.currentTasksByProcessInstanceIds(processInstanceIds);
    }

    @Override
    public CountersignContext countersignContext(String processInstanceId, String taskId) {
        return delegate.countersignContext(processInstanceId, taskId);
    }

    @Override
    public String taskNodeId(String taskId) {
        return delegate.taskNodeId(taskId);
    }

    @Override
    public void reassign(String taskId, String fromUsername, String toUsername) {
        // 与 complete / rejectToEnd 同口径（#306）：改派也是引擎写，鉴权读必须在它之前。
        currentTasksCallsAtEngineWrite.set(currentTasksCalls.get());
        delegate.reassign(taskId, fromUsername, toUsername);
    }
}
