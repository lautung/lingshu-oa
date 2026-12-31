package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.page.PageWindow;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.common.engine.api.FlowableObjectNotFoundException;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.impl.runtime.ChangeActivityStateBuilderImpl;
import org.flowable.engine.impl.persistence.entity.ExecutionEntity;
import org.flowable.engine.impl.persistence.entity.ExecutionEntityManager;
import org.flowable.engine.impl.util.CommandContextUtil;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Flowable 8 待处理查询与审批完成动作。已处理列表的读证据不在这里（#186，ADR 0049：
 * 已处理按账本动作记录供给），成员资格的历史处理人也改由账本供给（#288，ADR 0068 修订
 * ADR 0011）——引擎历史不再是成员资格证据。
 */
public final class ProcessEngineApproval {

    private ProcessEngineApproval() {
    }

    public static List<Task> pendingTasks(TaskService taskService, String username, int firstResult, int maxResults) {
        // 待处理第一/二源（#288，ADR 0068 修订 ADR 0045）：assignee 或候选人之一。
        // 主排序=任务创建时间倒序；同刻由任务 id 决胜，保证翻页稳定（tiebreaker 只求确定，不另设语义）。
        return taskService.createTaskQuery()
                .taskCandidateOrAssigned(username)
                .orderByTaskCreateTime()
                .desc()
                .orderByTaskId()
                .desc()
                .listPage(firstResult, maxResults);
    }

    public static long pendingCount(TaskService taskService, String username) {
        return taskService.createTaskQuery()
                .taskCandidateOrAssigned(username)
                .count();
    }

    /**
     * 按实例 id 集合一次取回 businessKey（#181 消除逐任务查询）：实例缺失或无业务键的
     * 不进映射，调用方按 null 处理。Flowable 8 的集合查询有数量上限，这里上限取一页窗口
     * （{@value PageWindow#MAX_LIMIT}，调用方只传整页回查集合），超限显式拒绝，
     * 不把「集合不大于页」留在注释级假设里。
     */
    public static Map<String, String> businessKeys(
            RuntimeService runtimeService, Set<String> processInstanceIds) {
        if (processInstanceIds == null || processInstanceIds.isEmpty()) {
            return Map.of();
        }
        if (processInstanceIds.size() > PageWindow.MAX_LIMIT) {
            throw new IllegalArgumentException(
                    "实例 id 集合大小 " + processInstanceIds.size()
                            + " 超出批量取回上限 " + PageWindow.MAX_LIMIT
                            + "（PageWindow.MAX_LIMIT，即一页窗口）：调用方只应传单页回查集合");
        }
        return runtimeService.createProcessInstanceQuery()
                .processInstanceIds(processInstanceIds)
                .list().stream()
                .filter(instance -> StringUtils.hasText(instance.getBusinessKey()))
                .collect(Collectors.toMap(
                        ProcessInstance::getId, ProcessInstance::getBusinessKey, (first, second) -> first));
    }

    public static String start(
            RuntimeService runtimeService,
            String processDefinitionId,
            String businessKey,
            Map<String, Object> variables) {
        return runtimeService.startProcessInstanceById(processDefinitionId, businessKey, variables).getId();
    }

    public static void complete(TaskService taskService, String taskId) {
        taskService.complete(taskId);
    }

