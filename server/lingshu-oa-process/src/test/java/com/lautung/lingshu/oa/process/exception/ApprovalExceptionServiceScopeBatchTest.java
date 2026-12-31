package com.lautung.lingshu.oa.process.exception;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessAddSignTask;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.approval.ApprovalEngine;
import com.lautung.lingshu.oa.process.approval.ApprovalWriter;
import com.lautung.lingshu.oa.process.cc.CarbonCopyService;
import com.lautung.lingshu.oa.process.repository.OaProcessAddSignTaskRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.process.ApprovalExceptionVo;
import com.lautung.lingshu.oa.vo.process.ApprovalReassignRecordVo;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 评审 5107757262：异常清单数据范围下推 SQL，引擎任务与加签行按范围内流程集合批量回读。 */
class ApprovalExceptionServiceScopeBatchTest {

    @Test
    void listUsesScopedRepositoryQueryAndBatchReadsEngineAndSignTasks() {
        OaProcessRepository processRepository = mock(OaProcessRepository.class);
        OaProcessExceptionRepository exceptionRepository = mock(OaProcessExceptionRepository.class);
        OaProcessTemplateRepository templateRepository = mock(OaProcessTemplateRepository.class);
        OaProcessAddSignTaskRepository addSignTaskRepository = mock(OaProcessAddSignTaskRepository.class);
        ApprovalEngine approvalEngine = mock(ApprovalEngine.class);
        SysUserService sysUserService = mock(SysUserService.class);
        DataScopeProvider dataScopeProvider = mock(DataScopeProvider.class);
        ApprovalWriter approvalWriter = mock(ApprovalWriter.class);
        CarbonCopyService carbonCopyService = mock(CarbonCopyService.class);
        OaProcessRecordRepository processRecordRepository = mock(OaProcessRecordRepository.class);

        ApprovalExceptionService service = new ApprovalExceptionService(
                processRepository, exceptionRepository, templateRepository, addSignTaskRepository,
                approvalEngine, sysUserService, dataScopeProvider, approvalWriter,
                carbonCopyService, processRecordRepository);

        DataScope scope = DataScope.of(Set.of(801L), null);
        when(dataScopeProvider.resolve(5L)).thenReturn(scope);

        Process first = process(10L, "pi-1", 2L);
        Process second = process(11L, "pi-2", 3L);
        when(processRepository.listInProgressInScope(scope, null, 500)).thenReturn(List.of(first, second));

        ApprovalEngine.CurrentTask task = new ApprovalEngine.CurrentTask(
                "task-1", "blocked-user", List.of(), "财务审批", "node_1");
        when(approvalEngine.currentTasksByProcessInstanceIds(anyCollection()))
                .thenReturn(Map.of("pi-1", List.of(task), "pi-2", List.of()));

        ProcessAddSignTask signTask = new ProcessAddSignTask();
        signTask.setId(21L);
        signTask.setProcessId(11L);
        signTask.setEngineTaskId("task-2");
        signTask.setAssigneeId(5L);
        signTask.setStatus("PENDING");
        when(addSignTaskRepository.listByProcessIdsAndStatus(anyCollection(), eq("PENDING")))
                .thenReturn(List.of(signTask));

        SysUser applicant1 = user(2L, "alice", "小艾", 1, 801L);
        SysUser applicant2 = user(3L, "bob", "张三", 1, 801L);
        SysUser blockedUser = user(6L, "blocked-user", "停用", 0, 801L);
        SysUser signUser = user(5L, "eve", "小叶", 0, 801L);
        when(sysUserService.listByIds(any(Collection.class)))
                .thenReturn(List.of(applicant1, applicant2, signUser));
        when(sysUserService.listByUsernames(anyCollection()))
                .thenReturn(List.of(blockedUser));
        when(templateRepository.listByIds(any(Collection.class))).thenReturn(List.of());
        when(exceptionRepository.listOpenAfter(null, 500)).thenReturn(List.of());

        List<ApprovalExceptionVo> rows = service.list(new Page<>(1, 10), user(5L, "actor", "操作者", 1, 801L))
                .getRecords();

        assertEquals(2, rows.size(), rows.toString());
        assertEquals("task-1", rows.get(0).getTaskId());
        assertEquals("sign:21", rows.get(1).getTaskId());

        verify(processRepository).listInProgressInScope(scope, null, 500);
        verify(approvalEngine).currentTasksByProcessInstanceIds(Set.of("pi-1", "pi-2"));
        verify(approvalEngine, never()).currentTasks(any());
        verify(addSignTaskRepository).listByProcessIdsAndStatus(Set.of(10L, 11L), "PENDING");
        verify(addSignTaskRepository, never()).listByProcessAndStatus(any(), any());
    }

