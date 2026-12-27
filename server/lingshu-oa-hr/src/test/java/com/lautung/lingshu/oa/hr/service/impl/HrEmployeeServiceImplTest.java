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
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRehireRequest;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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

    private final HrTransferRepository transferRepository = mock(HrTransferRepository.class);

    private final HrResignRepository resignRepository = mock(HrResignRepository.class);

    private final SysUserService sysUserService = mock(SysUserService.class);

    private final SysDeptService sysDeptService = mock(SysDeptService.class);

    private final SysPostService sysPostService = mock(SysPostService.class);

    private final BusinessApprovalReader approvalReader = mock(BusinessApprovalReader.class);

    private final HrEmployeeScopeGuard scopeGuard = mock(HrEmployeeScopeGuard.class);

    private final HrEmployeeServiceImpl service = new HrEmployeeServiceImpl(
            employeeRepository, changeRepository, contractRepository, transferRepository,
            resignRepository, sysUserService, sysDeptService, sysPostService, approvalReader,
            scopeGuard, mock(PlatformTransactionManager.class));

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
        verify(employeeRepository).releaseIdCard(employeeId);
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
