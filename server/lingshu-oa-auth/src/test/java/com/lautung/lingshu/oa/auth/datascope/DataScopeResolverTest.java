package com.lautung.lingshu.oa.auth.datascope;

import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRoleRepository;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysRoleDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 五档解析与多角色并集（ADR 0057）：1 全部、2 自定部门、3 本部门、4 本部门及以下、5 仅本人；
 * 任一角色 1 直接全部；部门集与本人可同时存在；解析不出任何可见行时是零行。
 * 持久化经 Repository（#455，ADR 0086）。
 */
class DataScopeResolverTest {

    private static final long USER_ID = 7L;

    private final SysUserRepository userRepository = mock(SysUserRepository.class);
    private final SysUserRoleRepository userRoleRepository = mock(SysUserRoleRepository.class);
    private final SysRoleRepository roleRepository = mock(SysRoleRepository.class);
    private final SysRoleDeptRepository roleDeptRepository = mock(SysRoleDeptRepository.class);
    private final SysDeptRepository deptRepository = mock(SysDeptRepository.class);
    private final DataScopeResolver resolver = new DataScopeResolver(
            userRepository, userRoleRepository, roleRepository, roleDeptRepository, deptRepository);

    @Test
    void userWithoutRolesSeesNoRows() {
        when(userRoleRepository.findByUserId(USER_ID)).thenReturn(List.of());

        DataScope scope = resolver.resolve(USER_ID);

        assertZeroRows(scope);
        verify(roleRepository, never()).findByIds(anyList());
    }

    @Test
    void missingUserSeesNoRows() {
        assertZeroRows(resolver.resolve(null));
        verify(userRoleRepository, never()).findByUserId(any());
    }

