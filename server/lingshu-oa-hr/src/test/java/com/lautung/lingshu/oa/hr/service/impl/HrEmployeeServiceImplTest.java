package com.lautung.lingshu.oa.hr.service.impl;

import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeChangeRepository;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeContractRepository;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeRepository;
import com.lautung.lingshu.oa.hr.repository.HrResignRepository;
import com.lautung.lingshu.oa.hr.repository.HrTransferRepository;
import com.lautung.lingshu.oa.hr.service.HrContractService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRehireRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeVo;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 员工再入职 / 删除的并发状态保护（#497）：行锁必须早于范围读取，CAS 0 行与逻辑删除 0 行
 * 必须命名 201 且不落后续写入。
 */
class HrEmployeeServiceImplTest {

    private final HrEmployeeRepository employeeRepository = mock(HrEmployeeRepository.class);

    private final HrEmployeeChangeRepository changeRepository = mock(HrEmployeeChangeRepository.class);

    private final HrEmployeeContractRepository contractRepository = mock(HrEmployeeContractRepository.class);

    private final HrContractService hrContractService = mock(HrContractService.class);

    private final HrTransferRepository transferRepository = mock(HrTransferRepository.class);

    private final HrResignRepository resignRepository = mock(HrResignRepository.class);

    private final SysUserService sysUserService = mock(SysUserService.class);

    private final SysDeptService sysDeptService = mock(SysDeptService.class);

    private final SysPostService sysPostService = mock(SysPostService.class);

    private final BusinessApprovalReader approvalReader = mock(BusinessApprovalReader.class);

    private final HrEmployeeScopeGuard scopeGuard = mock(HrEmployeeScopeGuard.class);

    private final HrEmployeeServiceImpl service = new HrEmployeeServiceImpl(
            employeeRepository, changeRepository, contractRepository, hrContractService,
            transferRepository, resignRepository, sysUserService, sysDeptService, sysPostService,
            approvalReader, scopeGuard, mock(PlatformTransactionManager.class));

    @Test
    void employeeContractsRequiresScopedEmployeeThenDelegatesToContractService() {
        long employeeId = 9L;
        DataScope scope = DataScope.unrestricted();
        HrContractVo contract = new HrContractVo();
        List<HrContractVo> rows = List.of(contract);
        when(scopeGuard.require(employeeId, scope)).thenReturn(employee(employeeId, 1));
        when(hrContractService.byEmployee(employeeId, scope)).thenReturn(rows);

        assertEquals(rows, service.contracts(employeeId, scope));
        InOrder order = inOrder(scopeGuard, hrContractService);
        order.verify(scopeGuard).require(employeeId, scope);
        order.verify(hrContractService).byEmployee(employeeId, scope);
    }

    @Test
    void rehireLocksEmployeeBeforeScopeCheckAndRejectsWhenStatusCasAffectsNoRow() {
        long employeeId = 7L;
        HrEmployee resigned = employee(employeeId, HrEmployee.STATUS_RESIGNED);
        when(employeeRepository.findByIdForUpdate(employeeId)).thenReturn(resigned);
        when(scopeGuard.require(employeeId, DataScope.unrestricted())).thenReturn(resigned);
        when(sysDeptService.getById(1L)).thenReturn(enabledDept());
        when(sysPostService.getById(2L)).thenReturn(enabledPost());
        when(employeeRepository.markRehired(anyLong(), any(), anyLong(), anyLong(), any(), any()))
                .thenReturn(0);

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.rehire(employeeId, rehireRequest(), 1L, DataScope.unrestricted()));

