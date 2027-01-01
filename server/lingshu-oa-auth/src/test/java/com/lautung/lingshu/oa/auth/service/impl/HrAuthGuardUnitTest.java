package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysPostRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserPostRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 人事档案护栏的 service 层合同（#376，ADR 0071）：有档案用户禁改部门/岗位、
 * 禁删已绑档案用户、部门/岗位删除保护计入档案引用；端口缺席时既有行为不变。
 * 持久化经 Repository（#455，ADR 0086）。
 */
class HrAuthGuardUnitTest {

    private final SysUserRepository userRepository = mock(SysUserRepository.class);
    private final SysDeptRepository deptRepository = mock(SysDeptRepository.class);
    private final SysPostService sysPostService = mock(SysPostService.class);
    private final SysUserPostService sysUserPostService = mock(SysUserPostService.class);
    private final TokenSessionService tokenSessionService = mock(TokenSessionService.class);
    private final PasswordCodec passwordCodec = mock(PasswordCodec.class);

    private ObjectProvider<EmployeeArchivePort> archivePortProvider;
    private SysUserServiceImpl userService;

    @BeforeEach
    void injectDependencies() {
        SysDept enabledDept = new SysDept();
        enabledDept.setStatus(1);
        when(deptRepository.getById(anyLong())).thenReturn(enabledDept);
        archivePortProvider = provider(archivePort(userId -> false, false, false));
        userService = newUserService();
    }

    @Test
    void rejectsChangingDeptForAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        when(userRepository.getById(7L)).thenReturn(existing);

