package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.mapper.SysDeptMapper;
import com.lautung.lingshu.oa.auth.mapper.SysUserMapper;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 人事档案护栏的 service 层合同（#376，ADR 0071）：有档案用户禁改部门/岗位、
 * 禁删已绑档案用户、部门/岗位删除保护计入档案引用；端口缺席时既有行为不变。
 */
class HrAuthGuardUnitTest {

    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final SysUserServiceImpl userService = new SysUserServiceImpl();

    @BeforeAll
    static void initTableMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysUser.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysDept.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysPost.class);
    }

    @BeforeEach
    void injectDependencies() {
        ReflectionTestUtils.setField(userService, "baseMapper", userMapper);
        ReflectionTestUtils.setField(userService, "sysPostService", mock(SysPostService.class));
        ReflectionTestUtils.setField(userService, "sysUserPostService", mock(SysUserPostService.class));
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysDept enabledDept = new SysDept();
        enabledDept.setStatus(1);
        when(deptMapper.selectById(anyLong())).thenReturn(enabledDept);
        ReflectionTestUtils.setField(userService, "sysDeptMapper", deptMapper);
        ReflectionTestUtils.setField(userService, "tokenSessionService", mock(TokenSessionService.class));
    }

    @Test
    void rejectsChangingDeptForAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        when(userMapper.selectById(7L)).thenReturn(existing);

        SysUser request = new SysUser();
        request.setId(7L);
        request.setDeptId(11L);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.updateUser(request, null, null));

        assertEquals(201, rejected.getCode());
        assertEquals("该用户已绑定人事档案，部门与岗位由人事档案维护，不允许在此修改", rejected.getMessage());
        verify(userMapper, never()).updateById(any(SysUser.class));
    }

    @Test
    void rejectsChangingPostsForAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        when(userMapper.selectById(7L)).thenReturn(existing);
        SysUserPostService postService = mock(SysUserPostService.class);
        when(postService.findUserPostIds(7L)).thenReturn(List.of(3L));
        ReflectionTestUtils.setField(userService, "sysUserPostService", postService);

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
        when(userMapper.selectById(7L)).thenReturn(existing);
        SysUserPostService postService = mock(SysUserPostService.class);
        when(postService.findUserPostIds(7L)).thenReturn(List.of(3L));
        ReflectionTestUtils.setField(userService, "sysUserPostService", postService);
        SysPostService postValidator = mock(SysPostService.class);
        when(postValidator.validateAssignablePostIds(any())).thenAnswer(call -> call.getArgument(0));
        ReflectionTestUtils.setField(userService, "sysPostService", postValidator);
        when(userMapper.updateById(any(SysUser.class))).thenReturn(1);

        SysUser request = new SysUser();
        request.setId(7L);
        request.setName("改名");
        request.setPhone("13800000000");
        request.setStatus(0);
        // 显式提交相同部门与相同岗位集合（集合语义，与顺序无关）不算改归属。
        request.setDeptId(10L);
        userService.updateUser(request, List.of(3L), null);

        verify(userMapper).updateById(any(SysUser.class));
    }

    @Test
    void allowsOrganizationChangesForAUserWithoutArchive() {
        injectArchivePort(userId -> false, false, false);
        SysUser existing = user(7L, 10L);
        when(userMapper.selectById(7L)).thenReturn(existing);
        when(userMapper.updateById(any(SysUser.class))).thenReturn(1);
        SysPostService postService = mock(SysPostService.class);
        when(postService.validateAssignablePostIds(any())).thenReturn(List.of(4L));
        ReflectionTestUtils.setField(userService, "sysPostService", postService);

        SysUser request = new SysUser();
        request.setId(7L);
        request.setDeptId(11L);
        userService.updateUser(request, List.of(4L), null);

        verify(userMapper).updateById(any(SysUser.class));
    }

    @Test
    void rejectsRemovingAnArchivedUser() {
        injectArchivePort(userId -> userId == 7L, false, false);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.removeById(7L));

        assertEquals(201, rejected.getCode());
        assertTrue(rejected.getMessage().startsWith("该用户已绑定人事档案"));
        verify(userMapper, never()).deleteById(anyLong());
    }

    @Test
    void rejectsRemovingArchivedUsersInABatch() {
        injectArchivePort(userId -> userId == 8L, false, false);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.removeByIds(List.of(7L, 8L)));

        assertEquals(201, rejected.getCode());
        verify(userMapper, never()).deleteByIds(any());
    }

    @Test
    void findDetailReportsWhetherTheUserHasAnArchive() {
        injectArchivePort(userId -> userId == 7L, false, false);
        SysUser existing = user(7L, 10L);
        existing.setUsername("alice");
        when(userMapper.selectById(7L)).thenReturn(existing);

        assertTrue(userService.findDetail(7L).getHasEmployeeArchive());
        assertNull(userService.findDetail(8L));
    }

    @Test
    void removeDeptRejectsWhenAnArchiveReferencesIt() {
        SysDeptServiceImpl deptService = new SysDeptServiceImpl();
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysUserMapper deptUserMapper = mock(SysUserMapper.class);
        ReflectionTestUtils.setField(deptService, "baseMapper", deptMapper);
        ReflectionTestUtils.setField(deptService, "sysUserMapper", deptUserMapper);
        ReflectionTestUtils.setField(deptService, "employeeArchivePort",
                provider(archivePort(userId -> false, true, false)));
        SysDept dept = new SysDept();
        dept.setId(5L);
        when(deptMapper.selectById(5L)).thenReturn(dept);
        when(deptMapper.selectCount(any())).thenReturn(0L);
        when(deptUserMapper.selectCount(any())).thenReturn(0L);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> deptService.removeDept(5L));

        assertEquals(201, rejected.getCode());
        assertEquals("该部门存在人事档案，不允许删除", rejected.getMessage());
    }

    @Test
    void removePostRejectsWhenAnArchiveReferencesIt() {
        SysPostServiceImpl postService = new SysPostServiceImpl();
        com.lautung.lingshu.oa.auth.mapper.SysPostMapper postMapper =
                mock(com.lautung.lingshu.oa.auth.mapper.SysPostMapper.class);
        ReflectionTestUtils.setField(postService, "baseMapper", postMapper);
        ReflectionTestUtils.setField(postService, "sysUserPostMapper",
                mock(com.lautung.lingshu.oa.auth.mapper.SysUserPostMapper.class));
        ReflectionTestUtils.setField(postService, "employeeArchivePort",
                provider(archivePort(userId -> false, false, true)));
        SysPost post = new SysPost();
        post.setId(5L);
        when(postMapper.selectById(5L)).thenReturn(post);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> postService.removePost(5L));

        assertEquals(201, rejected.getCode());
        assertEquals("该岗位存在人事档案，不能删除", rejected.getMessage());
    }

    @Test
    void syncOrganizationOverwritesDeptAndReplacesPostsWithTheSinglePrimaryPost() {
        SysUserPostService postService = mock(SysUserPostService.class);
        ReflectionTestUtils.setField(userService, "sysUserPostService", postService);
        when(userMapper.update(isNull(), any())).thenReturn(1);

        userService.syncUserOrganizationFromArchive(7L, 11L, 4L);

        verify(userMapper).update(isNull(), any());
        verify(postService).replaceUserPosts(7L, List.of(4L));
    }

    @Test
    void syncOrganizationWithoutPostClearsThePosts() {
        SysUserPostService postService = mock(SysUserPostService.class);
        ReflectionTestUtils.setField(userService, "sysUserPostService", postService);
        when(userMapper.update(isNull(), any())).thenReturn(1);

        userService.syncUserOrganizationFromArchive(7L, 11L, null);

        verify(postService).replaceUserPosts(7L, List.of());
    }

    @Test
    void deactivateOnResignBumpsTheTokenVersionDisablesStatusAndSaTokenState() {
        TokenSessionService tokenSessionService = mock(TokenSessionService.class);
        ReflectionTestUtils.setField(userService, "tokenSessionService", tokenSessionService);
        when(userMapper.bumpTokenVersion(7L)).thenReturn(1);
        when(userMapper.update(isNull(), any())).thenReturn(1);

        userService.deactivateUserOnResign(7L);

        verify(userMapper).bumpTokenVersion(7L);
        verify(userMapper).update(isNull(), any());
        verify(tokenSessionService).disableUser(7L);
        // 离职停用不删在线会话、不强退（ADR 0071）：只置停用态。
        verify(tokenSessionService, never()).invalidateAllForUser(anyLong());
    }

    @Test
    void deactivateOnResignRejectsAMissingUser() {
        when(userMapper.bumpTokenVersion(7L)).thenReturn(0);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> userService.deactivateUserOnResign(7L));

        assertEquals(201, rejected.getCode());
        assertEquals("用户不存在", rejected.getMessage());
    }

    private void injectArchivePort(ObjectProvider<EmployeeArchivePort> provider) {
        ReflectionTestUtils.setField(userService, "employeeArchivePort", provider);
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