        assertEquals(201, failure.getCode());
        assertEquals("仅在离职档案上办理再入职", failure.getMessage());
        InOrder order = inOrder(employeeRepository, scopeGuard);
        order.verify(employeeRepository).findByIdForUpdate(employeeId);
        order.verify(scopeGuard).require(employeeId, DataScope.unrestricted());
        verify(changeRepository, never()).save(any());
        verify(sysUserService, never()).syncUserOrganizationFromArchive(anyLong(), anyLong(), anyLong());
    }

    @Test
    void detailLoadsLatestSummariesInOneBatchForAllEmployeeDocuments() {
        long employeeId = 9L;
        HrEmployeeVo detail = new HrEmployeeVo();
        when(employeeRepository.findScopedDetail(eq(employeeId), eq(DataScope.unrestricted()),
                any(LocalDate.class), any(LocalDate.class))).thenReturn(detail);
        HrTransferVo firstTransfer = new HrTransferVo();
        firstTransfer.setId(11L);
        HrTransferVo secondTransfer = new HrTransferVo();
        secondTransfer.setId(12L);
        HrResignVo resign = new HrResignVo();
        resign.setId(21L);
        when(transferRepository.listByEmployee(employeeId, null, DataScope.unrestricted()))
                .thenReturn(List.of(firstTransfer, secondTransfer));
        when(resignRepository.listByEmployee(employeeId, null, DataScope.unrestricted()))
                .thenReturn(List.of(resign));
        BusinessApprovalSummary transferSummary =
                new BusinessApprovalSummary(101L, 1, "审批人", "等待审批", new Date(), null);
        BusinessApprovalSummary resignSummary =
                new BusinessApprovalSummary(102L, 2, null, "已通过", new Date(), new Date());
        when(approvalReader.latestSummaries("hr.transfer", List.of(11L, 12L)))
                .thenReturn(Map.of(11L, transferSummary));
        when(approvalReader.latestSummaries("hr.resign", List.of(21L)))
                .thenReturn(Map.of(21L, resignSummary));

        HrEmployeeVo result = service.detail(employeeId, DataScope.unrestricted());

        assertSame(transferSummary, result.getTransfers().get(0).getApproval());
        assertNull(result.getTransfers().get(1).getApproval());
        assertSame(resignSummary, result.getResigns().get(0).getApproval());
        verify(approvalReader, never()).latestSummary(any(), any());
        verify(approvalReader).latestSummaries("hr.transfer", List.of(11L, 12L));
        verify(approvalReader).latestSummaries("hr.resign", List.of(21L));
    }

    @Test
    void removeLocksEmployeeBeforeScopeCheckAndRejectsWhenSoftDeleteAffectsNoRow() {
        long employeeId = 8L;
        HrEmployee existing = employee(employeeId, HrEmployee.STATUS_ACTIVE);
        when(employeeRepository.findByIdForUpdate(employeeId)).thenReturn(existing);
        when(scopeGuard.require(employeeId, DataScope.unrestricted())).thenReturn(existing);
        when(employeeRepository.removeById(employeeId)).thenReturn(false);

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.removeEmployee(employeeId, DataScope.unrestricted()));

        assertEquals(201, failure.getCode());
        assertEquals("员工档案不存在", failure.getMessage());
        InOrder order = inOrder(employeeRepository, scopeGuard);
        order.verify(employeeRepository).findByIdForUpdate(employeeId);
        order.verify(scopeGuard).require(employeeId, DataScope.unrestricted());
        verify(employeeRepository, never()).releaseIdCard(employeeId);
        verify(employeeRepository).removeById(employeeId);
    }

    private static HrEmployee employee(long id, int status) {
        HrEmployee employee = new HrEmployee();
        employee.setId(id);
        employee.setStatus(status);
        employee.setDeptId(1L);
        employee.setPostId(2L);
        return employee;
    }

    private static HrEmployeeRehireRequest rehireRequest() {
        HrEmployeeRehireRequest request = new HrEmployeeRehireRequest();
        request.setHireDate(LocalDate.of(2026, 12, 28));
        request.setDeptId(1L);
        request.setPostId(2L);
        return request;
    }

    private static SysDept enabledDept() {
        SysDept dept = new SysDept();
        dept.setStatus(1);
        return dept;
    }

    private static SysPost enabledPost() {
        SysPost post = new SysPost();
        post.setStatus(1);
        return post;
    }
}