    @Test
    void anyUnrestrictedRoleWinsTheUnion() {
        userHasRoles(3L, 1L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 5), role(1, 1)));

        assertTrue(resolver.resolve(USER_ID).isUnrestricted());
        verify(roleDeptRepository, never()).findByRoleIds(anyList());
        verify(userRepository, never()).getById(USER_ID);
    }

    @Test
    void ownDepartmentScopeUsesTheUsersDepartment() {
        userHasRoles(3L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 3)));
        userInDepartment(10L);
        departmentExists(10L);

        DataScope scope = resolver.resolve(USER_ID);

        assertFalse(scope.isUnrestricted());
        assertEquals(Set.of(10L), scope.getDeptIds());
        assertNull(scope.getSelfUserId());
    }

    @Test
    void ownDepartmentAndBelowIncludesTheWholeSubtree() {
        userHasRoles(4L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(4, 4)));
        userInDepartment(10L);
        departmentExists(10L);
        when(deptRepository.selectSubtreeIds(10L)).thenReturn(List.of(10L, 11L, 12L));

        DataScope scope = resolver.resolve(USER_ID);

        assertEquals(Set.of(10L, 11L, 12L), scope.getDeptIds());
        assertNull(scope.getSelfUserId());
    }

    @Test
    void customDepartmentScopeComesFromRoleDeptAndDropsDeletedDepartments() {
        userHasRoles(2L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(2, 2)));
        roleDepts(2L, 20L, 21L);
        existingDepartments(20L);

        DataScope scope = resolver.resolve(USER_ID);

        assertEquals(Set.of(20L), scope.getDeptIds());
        assertNull(scope.getSelfUserId());
    }

    @Test
    void selfOnlyScopeCarriesTheUserRow() {
        userHasRoles(5L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(5, 5)));

        DataScope scope = resolver.resolve(USER_ID);

        assertTrue(scope.getDeptIds().isEmpty());
        assertEquals(USER_ID, scope.getSelfUserId());
    }

    @Test
    void ownDepartmentAndSelfOnlyRolesUnionBothParts() {
        userHasRoles(3L, 5L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 3), role(5, 5)));
        userInDepartment(10L);
        departmentExists(10L);

        DataScope scope = resolver.resolve(USER_ID);

        assertEquals(Set.of(10L), scope.getDeptIds());
        assertEquals(USER_ID, scope.getSelfUserId());
    }

    @Test
    void customDepartmentsAndSelfOnlyRolesUnionBothParts() {
        userHasRoles(2L, 5L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(2, 2), role(5, 5)));
        roleDepts(2L, 20L);
        existingDepartments(20L);

        DataScope scope = resolver.resolve(USER_ID);

        assertEquals(Set.of(20L), scope.getDeptIds());
        assertEquals(USER_ID, scope.getSelfUserId());
    }

    @Test
    void ownDepartmentAndBelowUnionsWithAnotherRolesOwnDepartment() {
        userHasRoles(3L, 4L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 3), role(4, 4)));
        userInDepartment(10L);
        departmentExists(10L);
        when(deptRepository.selectSubtreeIds(10L)).thenReturn(List.of(10L, 11L));

        assertEquals(Set.of(10L, 11L), resolver.resolve(USER_ID).getDeptIds());
    }

    @Test
    void ownDepartmentScopeWithoutAUserDepartmentSeesNoRows() {
        userHasRoles(3L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 3)));
        userInDepartment(null);

        assertZeroRows(resolver.resolve(USER_ID));
    }

    @Test
    void ownDepartmentScopeWithADeletedDepartmentSeesNoRows() {
        userHasRoles(3L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(3, 3)));
        userInDepartment(10L);

        assertZeroRows(resolver.resolve(USER_ID));
    }

    @Test
    void customScopeWhoseDepartmentsAreAllDeletedSeesNoRows() {
        userHasRoles(2L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(2, 2)));
        roleDepts(2L, 20L);
        existingDepartments();

        assertZeroRows(resolver.resolve(USER_ID));
    }

    @Test
    void roleWithoutADataScopeDefaultsToSelfOnly() {
        userHasRoles(9L);
        when(roleRepository.findByIds(anyList())).thenReturn(List.of(role(9, null)));

        DataScope scope = resolver.resolve(USER_ID);

        assertTrue(scope.getDeptIds().isEmpty());
        assertEquals(USER_ID, scope.getSelfUserId());
    }

    private void assertZeroRows(DataScope scope) {
        assertFalse(scope.isUnrestricted());
        assertTrue(scope.getDeptIds().isEmpty());
        assertNull(scope.getSelfUserId());
    }

    private void userHasRoles(long... roleIds) {
        List<SysUserRole> links = Arrays.stream(roleIds).mapToObj(roleId -> {
            SysUserRole link = new SysUserRole();
            link.setUserId(USER_ID);
            link.setRoleId(roleId);
            return link;
        }).toList();
        when(userRoleRepository.findByUserId(USER_ID)).thenReturn(links);
    }

    private void userInDepartment(Long deptId) {
        SysUser user = new SysUser();
        user.setId(USER_ID);
        user.setDeptId(deptId);
        when(userRepository.getById(USER_ID)).thenReturn(user);
    }

    private void departmentExists(Long deptId) {
        SysDept dept = new SysDept();
        dept.setId(deptId);
        when(deptRepository.getById(deptId)).thenReturn(dept);
    }

    private void roleDepts(long roleId, Long... deptIds) {
        List<SysRoleDept> links = Arrays.stream(deptIds).map(deptId -> {
            SysRoleDept link = new SysRoleDept();
            link.setRoleId(roleId);
            link.setDeptId(deptId);
            return link;
        }).toList();
        when(roleDeptRepository.findByRoleIds(anyList())).thenReturn(links);
    }

    private void existingDepartments(Long... deptIds) {
        List<SysDept> depts = Arrays.stream(deptIds).map(deptId -> {
            SysDept dept = new SysDept();
            dept.setId(deptId);
            return dept;
        }).toList();
        when(deptRepository.findByIds(anyList())).thenReturn(depts);
    }

    private static SysRole role(long id, Integer dataScope) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setDataScope(dataScope);
        return role;
    }
}
