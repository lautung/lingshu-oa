package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysDeptServiceImplTest {

    private final SysDeptRepository deptRepository = mock(SysDeptRepository.class);
    private final SysUserRepository userRepository = mock(SysUserRepository.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmployeeArchivePort> archivePortProvider = mock(ObjectProvider.class);

    private final SysDeptServiceImpl service = new SysDeptServiceImpl(
            deptRepository, userRepository, archivePortProvider);

    @Test
    void updateDeptDoesNotTouchLeaderWhenOmitted() {
        SysDept existing = dept(5L, 0L, ",0,5,");
        when(deptRepository.findByIdForUpdate(5L)).thenReturn(existing);
        when(deptRepository.updateById(any(SysDept.class))).thenReturn(true);

        SysDept patch = new SysDept();
        patch.setId(5L);
        patch.setName("改名不改负责人");

        service.updateDept(patch, false);

        verify(deptRepository).updateById(patch);
        verify(deptRepository, never()).updateLeaderUserId(anyLong(), any());
    }

    @Test
    void updateDeptClearsLeaderWhenExplicitlySpecifiedAsNull() {
        SysDept existing = dept(5L, 0L, ",0,5,");
        when(deptRepository.findByIdForUpdate(5L)).thenReturn(existing);
        when(deptRepository.updateById(any(SysDept.class))).thenReturn(true);
        when(deptRepository.updateLeaderUserId(5L, null)).thenReturn(1);

        SysDept patch = new SysDept();
        patch.setId(5L);

        service.updateDept(patch, true);

        verify(deptRepository).updateById(patch);
        verify(deptRepository).updateLeaderUserId(5L, null);
    }

    @Test
    void updateDeptFailsExplicitlyWhenUpdateAffectsZeroRows() {
        SysDept existing = dept(5L, 0L, ",0,5,");
        when(deptRepository.findByIdForUpdate(5L)).thenReturn(existing);
        when(deptRepository.updateById(any(SysDept.class))).thenReturn(false);

        SysDept patch = new SysDept();
        patch.setId(5L);
        patch.setName("并发已删");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateDept(patch, true));

        assertEquals(201, error.getCode());
        assertEquals("部门更新失败", error.getMessage());
        verify(deptRepository, never()).updateLeaderUserId(anyLong(), any());
    }

    @Test
    void updateDeptFailsExplicitlyWhenLeaderUpdateAffectsZeroRows() {
        SysDept existing = dept(5L, 0L, ",0,5,");
        when(deptRepository.findByIdForUpdate(5L)).thenReturn(existing);
        when(deptRepository.updateById(any(SysDept.class))).thenReturn(true);
        when(deptRepository.updateLeaderUserId(5L, null)).thenReturn(0);

        SysDept patch = new SysDept();
        patch.setId(5L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateDept(patch, true));

        assertEquals(201, error.getCode());
        assertEquals("部门更新失败", error.getMessage());
    }

    @Test
    void moveDeptFailsExplicitlyWhenSubtreeDescendantUpdateAffectsZeroRows() {
        SysDept moving = dept(5L, 1L, ",0,1,5,");
        SysDept newParent = dept(2L, 0L, ",0,2,");
        SysDept descendant = dept(6L, 5L, ",0,1,5,6,");
        when(deptRepository.findByIdForUpdate(5L)).thenReturn(moving);
        when(deptRepository.getById(2L)).thenReturn(newParent);
        when(deptRepository.findDescendants(",0,1,5,", 5L)).thenReturn(List.of(descendant));
        when(deptRepository.updateById(any(SysDept.class))).thenReturn(false);

        SysDept patch = new SysDept();
        patch.setId(5L);
        patch.setParentId(2L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateDept(patch, false));

        assertEquals(201, error.getCode());
        assertEquals("部门更新失败", error.getMessage());
        verify(deptRepository, times(1)).updateById(any(SysDept.class));
    }

    private static SysDept dept(Long id, Long parentId, String ancestors) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setParentId(parentId);
        dept.setAncestors(ancestors);
        dept.setName("部门" + id);
        dept.setStatus(1);
        return dept;
    }
}