    @Test
    void listChunksUnboundedUserLookupsByPageWindowLimit() {
        OaProcessRepository processRepository = mock(OaProcessRepository.class);
        OaProcessExceptionRepository exceptionRepository = mock(OaProcessExceptionRepository.class);
        OaProcessTemplateRepository templateRepository = mock(OaProcessTemplateRepository.class);
        OaProcessAddSignTaskRepository addSignTaskRepository = mock(OaProcessAddSignTaskRepository.class);
        ApprovalEngine approvalEngine = mock(ApprovalEngine.class);
        SysUserService sysUserService = mock(SysUserService.class);
        DataScopeProvider dataScopeProvider = mock(DataScopeProvider.class);
        ApprovalWriter approvalWriter = mock(ApprovalWriter.class);
        CarbonCopyService carbonCopyService = mock(CarbonCopyService.class);
        OaProcessRecordRepository processRecordRepository = mock(OaProcessRecordRepository.class);
        ApprovalExceptionService service = new ApprovalExceptionService(
                processRepository, exceptionRepository, templateRepository, addSignTaskRepository,
                approvalEngine, sysUserService, dataScopeProvider, approvalWriter,
                carbonCopyService, processRecordRepository);

        DataScope scope = DataScope.of(Set.of(801L), null);
        when(dataScopeProvider.resolve(5L)).thenReturn(scope);
        Process only = process(10L, "pi-1", 2L);
        when(processRepository.listInProgressInScope(scope, null, 500)).thenReturn(List.of(only));
        List<String> candidates = new java.util.ArrayList<>();
        for (int i = 0; i < 600; i++) {
            candidates.add("missing-user-" + i);
        }
        ApprovalEngine.CurrentTask task = new ApprovalEngine.CurrentTask(
                "task-1", null, candidates, "财务审批", "node_1");
        when(approvalEngine.currentTasksByProcessInstanceIds(anyCollection()))
                .thenReturn(Map.of("pi-1", List.of(task)));
        List<ProcessAddSignTask> signTasks = new java.util.ArrayList<>();
        for (long i = 0; i < 600; i++) {
            ProcessAddSignTask signTask = new ProcessAddSignTask();
            signTask.setId(1000L + i);
            signTask.setProcessId(10L);
            signTask.setEngineTaskId("task-1");
            signTask.setAssigneeId(2000L + i);
            signTask.setStatus("PENDING");
            signTasks.add(signTask);
        }
        when(addSignTaskRepository.listByProcessIdsAndStatus(anyCollection(), eq("PENDING")))
                .thenReturn(signTasks);
        when(sysUserService.listByIds(any(Collection.class))).thenReturn(List.of());
        when(sysUserService.listByUsernames(anyCollection())).thenReturn(List.of());
        when(templateRepository.listByIds(any(Collection.class))).thenReturn(List.of());
        when(exceptionRepository.listOpenAfter(null, 500)).thenReturn(List.of());

        List<ApprovalExceptionVo> rows = service.list(
                new Page<>(1, 10), user(5L, "actor", "操作者", 1, 801L)).getRecords();

        assertEquals(10, rows.size());
        verify(sysUserService, org.mockito.Mockito.times(2)).listByUsernames(anyCollection());
        verify(sysUserService, org.mockito.Mockito.times(2)).listByIds(any(Collection.class));
    }

