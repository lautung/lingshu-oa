package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.publication.ApproverSidecar;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.flowable.engine.TaskService;
import org.flowable.engine.RuntimeService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * TASK_CREATED 时按部署里冻结的 sidecar 给任务下发审批人（ADR 0069，#285）。
 * 只在命中规则时动作：解析成一人直接 setAssignee（覆盖 BPMN assignee——规则优先），
 * 解析成多人清掉 BPMN assignee 后按候选用户下发（分叉看解析人数，不看来源类型）；
 * 未命中节点 / 无 sidecar 的部署一律 no-op。
 *
 * <p>解析失败抛 {@link BusinessException}，监听器 isFailOnException=true，事务回滚——
 * 与抄送的 warn-and-continue 不同，绝不静默生成无人任务。
 *
 * <p>发起人回读经 {@link ProcessOrgReadRepository} 的新 SQL（XML 显式存活过滤，ADR 0050/0086：
 * 审批行与发起人账号都只认未删；发起人账号沿用原 SQL 不筛启用状态，停用发起人仍可解析）。
 */
@Component
public class ApproverTaskAssigner {

    private static final Logger log = LoggerFactory.getLogger(ApproverTaskAssigner.class);

    private final ApproverSidecarReader sidecarReader;
    private final ApproverResolver resolver;
    private final TaskService taskService;
    private final RuntimeService runtimeService;
    private final ProcessOrgReadRepository orgReadRepository;

    public ApproverTaskAssigner(
            ApproverSidecarReader sidecarReader,
            ApproverResolver resolver,
            TaskService taskService,
            RuntimeService runtimeService,
            ProcessOrgReadRepository orgReadRepository) {
        this.sidecarReader = sidecarReader;
        this.resolver = resolver;
        this.taskService = taskService;
        this.runtimeService = runtimeService;
        this.orgReadRepository = orgReadRepository;
    }

    /** TASK_CREATED 的触发记录：监听器只负责抽取，语义都在这里。 */
    public record Trigger(String processDefinitionId, String taskDefinitionKey, String taskId, String businessKey) {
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
        Long processId = parseProcessId(trigger.businessKey());
        String initiatorUsername = initiatorUsername(processId);
        ConditionSnapshot snapshot = requiresSnapshot(rule) ? conditionSnapshot(processId) : null;
        ApproverResolver.ResolvedApprovers resolved = resolver.resolve(rule, initiatorUsername, snapshot);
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

    /** 发起人用户名：businessKey=oa_process.id → user_id → username（发起动作都经 ApprovalWriter）。 */
    private String initiatorUsername(Long processId) {
        // ADR 0050：手写 SQL 不吃 @TableLogic，oa_process/sys_user 直读的存活过滤显式写进新 XML。
        Long userId = orgReadRepository.findProcessApplicantId(processId).orElse(null);
        if (userId == null) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        String username = orgReadRepository.findAliveUsernameById(userId).orElse(null);
        if (username == null) {
            throw new BusinessException(201, "审批人无法解析：发起人不存在");
        }
        return username;
    }

    private static Long parseProcessId(String businessKey) {
        if (!StringUtils.hasText(businessKey)) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
        try {
            return Long.parseLong(businessKey.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(201, "审批人无法解析：审批缺少发起记录");
        }
    }

    /** 原部门/目标部门负责人来源需要发起时冻结的条件字段快照取部门标识（#595）。 */
    private static boolean requiresSnapshot(ApproverSidecar.SidecarRule rule) {
        ApproverSourceType sourceType = ApproverSourceType.of(rule.sourceType());
        return sourceType != null && sourceType.deptField() != null;
    }

    private ConditionSnapshot conditionSnapshot(Long processId) {
        String json = orgReadRepository.findConditionSnapshotByProcessId(processId).orElse(null);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return ConditionSnapshot.parse(json);
        } catch (IllegalArgumentException invalid) {
            log.warn("审批条件字段快照无法解析 processId={}", processId);
            return null;
        }
    }
}