    /**
     * 处理动作本身认领（ADR 0069）：任务尚无 assignee 时把当前处理人写为 assignee，
     * 已有 assignee（含并发对手刚认领）时不动——认领冲突统一在完成动作上显式失败。
     */
    public static void claim(TaskService taskService, String taskId, String username) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task != null && !StringUtils.hasText(task.getAssignee())) {
            taskService.claim(taskId, username);
        }
    }

    /** 任务的候选用户（ADR 0069 多人来源）；没有候选返回空列表。 */
    public static List<String> candidateUsers(TaskService taskService, String taskId) {
        return taskService.getIdentityLinksForTask(taskId).stream()
                .filter(link -> IdentityLinkType.CANDIDATE.equals(link.getType()))
                .map(IdentityLink::getUserId)
                .filter(StringUtils::hasText)
                .distinct()
                .sorted()
                .toList();
    }

    /** 撤回的引擎命令（ADR 0068）：删除运行时实例，历史明确落 {@code STATE_=cancelled}。 */
    public static void cancel(RuntimeService runtimeService, String processInstanceId, String reason) {
        runtimeService.deleteProcessInstance(processInstanceId, reason);
    }

    /**
     * 转办的引擎命令（#288，ADR 0068）：任务永久改派给目标用户。转办人自己的候选身份
     * 一并移除——否则转办经手人会借候选身份继续出现在待处理并可处理，违背「只读」。
     * 其它候选人不动（他们从未处理，候选资格是节点配置）。引擎侧 setAssignee 会覆盖
     * 引擎历史的 ASSIGNEE_，这正是成员资格历史处理人改由账本供给的原因（ADR 0068）。
     */
    public static void reassign(
            TaskService taskService, String taskId, String fromUsername, String toUsername) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task == null) {
            throw new FlowableObjectNotFoundException("无法找到任务 " + taskId, Task.class);
        }
        taskService.getIdentityLinksForTask(taskId).stream()
                .filter(link -> IdentityLinkType.CANDIDATE.equals(link.getType()))
                .filter(link -> fromUsername != null && fromUsername.equals(link.getUserId()))
                .forEach(link -> taskService.deleteUserIdentityLink(taskId, fromUsername, IdentityLinkType.CANDIDATE));
        taskService.setAssignee(taskId, toUsername);
    }

    public static List<Task> currentTasks(TaskService taskService, String processInstanceId) {
        if (!StringUtils.hasText(processInstanceId)) {
            return Collections.emptyList();
        }
        return taskService.createTaskQuery().processInstanceId(processInstanceId).list();
    }

    /**
     * 批量读取多个流程实例的当前任务（评审 5107757262）：按 PageWindow.MAX_LIMIT 分片一次查回，
     * 消除异常清单按实例逐条查询。空集合或空 id 不查库。
     */
    public static List<Task> currentTasksBatch(TaskService taskService, Collection<String> processInstanceIds) {
        if (processInstanceIds == null || processInstanceIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> distinct = processInstanceIds.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Collections.emptyList();
        }
        List<Task> tasks = new ArrayList<>();
        int batchSize = (int) PageWindow.MAX_LIMIT;
        for (int start = 0; start < distinct.size(); start += batchSize) {
            int end = Math.min(distinct.size(), start + batchSize);
            tasks.addAll(taskService.createTaskQuery()
                    .processInstanceIdIn(distinct.subList(start, end))
                    .list());
        }
        return tasks;
    }

    /**
     * 拒绝终结的引擎命令（#465，ADR 0087；#598 整实例收尾）：把拒绝任务所在执行参数化迁移到
     * 流程定义的结束节点，并取消其他路径的活动执行（含并行分支与等待中的执行），记录取消原因。
     * 不修改 Flowable 仓库返回的共享 {@link BpmnModel}（并发审批共享同一缓存实例）；
     * 找不到结束节点时显式失败，不静默返回（由调用方翻译为稳定业务失败并保证账本一致）。
     * 拒绝仍以结束节点完成流程（历史落 completed），取消其他执行只记录删除原因，不改变撤回的
     * cancelled 语义（ADR 0068/0087）。
     */
    public static void rejectToEnd(
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            TaskService taskService,
            ManagementService managementService,
            String taskId,
            String cancelReason) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task == null) {
            // 任务已被并发对手处理掉：显式命名失败，绝不在共享代码里 NPE。
            throw new FlowableObjectNotFoundException("无法找到任务 " + taskId, Task.class);
        }
        BpmnModel bpmnModel = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        List<EndEvent> endEvents = bpmnModel.getMainProcess().findFlowElementsOfType(EndEvent.class);
        if (endEvents == null || endEvents.isEmpty()) {
            throw new MissingEndEventException(
                    "流程定义 " + task.getProcessDefinitionId() + " 缺少结束节点，无法拒绝终结任务 " + taskId);
        }
        if (!StringUtils.hasText(task.getExecutionId())) {
            throw new FlowableException("任务 " + taskId + " 缺少执行信息，无法拒绝终结");
        }
        String endEventId = endEvents.get(0).getId();
        managementService.executeCommand(commandContext -> {
            ExecutionEntityManager executionEntityManager = CommandContextUtil.getExecutionEntityManager(commandContext);
            ExecutionEntity processInstance = executionEntityManager.findById(task.getProcessInstanceId());
            if (processInstance == null) {
                throw new FlowableObjectNotFoundException(
                        "无法找到流程实例 " + task.getProcessInstanceId(), ProcessInstance.class);
            }
            Set<String> keptExecutionIds = keptExecutionIds(executionEntityManager, task.getExecutionId());
            Map<String, Integer> depthById = new HashMap<>();
            depthById.put(processInstance.getId(), 0);
            List<ExecutionEntity> otherExecutions = new ArrayList<>();
            for (ExecutionEntity execution : executionEntityManager
                    .findChildExecutionsByProcessInstanceId(task.getProcessInstanceId())) {
                if (execution != null && !execution.isDeleted() && !keptExecutionIds.contains(execution.getId())) {
                    otherExecutions.add(execution);
                }
            }
            otherExecutions.sort(Comparator.comparingInt(
                    (ExecutionEntity execution) -> executionDepth(execution, executionEntityManager, depthById))
                    .reversed());
            for (ExecutionEntity execution : otherExecutions) {
                cancelCallActivitySubProcessInstance(executionEntityManager, execution, cancelReason);
                executionEntityManager.deleteExecutionAndRelatedData(
                        execution, cancelReason, false, false, true, execution.getCurrentFlowElement());
            }
            ChangeActivityStateBuilderImpl builder =
                    (ChangeActivityStateBuilderImpl) runtimeService.createChangeActivityStateBuilder();
            builder.processInstanceId(task.getProcessInstanceId())
                    .moveExecutionToActivityId(task.getExecutionId(), endEventId);
            CommandContextUtil.getProcessEngineConfiguration(commandContext).getDynamicStateManager()
                    .moveExecutionState(builder, commandContext);
            return null;
        });
    }

    /**
     * 取消其他执行时先级联取消 CallActivity 关联的独立子流程实例（评审 OCR2 S2）：
     * {@code deleteExecutionAndRelatedData} 只删当前流程实例树，不处理执行通过
     * {@code getSubProcessInstance()} 指向的独立流程实例，否则主实例 completed 后子流程仍存活。
     * 用 {@code deleteProcessInstanceExecutionEntity} 直接按 cancel 语义收尾，避免父 callActivity
     * 的 completing 回调把即将删除的父执行继续推进。
     */
    private static void cancelCallActivitySubProcessInstance(
            ExecutionEntityManager executionEntityManager, ExecutionEntity execution, String cancelReason) {
        if (execution == null) {
            return;
        }
        ExecutionEntity subProcessInstance = execution.getSubProcessInstance();
        if (subProcessInstance != null && !subProcessInstance.isDeleted()) {
            executionEntityManager.deleteProcessInstanceExecutionEntity(
                    subProcessInstance.getId(), null, cancelReason, false, true, false);
        }
    }

    /** 拒绝任务所在执行及其祖先执行：取消其他执行时保留这条链，避免把拒绝任务本身一并删除。 */
    private static Set<String> keptExecutionIds(
            ExecutionEntityManager executionEntityManager, String executionId) {
        Set<String> kept = new HashSet<>();
        ExecutionEntity current = executionEntityManager.findById(executionId);
        while (current != null && kept.add(current.getId())) {
            if (current.isProcessInstanceType() || !StringUtils.hasText(current.getParentId())) {
                break;
            }
            current = executionEntityManager.findById(current.getParentId());
        }
        return kept;
    }

    /** 执行在流程实例树中的深度：取消时先删叶子再删父执行，避免留下孤儿运行时行。 */
    private static int executionDepth(
            ExecutionEntity execution, ExecutionEntityManager executionEntityManager, Map<String, Integer> cache) {
        if (execution == null) {
            return 0;
        }
        Integer cached = cache.get(execution.getId());
        if (cached != null) {
            return cached;
        }
        int depth = !StringUtils.hasText(execution.getParentId())
                ? 0
                : 1 + executionDepth(executionEntityManager.findById(execution.getParentId()),
                        executionEntityManager, cache);
        cache.put(execution.getId(), depth);
        return depth;
    }

    /** 流程定义缺少结束节点：显式失败，避免任务留在活动态而账本已被写成拒绝。 */
    public static class MissingEndEventException extends FlowableException {
        public MissingEndEventException(String message) {
            super(message);
        }
    }
}
