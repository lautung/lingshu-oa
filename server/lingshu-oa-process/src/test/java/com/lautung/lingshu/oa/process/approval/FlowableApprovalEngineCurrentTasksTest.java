package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.TaskQuery;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 评审 5107757256：已指派任务不再逐条查询 candidate identity links（异常/待处理都忽略 candidates）。 */
class FlowableApprovalEngineCurrentTasksTest {

    @Test
    void assignedTasksSkipCandidateIdentityLinkQueriesWhileCandidateTasksStillReadThem() {
        TaskService taskService = mock(TaskService.class);
        TaskQuery query = mock(TaskQuery.class);
        when(taskService.createTaskQuery()).thenReturn(query);
        when(query.processInstanceId("pi-1")).thenReturn(query);

        Task assigned = mock(Task.class);
        when(assigned.getId()).thenReturn("task-assigned");
        when(assigned.getAssignee()).thenReturn("zhangsan");
        when(assigned.getTaskDefinitionKey()).thenReturn("node_1");
        when(assigned.getName()).thenReturn("会签");

        Task candidate = mock(Task.class);
        when(candidate.getId()).thenReturn("task-candidate");
        when(candidate.getAssignee()).thenReturn(null);
        when(candidate.getTaskDefinitionKey()).thenReturn("node_2");
        when(candidate.getName()).thenReturn("或签");
        when(query.list()).thenReturn(List.of(assigned, candidate));

        IdentityLink link = mock(IdentityLink.class);
        when(link.getType()).thenReturn(IdentityLinkType.CANDIDATE);
        when(link.getUserId()).thenReturn("lisi");
        when(taskService.getIdentityLinksForTask("task-candidate")).thenReturn(List.of(link));

        FlowableApprovalEngine engine = new FlowableApprovalEngine(
                mock(RuntimeService.class), mock(RepositoryService.class),
                taskService, mock(ManagementService.class),
                mock(OaProcessAddSignTaskRepository.class), mock(SysUserService.class));

        List<ApprovalEngine.CurrentTask> tasks = engine.currentTasks("pi-1");

        assertEquals(2, tasks.size());
        assertEquals(List.of(), tasks.get(0).candidates());
        assertEquals("node_1", tasks.get(0).nodeId());
        assertEquals(List.of("lisi"), tasks.get(1).candidates());
        verify(taskService, never()).getIdentityLinksForTask("task-assigned");
        verify(taskService).getIdentityLinksForTask("task-candidate");
    }
}