        SysUser request = new SysUser();
        request.setId(7L);
        request.setDeptId(11L);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.updateUser(request, null, null));

        assertEquals(201, rejected.getCode());
        assertEquals("该用户已绑定人事档案，部门与岗位由人事档案维护，不允许在此修改", rejected.getMessage());
        verify(userRepository, never()).updateById(any(SysUser.class));
    }

    @Test
    void rejectsChangingPostsForAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        when(userRepository.getById(7L)).thenReturn(existing);
        when(sysUserPostService.findUserPostIds(7L)).thenReturn(List.of(3L));

        SysUser request = new SysUser();
        request.setId(7L);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.updateUser(request, List.of(4L), null));

        assertEquals(201, rejected.getCode());
        assertTrue(rejected.getMessage().contains("部门与岗位"));
    }

    @Test
    void allowsArchivedUserToChangeNamePhoneAndStatusButNotTheSameOrganization() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        when(userRepository.getById(7L)).thenReturn(existing);
        when(sysUserPostService.findUserPostIds(7L)).thenReturn(List.of(3L));
        when(sysPostService.validateAssignablePostIds(any())).thenAnswer(call -> call.getArgument(0));
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);

        SysUser request = new SysUser();
        request.setId(7L);
        request.setName("改名");
        request.setPhone("13800000000");
        request.setStatus(0);
        // 显式提交相同部门与相同岗位集合（集合语义，与顺序无关）不算改归属。
        request.setDeptId(10L);
        userService.updateUser(request, List.of(3L), null);

        verify(userRepository).updateById(any(SysUser.class));
    }

    @Test
    void allowsOrganizationChangesForAUserWithoutArchive() {
        injectArchivePort(userId -> false, false, false);
        SysUser existing = user(7L, 10L);
        when(userRepository.getById(7L)).thenReturn(existing);
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);
        when(sysPostService.validateAssignablePostIds(any())).thenReturn(List.of(4L));

        SysUser request = new SysUser();
        request.setId(7L);
        request.setDeptId(11L);
        userService.updateUser(request, List.of(4L), null);

        verify(userRepository).updateById(any(SysUser.class));
    }

    @Test
    void rejectsRemovingAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.removeById(7L));

        assertEquals(201, rejected.getCode());
        assertTrue(rejected.getMessage().startsWith("该用户已绑定人事档案"));
        verify(userRepository, never()).removeById(any(java.io.Serializable.class));
    }

    @Test
    void rejectsRemovingArchivedUsersInABatch() {
        injectArchivePort(userId -> userId == 8L, false, false);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.removeByIds(List.of(7L, 8L)));

        assertEquals(201, rejected.getCode());
        verify(userRepository, never()).removeByIds(any());
    }

    @Test
    void rejectArchivedRemovalQueriesBatchPortOnceInsteadOfPerUser() {
        EmployeeArchivePort port = mock(EmployeeArchivePort.class);
        when(port.findArchivedUserIds(List.of(7L, 8L, 9L))).thenReturn(Set.of(8L));
        injectArchivePort(provider(port));

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.removeByIds(List.of(7L, 8L, 9L)));

        assertEquals(201, rejected.getCode());
        verify(port, times(1)).findArchivedUserIds(List.of(7L, 8L, 9L));
        verify(port, never()).hasArchive(anyLong());
        verify(userRepository, never()).removeByIds(any());
    }

    @Test
    void findDetailReportsWhetherTheUserHasAnArchive() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        existing.setUsername("alice");
        when(userRepository.findByIdInScope(7L, DataScope.unrestricted()))
                .thenReturn(java.util.Optional.of(existing));

        assertTrue(userService.findDetail(7L).getHasEmployeeArchive());
        assertNull(userService.findDetail(8L));
    }

    @Test
    void removeDeptRejectsWhenAnArchiveReferencesIt() {
        SysDeptRepository deptRepo = mock(SysDeptRepository.class);
        SysUserRepository userRepo = mock(SysUserRepository.class);
        SysDeptServiceImpl deptService = new SysDeptServiceImpl(deptRepo, userRepo,
                provider(archivePort(userId -> false, true, false)));
        SysDept dept = new SysDept();
        dept.setId(5L);
        when(deptRepo.findByIdForUpdate(5L)).thenReturn(dept);
        when(deptRepo.countChildren(5L)).thenReturn(0L);
        when(userRepo.countByDeptId(5L)).thenReturn(0L);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> deptService.removeDept(5L));

        assertEquals(201, rejected.getCode());
        assertEquals("该部门存在人事档案，不允许删除", rejected.getMessage());
    }

    @Test
    void removePostRejectsWhenAnArchiveReferencesIt() {
        SysPostRepository postRepo = mock(SysPostRepository.class);
        SysPostServiceImpl postService = new SysPostServiceImpl(postRepo,
                mock(SysUserPostRepository.class),
                provider(archivePort(userId -> false, false, true)));
        SysPost post = new SysPost();
        post.setId(5L);
        when(postRepo.findByIdForUpdate(5L)).thenReturn(Optional.of(post));

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> postService.removePost(5L));

        assertEquals(201, rejected.getCode());
        assertEquals("该岗位存在人事档案，不能删除", rejected.getMessage());
    }

    @Test
    void syncOrganizationOverwritesDeptAndReplacesPostsWithTheSinglePrimaryPost() {
        when(userRepository.updateOrganization(eq(7L), eq(11L), any(Date.class))).thenReturn(1);

        userService.syncUserOrganizationFromArchive(7L, 11L, 4L);

        verify(userRepository).updateOrganization(eq(7L), eq(11L), any(Date.class));
        verify(sysUserPostService).replaceUserPosts(7L, List.of(4L));
    }

    @Test
    void syncOrganizationWithoutPostClearsThePosts() {
        when(userRepository.updateOrganization(eq(7L), eq(11L), any(Date.class))).thenReturn(1);

        userService.syncUserOrganizationFromArchive(7L, 11L, null);

        verify(sysUserPostService).replaceUserPosts(7L, List.of());
    }

    @Test
    void deactivateOnResignBumpsTheTokenVersionDisablesStatusAndSaTokenState() {
        when(userRepository.bumpTokenVersion(7L)).thenReturn(1);
        when(userRepository.deactivate(eq(7L), any(Date.class))).thenReturn(1);

        userService.deactivateUserOnResign(7L);

        verify(userRepository).bumpTokenVersion(7L);
        verify(userRepository).deactivate(eq(7L), any(Date.class));
        verify(tokenSessionService).disableUser(7L);
        // 离职停用不删在线会话、不强退（ADR 0071）：只置停用态。
        verify(tokenSessionService, never()).invalidateAllForUser(anyLong());
    }

    @Test
    void deactivateOnResignRejectsAMissingUser() {
        when(userRepository.bumpTokenVersion(7L)).thenReturn(0);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.deactivateUserOnResign(7L));

        assertEquals(201, rejected.getCode());
        assertEquals("用户不存在", rejected.getMessage());
    }

    private SysUserServiceImpl newUserService() {
        return new SysUserServiceImpl(userRepository, deptRepository, sysPostService,
                sysUserPostService, tokenSessionService, passwordCodec, archivePortProvider);
    }

    private void injectArchivePort(ObjectProvider<EmployeeArchivePort> provider) {
        archivePortProvider = provider;
        userService = newUserService();
    }

    private void injectArchivePort(
            java.util.function.LongPredicate hasArchive, boolean deptRef, boolean postRef) {
        injectArchivePort(provider(archivePort(hasArchive, deptRef, postRef)));
    }

    private static EmployeeArchivePort archivePort(
            java.util.function.LongPredicate hasArchive, boolean deptRef, boolean postRef) {
        return new EmployeeArchivePort() {
            @Override
            public boolean hasArchive(Long userId) {
                return userId != null && hasArchive.test(userId);
            }

            @Override
            public Set<Long> findArchivedUserIds(Collection<Long> userIds) {
                if (userIds == null || userIds.isEmpty()) {
                    return Set.of();
                }
                return userIds.stream()
                        .filter(id -> id != null && hasArchive.test(id))
                        .collect(Collectors.toSet());
            }

            @Override
            public boolean isDeptReferenced(Long deptId) {
                return deptRef;
            }

            @Override
            public boolean isPostReferenced(Long postId) {
                return postRef;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<EmployeeArchivePort> provider(EmployeeArchivePort port) {
        ObjectProvider<EmployeeArchivePort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        return provider;
    }

    private static SysUser user(Long id, Long deptId) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setDeptId(deptId);
        user.setStatus(1);
        return user;
    }

}
