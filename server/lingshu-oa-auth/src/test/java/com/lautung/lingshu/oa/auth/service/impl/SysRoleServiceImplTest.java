package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.PermissionCacheInvalidator;
import com.lautung.lingshu.oa.auth.service.SysRoleMenuService;
import com.lautung.lingshu.oa.auth.service.SysUserRoleService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysRoleDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import com.lautung.lingshu.oa.vo.system.AssginRoleVo;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysRoleServiceImplTest {

    private final SysRoleRepository roleRepository = mock(SysRoleRepository.class);
    private final SysUserRoleService userRoleService = mock(SysUserRoleService.class);
    private final SysRoleMenuService roleMenuService = mock(SysRoleMenuService.class);
    private final SysRoleDeptRepository roleDeptRepository = mock(SysRoleDeptRepository.class);
    private final SysDeptRepository deptRepository = mock(SysDeptRepository.class);
    private final SysUserRepository userRepository = mock(SysUserRepository.class);
    private final PermissionCacheInvalidator cacheInvalidator = mock(PermissionCacheInvalidator.class);
    private final SysRoleServiceImpl service = new SysRoleServiceImpl(
            roleRepository, userRoleService, roleMenuService, roleDeptRepository,
            deptRepository, userRepository, cacheInvalidator);

    @Test
    void updateInvalidatesRoleMembersOnlyWhenRowsChanged() {
        SysRole role = role(3L);
        when(roleRepository.updateById(role)).thenReturn(true);
        assertTrue(service.updateById(role));
        verify(cacheInvalidator).invalidateRoleMembersAfterCommit(3L);

        when(roleRepository.updateById(role)).thenReturn(false);
        assertFalse(service.updateById(role));
    }

    @Test
    void removeByIdClearsGrantRowsAndInvalidatesPreEnumeratedMembers() {
        when(cacheInvalidator.membersOfRole(3L)).thenReturn(Set.of(7L, 8L));
        when(roleRepository.removeById(3L)).thenReturn(true);
        assertTrue(service.removeById((java.io.Serializable) 3L));

        verify(userRoleService).removeByRoleId(3L);
        verify(roleMenuService).removeByRoleId(3L);
        verify(roleDeptRepository).deleteByRoleId(3L);
        verify(cacheInvalidator).invalidateUsersAfterCommit(Set.of(7L, 8L));
        verify(cacheInvalidator, never()).invalidateRoleMembersAfterCommit(any());

        when(roleRepository.removeById(4L)).thenReturn(false);
        assertFalse(service.removeById((java.io.Serializable) 4L));
        // 删行失败时不回收关系、不清缓存：成员仍挂在角色上。
        verify(userRoleService, times(1)).removeByRoleId(any());
        verify(roleMenuService, times(1)).removeByRoleId(any());
        verify(cacheInvalidator, times(1)).invalidateUsersAfterCommit(any());
    }

    @Test
    void removeByEntityDelegatesToTheIdOverload() {
        assertFalse(service.removeById((SysRole) null));

        when(roleRepository.removeById(5L)).thenReturn(true);
        assertTrue(service.removeById(role(5L)));
        verify(roleMenuService).removeByRoleId(5L);
    }

    @Test
    void batchRemoveRejectsAnEmptyListWithANamedMessage() {
        // 空列表（含全 null 元素）是明确拒绝而非幂等无操作，与单删删不到行同为 201 家族（#156，ADR 0040）。
        BusinessException empty = assertThrows(BusinessException.class, () -> service.removeByIds(List.of()));
        BusinessException nullList = assertThrows(BusinessException.class, () -> service.removeByIds(null));
        BusinessException nullOnly = assertThrows(BusinessException.class, () -> service.removeByIds(Arrays.asList(null, null)));

        assertEquals(201, empty.getCode());
        assertEquals("删除列表不能为空", empty.getMessage());
        assertEquals(201, nullList.getCode());
        assertEquals("删除列表不能为空", nullList.getMessage());
        assertEquals(201, nullOnly.getCode());
        assertEquals("删除列表不能为空", nullOnly.getMessage());
        verify(cacheInvalidator, never()).invalidateUsersAfterCommit(any());
    }

    @Test
    void batchRemoveClearsGrantRowsAndInvalidatesTheMemberUnion() {
        when(cacheInvalidator.membersOfRole(3L)).thenReturn(Set.of(7L));
        when(cacheInvalidator.membersOfRole(4L)).thenReturn(Set.of(7L, 9L));
        when(roleRepository.removeByIds(Arrays.asList(3L, 4L))).thenReturn(true);
        assertTrue(service.removeByIds(Arrays.asList(3L, null, 4L)));

        verify(roleRepository).removeByIds(Arrays.asList(3L, 4L));
        verify(userRoleService, times(2)).removeByRoleId(any());
        verify(roleMenuService, times(2)).removeByRoleId(any());
        verify(cacheInvalidator).invalidateUsersAfterCommit(new java.util.LinkedHashSet<>(Arrays.asList(7L, 9L)));

        when(roleRepository.removeByIds(List.of(3L))).thenReturn(false);
        assertFalse(service.removeByIds(List.of(3L)));
        verify(cacheInvalidator, never()).invalidateRoleMembersAfterCommit(any());
    }

    @Test
    void findRoleDataSplitsAssignedFromAllRoles() {
        SysUser target = new SysUser();
        target.setId(7L);
        when(userRepository.findByIdInScope(7L, DataScope.unrestricted())).thenReturn(Optional.of(target));
        SysRole first = role(1L);
        SysRole second = role(2L);
        when(roleRepository.list()).thenReturn(List.of(first, second));
        SysUserRole assignment = new SysUserRole();
        assignment.setRoleId(2L);
        when(userRoleService.findByUserId(7L)).thenReturn(List.of(assignment));

        Map<String, Object> data = service.findRoleDataByUserId(7L);

        assertEquals(List.of(second), data.get("assginRoleList"));
        assertEquals(List.of(first, second), data.get("allRolesList"));
    }

    @Test
    void findRoleDataRejectsOutOfScopeTargetWithoutReadingRoles() {
        DataScope scope = DataScope.of(Set.of(10L), 7L);
        when(userRepository.findByIdInScope(99L, scope)).thenReturn(Optional.empty());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.findRoleDataByUserId(99L, scope));

        assertEquals(201, error.getCode());
        assertEquals("用户不存在", error.getMessage());
        verify(roleRepository, never()).list();
        verify(userRoleService, never()).findByUserId(any());
    }

    @Test
    void doAssignRewritesRolesAndInvalidatesTheUser() {
        SysUser target = new SysUser();
        target.setId(7L);
        when(userRepository.findByIdInScopeForUpdate(7L, DataScope.unrestricted())).thenReturn(Optional.of(target));
        when(roleRepository.lockAffectedRoleIdsForUserReplacement(7L, List.of(1L, 2L)))
                .thenReturn(List.of(1L, 2L));
        AssginRoleVo request = new AssginRoleVo();
        request.setUserId(7L);
        request.setRoleIdList(Arrays.asList(1L, null, 2L, 1L));

        service.doAssign(request);

        // 用户侧与角色侧写同一关系表：先锁用户、再按 id 升序锁受影响角色，整体替换走 replaceUserRoles。
        verify(roleRepository).lockAffectedRoleIdsForUserReplacement(7L, List.of(1L, 2L));
        verify(roleRepository, never()).getById(any());
        verify(roleRepository, never()).findByIds(any());
        verify(userRoleService).replaceUserRoles(7L, List.of(1L, 2L));
        verify(cacheInvalidator).invalidateUserAfterCommit(7L);
    }

    @Test
    void doAssignRejectsAnUnknownRoleWithoutTouchingAssignments() {
        SysUser target = new SysUser();
        target.setId(7L);
        when(userRepository.findByIdInScopeForUpdate(7L, DataScope.unrestricted())).thenReturn(Optional.of(target));
        when(roleRepository.lockAffectedRoleIdsForUserReplacement(7L, List.of(1L, 999999L)))
                .thenReturn(List.of(1L));
        AssginRoleVo request = new AssginRoleVo();
        request.setUserId(7L);
        request.setRoleIdList(Arrays.asList(1L, 999999L));

        BusinessException error = assertThrows(BusinessException.class, () -> service.doAssign(request));

        assertEquals(201, error.getCode());
        assertTrue(error.getMessage().contains("只能分配已存在的角色"));
        verify(roleRepository, never()).getById(any());
        verify(roleRepository, never()).findByIds(any());
        verify(userRoleService, never()).replaceUserRoles(any(), any());
        verify(userRoleService, never()).replaceRoleUsers(any(), any());
        verify(cacheInvalidator, never()).invalidateUserAfterCommit(any());
    }

    @Test
    void doAssignLocksAffectedRolesWithoutValidatingRequestedRolesWhenOnlyNullsAreSubmitted() {
        SysUser target = new SysUser();
        target.setId(7L);
        when(userRepository.findByIdInScopeForUpdate(7L, DataScope.unrestricted())).thenReturn(Optional.of(target));
        AssginRoleVo request = new AssginRoleVo();
        request.setUserId(7L);
        request.setRoleIdList(Arrays.asList(null, null));

        service.doAssign(request);

        verify(roleRepository).lockAffectedRoleIdsForUserReplacement(7L, List.of());
        verify(roleRepository, never()).findByIds(any());
        verify(userRoleService).replaceUserRoles(7L, List.of());
        verify(cacheInvalidator).invalidateUserAfterCommit(7L);
    }

    @Test
    void doAssignTreatsAMissingRoleListAsClearingAssignments() {
        SysUser target = new SysUser();
        target.setId(7L);
        when(userRepository.findByIdInScopeForUpdate(7L, DataScope.unrestricted())).thenReturn(Optional.of(target));
        AssginRoleVo request = new AssginRoleVo();
        request.setUserId(7L);

        service.doAssign(request);

        // 未传角色列表按空列表清空（ADR 0034），仍走同一整体替换入口。
        verify(roleRepository).lockAffectedRoleIdsForUserReplacement(7L, List.of());
        verify(userRoleService).replaceUserRoles(7L, List.of());
        verify(userRoleService, never()).replaceRoleUsers(any(), any());
        verify(cacheInvalidator).invalidateUserAfterCommit(7L);
    }

    @Test
    void doAssignRejectsOutOfScopeTargetBeforeRoleValidationOrWrites() {
        DataScope scope = DataScope.of(Set.of(10L), 7L);
        when(userRepository.findByIdInScopeForUpdate(99L, scope)).thenReturn(Optional.empty());
        AssginRoleVo request = new AssginRoleVo();
        request.setUserId(99L);
        request.setRoleIdList(List.of(999999L));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.doAssign(request, scope));

        assertEquals(201, error.getCode());
        assertEquals("用户不存在", error.getMessage());
        verify(roleRepository, never()).getById(any());
        verify(roleRepository, never()).findByIds(any());
        verify(roleRepository, never()).lockAffectedRoleIdsForUserReplacement(any(), any());
        verify(userRoleService, never()).replaceUserRoles(any(), any());
        verify(cacheInvalidator, never()).invalidateUserAfterCommit(any());
    }

    @Test
    void saveRoleRejectsCustomScopeWithoutDepartmentsBeforeWriting() {
        SysRole role = role(null);
        role.setDataScope(2);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.saveRole(role, List.of()));

        assertEquals(201, error.getCode());
        assertEquals("自定部门不能为空", error.getMsg());
        verify(roleRepository, never()).save(any(SysRole.class));
        verify(roleDeptRepository, never()).save(any(SysRoleDept.class));
    }

    @Test
    void saveRoleWritesCustomDepartmentRows() {
        SysRole role = role(null);
        role.setDataScope(2);
        SysDept dept = new SysDept();
        dept.setId(7L);
        when(deptRepository.findByIds(List.of(7L))).thenReturn(List.of(dept));
        when(roleRepository.save(role)).thenAnswer(invocation -> {
            role.setId(3L);
            return true;
        });

        service.saveRole(role, List.of(7L, 7L));

        verify(roleDeptRepository).deleteByRoleId(3L);
        verify(roleDeptRepository, times(1)).save(any(SysRoleDept.class));
    }

    @Test
    void updateRoleClearsCustomDepartmentsWhenTheScopeIsNotTwo() {
        SysRole existing = role(3L);
        existing.setDataScope(2);
        SysRole update = role(3L);
        update.setDataScope(3);
        when(roleRepository.getById(3L)).thenReturn(existing);
        when(roleRepository.updateById(update)).thenReturn(true);

        service.updateRole(update, null);

        verify(roleDeptRepository).deleteByRoleId(3L);
        verify(roleDeptRepository, never()).save(any(SysRoleDept.class));
    }

    @Test
    void updateRoleReplacesCustomDepartmentsWhenTheScopeIsTwo() {
        SysRole existing = role(3L);
        existing.setDataScope(2);
        SysRole update = role(3L);
        update.setDataScope(2);
        SysDept first = new SysDept();
        first.setId(7L);
        SysDept second = new SysDept();
        second.setId(8L);
        when(roleRepository.getById(3L)).thenReturn(existing);
        when(roleRepository.updateById(update)).thenReturn(true);
        when(deptRepository.findByIds(List.of(7L, 8L))).thenReturn(List.of(first, second));

        service.updateRole(update, List.of(7L, 8L));

        verify(roleDeptRepository).deleteByRoleId(3L);
        verify(roleDeptRepository, times(2)).save(any(SysRoleDept.class));
    }

    @Test
    void updateRoleKeepsCustomDepartmentsWhenNeitherScopeNorDeptIdsAreSent() {
        SysRole existing = role(3L);
        existing.setDataScope(2);
        SysRole update = role(3L);
        when(roleRepository.getById(3L)).thenReturn(existing);
        when(roleRepository.updateById(update)).thenReturn(true);

        service.updateRole(update, null);

        verify(roleDeptRepository, never()).deleteByRoleId(3L);
    }

    @Test
    void updateRoleRejectsAnUnknownRoleWithANamedMessage() {
        SysRole update = role(3L);
        when(roleRepository.getById(3L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateRole(update, null));

        assertEquals(201, error.getCode());
        assertEquals("角色不存在", error.getMsg());
        verify(roleRepository, never()).updateById(any(SysRole.class));
    }

    private SysRole role(Long id) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setRoleName("角色" + id);
        return role;
    }
}