    @Test
    void listScansInProgressProcessesPageByPageUsingIdCursor() {
        OaProcessRepository processRepository = mock(OaProcessRepository.class);
        OaProcessExceptionRepository exceptionRepository = mock(OaProcessExceptionRepository.class);
        OaProcessTemplateRepository templateRepository = mock(OaProcessTemplateRepository.class);
        OaProcessAddSignTaskRepository addSignTaskRepository = mock(OaProcessAddSignTaskRepository.class);
        ApprovalEngine approvalEngine = mock(ApprovalEngine.class);
        SysUserService sysUserService = mock(SysUserService.class);
        DataScopeProvider dataScopeProvider = mock(DataScopeProvider.class);
        ApprovalWriter approvalWriter = mock(ApprovalWriter.class);
        CarbonCopyService carbonCopyService = mock(CarbonCopyService.class);
        OaProcessRecordRepository processRecordRepository = mock(OaProcessRecordRepository.class);
        ApprovalExceptionService service = new ApprovalExceptionService(
                processRepository, exceptionRepository, templateRepository, addSignTaskRepository,
                approvalEngine, sysUserService, dataScopeProvider, approvalWriter,
                carbonCopyService, processRecordRepository);

        DataScope scope = DataScope.of(Set.of(801L), null);
        when(dataScopeProvider.resolve(5L)).thenReturn(scope);
        List<Process> firstPage = new java.util.ArrayList<>();
        for (long i = 500; i >= 1; i--) {
            firstPage.add(process(i, "pi-" + i, 2L));
        }
        when(processRepository.listInProgressInScope(scope, null, 500)).thenReturn(firstPage);
        when(processRepository.listInProgressInScope(scope, 1L, 500)).thenReturn(List.of());
        when(approvalEngine.currentTasksByProcessInstanceIds(anyCollection())).thenReturn(Map.of());
        when(addSignTaskRepository.listByProcessIdsAndStatus(anyCollection(), eq("PENDING")))
                .thenReturn(List.of());
        when(sysUserService.listByIds(any(Collection.class))).thenReturn(List.of());
        when(sysUserService.listByUsernames(anyCollection())).thenReturn(List.of());
        when(templateRepository.listByIds(any(Collection.class))).thenReturn(List.of());
        when(exceptionRepository.listOpenAfter(null, 500)).thenReturn(List.of());

        List<ApprovalExceptionVo> rows = service.list(
                new Page<>(1, 10), user(5L, "actor", "操作者", 1, 801L)).getRecords();

        assertEquals(0, rows.size());
        verify(processRepository).listInProgressInScope(scope, null, 500);
        verify(processRepository).listInProgressInScope(scope, 1L, 500);
    }

    @Test
    void reassignmentsDelegatesScopedDatabasePaginationToRepository() {
        OaProcessRepository processRepository = mock(OaProcessRepository.class);
        OaProcessExceptionRepository exceptionRepository = mock(OaProcessExceptionRepository.class);
        OaProcessTemplateRepository templateRepository = mock(OaProcessTemplateRepository.class);
        OaProcessAddSignTaskRepository addSignTaskRepository = mock(OaProcessAddSignTaskRepository.class);
        ApprovalEngine approvalEngine = mock(ApprovalEngine.class);
        SysUserService sysUserService = mock(SysUserService.class);
        DataScopeProvider dataScopeProvider = mock(DataScopeProvider.class);
        ApprovalWriter approvalWriter = mock(ApprovalWriter.class);
        CarbonCopyService carbonCopyService = mock(CarbonCopyService.class);
        OaProcessRecordRepository processRecordRepository = mock(OaProcessRecordRepository.class);
        ApprovalExceptionService service = new ApprovalExceptionService(
                processRepository, exceptionRepository, templateRepository, addSignTaskRepository,
                approvalEngine, sysUserService, dataScopeProvider, approvalWriter,
                carbonCopyService, processRecordRepository);
        DataScope scope = DataScope.of(Set.of(801L), 5L);
        when(dataScopeProvider.resolve(5L)).thenReturn(scope);
        Page<ApprovalReassignRecordVo> page = new Page<>(2, 10);
        when(processRecordRepository.pageReassignRecords(page, "REASSIGN", scope))
                .thenReturn(page);

        service.reassignments(page, user(5L, "actor", "操作者", 1, 801L));

        verify(processRecordRepository).pageReassignRecords(page, "REASSIGN", scope);
        verifyNoInteractions(processRepository, sysUserService);
        verify(processRepository, never()).listByIds(any(Collection.class));
    }

    private static Process process(Long id, String instanceId, Long userId) {
        Process process = new Process();
        process.setId(id);
        process.setProcessInstanceId(instanceId);
        process.setUserId(userId);
        process.setProcessTemplateId(7L);
        process.setStatus(1);
        process.setUpdateTime(new Date(1700000000000L));
        return process;
    }

    private static SysUser user(Long id, String username, String name, int status, Long deptId) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        user.setStatus(status);
        user.setDeptId(deptId);
        return user;
    }
}
