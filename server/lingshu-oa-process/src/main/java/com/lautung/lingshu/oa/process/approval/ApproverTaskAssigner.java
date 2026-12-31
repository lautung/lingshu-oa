package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTaskTimeout;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.exception.ProcessBlockRecorder;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.OaProcessTaskTimeoutRepository;
import com.lautung.lingshu.oa.process.timeout.ProcessTimeoutPolicy;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * TASK_CREATED 时按部署里冻结的 sidecar 给任务下发审批人（ADR 0069，#285）。
 * 只在命中规则时动作：解析成一人直接 setAssignee（覆盖 BPMN assignee——规则优先），
 * 解析成多人清掉 BPMN assignee 后按候选用户下发（分叉看解析人数，不看来源类型）；
 * 未命中节点 / 无 sidecar 的部署一律 no-op。
 *
 * <p>会签节点（#599）由 BPMN 并行多实例按进入节点时冻结的名单逐任务指派 assignee，
 * 本监听器不接管，避免把整份名单压成候选/单指派。
 *
 * <p>解析失败抛 {@link com.lautung.lingshu.oa.framework.config.exception.BusinessException}，
 * 监听器 isFailOnException=true，事务回滚——与抄送的 warn-and-continue 不同，绝不静默生成无人任务。
 */
@Component
public class ApproverTaskAssigner {

    private static final Logger log = LoggerFactory.getLogger(ApproverTaskAssigner.class);

    private final ApproverSidecarReader sidecarReader;
    private final ApproverResolver resolver;
    private final ApproverInitiatorLookup initiatorLookup;
    private final ApproverBackupRecorder backupRecorder;
    private final TaskService taskService;
    private final ProcessBlockRecorder blockRecorder;
    private final OaProcessTaskTimeoutRepository timeoutRepository;

    public ApproverTaskAssigner(
            ApproverSidecarReader sidecarReader,
            ApproverResolver resolver,
            ApproverInitiatorLookup initiatorLookup,
            ApproverBackupRecorder backupRecorder,
            TaskService taskService,
            ProcessBlockRecorder blockRecorder,
            OaProcessTaskTimeoutRepository timeoutRepository) {
        this.sidecarReader = sidecarReader;
        this.resolver = resolver;
        this.initiatorLookup = initiatorLookup;
        this.backupRecorder = backupRecorder;
        this.taskService = taskService;
        this.blockRecorder = blockRecorder;
        this.timeoutRepository = timeoutRepository;
    }

    /** TASK_CREATED 的触发记录：监听器只负责抽取，语义都在这里。 */
    public record Trigger(String processDefinitionId, String taskDefinitionKey, String taskId,
                          String businessKey, Date createTime) {

        /** 兼容旧测试/调用方的 4 参数形状：无任务创建时刻（不记超时计时）。 */
        public Trigger(String processDefinitionId, String taskDefinitionKey, String taskId,
                       String businessKey) {
            this(processDefinitionId, taskDefinitionKey, taskId, businessKey, null);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyOnTaskCreated(Trigger trigger) {
        if (!StringUtils.hasText(trigger.processDefinitionId()) || !StringUtils.hasText(trigger.taskDefinitionKey())) {
            return;
        }
        List<ApproverSidecar.SidecarRule> rules = sidecarReader.frozenRules(trigger.processDefinitionId());
        ApproverSidecar.SidecarRule rule = rules.stream()
                .filter(candidate -> trigger.taskDefinitionKey().equals(candidate.taskDefinitionKey()))
                .findFirst()
                .orElse(null);
        if (rule == null) {
            // 没配规则的节点沿用 BPMN assignee（规则覆盖 assignee，反之不接管）。
            return;
        }
        recordTaskTimeout(trigger, rule);
        if (rule.countersign()) {
            // 会签节点（#599）由 BPMN 并行多实例按冻结名单逐任务指派 assignee，
            // 监听器不再覆盖（否则会把整份名单压成候选/单指派）。
            return;
        }
        Long processId = initiatorLookup.parseProcessId(trigger.businessKey());
        ApproverResolver.ResolvedApprovers resolved;
        try {
            String initiatorUsername = initiatorLookup.requireUsername(processId);
            ConditionSnapshot snapshot = ApproverInitiatorLookup.requiresSnapshot(rule)
                    ? initiatorLookup.conditionSnapshot(processId) : null;
            resolved = resolver.resolve(rule, initiatorUsername, snapshot);
        } catch (BusinessException failure) {
            blockRecorder.recordBlocked(processId, rule, failure);
            throw failure;
        }
        backupRecorder.recordIfUsed(processId, rule, resolved);
        if (resolved.candidate()) {
            // 规则覆盖 BPMN assignee：解析成多人时清掉写死的 assignee，按候选用户下发。
            var task = taskService.createTaskQuery().taskId(trigger.taskId()).singleResult();
            if (task != null && StringUtils.hasText(task.getAssignee())) {
                taskService.setAssignee(trigger.taskId(), null);
            }
            resolved.usernames().forEach(username ->
                    taskService.addUserIdentityLink(trigger.taskId(), username, IdentityLinkType.CANDIDATE));
            log.info("审批任务按候选用户下发 taskDefinitionKey={} taskId={} candidates={}",
                    trigger.taskDefinitionKey(), trigger.taskId(), resolved.usernames());
        } else {
            taskService.setAssignee(trigger.taskId(), resolved.usernames().get(0));
            log.info("审批任务已解析指派 taskDefinitionKey={} taskId={} assignee={}",
                    trigger.taskDefinitionKey(), trigger.taskId(), resolved.usernames().get(0));
        }
    }

    /**
     * 任务收到时间的逐任务超时计时（#603）：只在冻结规则带 timeLimitHours 时落行，到期时刻
     * 按自然小时精确相加（不折算工作日、含周末与节假日）；并行路径与会签多实例的每个
     * 任务各自一行。未配置时限或旧产物不写行，待处理行因此保持未超时。
     */
    private void recordTaskTimeout(Trigger trigger, ApproverSidecar.SidecarRule rule) {
        if (!rule.hasTimeLimit() || trigger.createTime() == null) {
            return;
        }
        Long processId = initiatorLookup.parseProcessId(trigger.businessKey());
        ProcessTaskTimeout timeout = new ProcessTaskTimeout();
        timeout.setProcessId(processId);
        timeout.setTaskId(trigger.taskId());
        timeout.setNodeKey(trigger.taskDefinitionKey());
        timeout.setTimeLimitHours(rule.timeLimitHours());
        timeout.setDueAt(ProcessTimeoutPolicy.dueAt(trigger.createTime(), rule.timeLimitHours()));
        timeoutRepository.save(timeout);
    }
}
