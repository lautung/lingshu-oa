package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.ProcessEngineApproval;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * ApprovalEngine 的 Flowable 适配器。写入与读取证据都走 {@link ProcessEngineApproval}，
 * 后者仍是唯一的 Flowable 调用点。
 */
@Component
public class FlowableApprovalEngine implements ApprovalEngine {

    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final TaskService taskService;
    private final ManagementService managementService;
    private final OaProcessAddSignTaskRepository addSignTaskRepository;
    private final SysUserService sysUserService;

    public FlowableApprovalEngine(
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            TaskService taskService,
            ManagementService managementService,
            OaProcessAddSignTaskRepository addSignTaskRepository,
            SysUserService sysUserService) {
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.taskService = taskService;
        this.managementService = managementService;
        this.addSignTaskRepository = addSignTaskRepository;
        this.sysUserService = sysUserService;
    }

    @Override
    public String start(String processDefinitionId, String businessKey, Map<String, Object> variables) {
        return ProcessEngineApproval.start(runtimeService, processDefinitionId, businessKey, variables);
    }

    @Override
    public void complete(String taskId) {
        ProcessEngineApproval.complete(taskService, taskId);
    }

    @Override
    public void claim(String taskId, String username) {
        ProcessEngineApproval.claim(taskService, taskId, username);
    }

    @Override
    public void rejectToEnd(String taskId) {
        rejectToEnd(taskId, ProcessApprovalSupport.REJECT_CANCEL_REASON);
    }

    @Override
    public void rejectToEnd(String taskId, String cancelReason) {
        ProcessEngineApproval.rejectToEnd(
                runtimeService, repositoryService, taskService, managementService, taskId, cancelReason);
    }

    @Override
    public void cancel(String processInstanceId, String reason) {
        ProcessEngineApproval.cancel(runtimeService, processInstanceId, reason);
    }

    @Override
    public void reassign(String taskId, String fromUsername, String toUsername) {
        ProcessEngineApproval.reassign(taskService, taskId, fromUsername, toUsername);
    }

    @Override
    public List<CurrentTask> currentTasks(String processInstanceId) {
        return ProcessEngineApproval.currentTasks(taskService, processInstanceId).stream()
                .map(this::toCurrentTask)
                .toList();
    }

    @Override
    public Map<String, List<CurrentTask>> currentTasksByProcessInstanceIds(
            Collection<String> processInstanceIds) {
        Map<String, List<CurrentTask>> grouped = new java.util.LinkedHashMap<>();
        if (processInstanceIds == null) {
            return grouped;
        }
        for (String instanceId : processInstanceIds) {
            if (StringUtils.hasText(instanceId)) {
                grouped.put(instanceId, new ArrayList<>());
            }
        }
        if (grouped.isEmpty()) {
            return grouped;
        }
        for (Task task : ProcessEngineApproval.currentTasksBatch(taskService, grouped.keySet())) {
            List<CurrentTask> list = grouped.computeIfAbsent(task.getProcessInstanceId(), key -> new ArrayList<>());
            list.add(toCurrentTask(task));
        }
        return grouped;
    }

    private CurrentTask toCurrentTask(Task task) {
        return new CurrentTask(
                task.getId(),
                task.getAssignee(),
                // 评审 5107757256：已指派任务在消费方都会被忽略候选人，跳过 identity links 查询。
                StringUtils.hasText(task.getAssignee())
                        ? List.of()
                        : ProcessEngineApproval.candidateUsers(taskService, task.getId()),
                task.getName(),
                task.getTaskDefinitionKey());
    }

    @Override
    public String taskNodeId(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            return null;
        }
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        return task == null ? null : task.getTaskDefinitionKey();
    }

    @Override
    public List<PendingTask> pendingTasks(String username, int firstResult, int maxResults) {
        List<Task> tasks = ProcessEngineApproval.pendingTasks(taskService, username, firstResult, maxResults);
        // businessKey 按实例 id 集合一次取回（#181）：端口签名不变，批量化收在实现内部。
        // 深页窗口（firstResult + size）可能超过 Flowable 集合查询上限（PageWindow.MAX_LIMIT），
        // 按上限分片回查；分片只影响查询次数，不影响行集合与顺序。
        Set<String> instanceIds = tasks.stream()
                .map(Task::getProcessInstanceId)
                .collect(Collectors.toSet());
        List<String> idList = new ArrayList<>(instanceIds);
        Map<String, String> businessKeys = new HashMap<>();
        int batchSize = (int) PageWindow.MAX_LIMIT;
        for (int start = 0; start < idList.size(); start += batchSize) {
            int end = Math.min(idList.size(), start + batchSize);
            businessKeys.putAll(ProcessEngineApproval.businessKeys(
                    runtimeService, Set.copyOf(idList.subList(start, end))));
        }
        return tasks.stream()
                .map(task -> new PendingTask(
                        task.getId(),
                        task.getProcessInstanceId(),
                        businessKeys.get(task.getProcessInstanceId()),
                        task.getAssignee(),
                        task.getCreateTime(),
                        task.getName()))
                .toList();
    }

    @Override
    public long pendingCount(String username) {
        return ProcessEngineApproval.pendingCount(taskService, username);
    }

    @Override
    public CountersignContext countersignContext(String processInstanceId, String taskId) {
        if (!StringUtils.hasText(processInstanceId) || !StringUtils.hasText(taskId)) {
            return null;
        }
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task == null) {
            return null;
        }
        String nodeKey = task.getTaskDefinitionKey();
        Object rawRoster = runtimeService.getVariable(
                processInstanceId, CountersignRosterBean.rosterVariable(nodeKey));
        List<String> roster = CountersignRosterBean.readRoster(rawRoster);
        List<Task> sameNodeTasks = taskService.createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(nodeKey)
                .list();
        Set<String> assignees = sameNodeTasks.stream()
                .map(Task::getAssignee)
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 评审 5107757254：同节点已有待处理任务还要包含挂在本节点引擎任务上的 PENDING 加签任务处理人，
        // 否则先加签再转办/改派可绕过会签「重复替代」校验（加签挂起时引擎任务仍归原处理人）。
        List<String> sameNodeTaskIds = sameNodeTasks.stream()
                .map(Task::getId)
                .filter(Objects::nonNull)
                .toList();
        if (!sameNodeTaskIds.isEmpty()) {
            List<ProcessAddSignTask> pendingSignTasks =
                    addSignTaskRepository.listPendingByEngineTaskIds(sameNodeTaskIds);
            if (pendingSignTasks != null && !pendingSignTasks.isEmpty()) {
                Set<Long> assigneeIds = pendingSignTasks.stream()
                        .filter(Objects::nonNull)
                        .map(ProcessAddSignTask::getAssigneeId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                if (!assigneeIds.isEmpty()) {
                    List<SysUser> users = sysUserService.listByIds(assigneeIds);
                    if (users != null) {
                        for (SysUser user : users) {
                            if (user != null && StringUtils.hasText(user.getUsername())) {
                                assignees.add(user.getUsername());
                            }
                        }
                    }
                }
            }
        }
        List<String> sameNodeAssignees = assignees.stream().sorted().toList();
        return new CountersignContext(nodeKey, roster, sameNodeAssignees);
    }
}
