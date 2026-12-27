package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.system.SysUserDetailVo;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户名唯一的 service 层语义（ADR 0042）：查重先行给出命名拒绝，并发漏网的
 * {@code DuplicateKeyException} 翻译成同一文案；删除让位随软删同事务发生。
 * 持久化经 Repository（#455，ADR 0086）。
 */
class SysUserServiceImplTest {

    private final SysUserRepository userRepository = mock(SysUserRepository.class);
    private final SysDeptRepository deptRepository = mock(SysDeptRepository.class);
    private final SysPostService sysPostService = mock(SysPostService.class);
    private final SysUserPostService sysUserPostService = mock(SysUserPostService.class);
    private final TokenSessionService tokenSessionService = mock(TokenSessionService.class);
    private final PasswordCodec passwordCodec = mock(PasswordCodec.class);
    private final SysUserServiceImpl service = new SysUserServiceImpl(
            userRepository, deptRepository, sysPostService, sysUserPostService,
            tokenSessionService, passwordCodec, null);

    @Test
    void rejectsADuplicateUsernameBeforeWriting() {
        when(userRepository.existsByUsernameExcluding("zhangsan", null)).thenReturn(true);
        SysUser user = new SysUser();
        user.setUsername("zhangsan");

        BusinessException rejected = assertThrows(BusinessException.class, () -> service.save(user));

        assertEquals(201, rejected.getCode());
        assertEquals("用户名已存在", rejected.getMessage());
        verify(userRepository, never()).save(any(SysUser.class));
    }

    @Test
    void translatesADuplicateKeyOnInsertIntoTheNamedReject() {
        when(userRepository.existsByUsernameExcluding("zhangsan", null)).thenReturn(false);
        when(userRepository.save(any(SysUser.class))).thenThrow(new DuplicateKeyException("uk_sys_user_username"));
        SysUser user = new SysUser();
        user.setUsername("zhangsan");

        BusinessException rejected = assertThrows(BusinessException.class, () -> service.save(user));

        assertEquals(201, rejected.getCode());
        assertEquals("用户名已存在", rejected.getMessage());
    }

    @Test
    void translatesADuplicateKeyOnUpdateIntoTheNamedReject() {
        when(userRepository.existsByUsernameExcluding("zhangsan", 7L)).thenReturn(false);
        when(userRepository.updateById(any(SysUser.class))).thenThrow(new DuplicateKeyException("uk_sys_user_username"));
        SysUser user = new SysUser();
        user.setId(7L);
        user.setUsername("zhangsan");

        BusinessException rejected = assertThrows(BusinessException.class, () -> service.updateById(user));

        assertEquals(201, rejected.getCode());
        assertEquals("用户名已存在", rejected.getMessage());
    }

    @Test
    void skipsTheUniquenessCheckWhenTheUpdateDoesNotRename() {
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);
        SysUser user = new SysUser();
        user.setId(7L);

        service.updateById(user);

        verify(userRepository, never()).existsByUsernameExcluding(any(), any());
    }

    @Test
    void freesTheUsernameBeforeTheSoftDelete() {
        when(userRepository.releaseUsername(7L)).thenReturn(1);
        when(userRepository.removeById(7L)).thenReturn(true);

        assertTrue(service.removeById(7L));

        // 先让位（置空用户名的 UPDATE）再软删，两步同事务由 @Transactional 保证。
        verify(userRepository).releaseUsername(7L);
        verify(userRepository).removeById(7L);
    }

    @Test
    void changePasswordInvalidatesAllTokensForUser() {
        when(userRepository.changePassword(7L, "$2a$10$hash")).thenReturn(1);

        service.changePassword(7L, "$2a$10$hash");

        verify(userRepository).changePassword(7L, "$2a$10$hash");
        verify(tokenSessionService).invalidateAllForUser(7L);
    }

    @Test
    void changePasswordRejectsZeroRowsAffectedWithoutInvalidatingTokens() {
        when(userRepository.changePassword(99L, "$2a$10$hash")).thenReturn(0);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.changePassword(99L, "$2a$10$hash"));

        assertEquals(201, error.getCode());
        assertEquals("用户不存在", error.getMessage());
        verify(tokenSessionService, never()).invalidateAllForUser(anyLong());
    }

    @Test
    void removeByIdInvalidatesAllTokensWhenUserIsSoftDeleted() {
        when(userRepository.releaseUsername(7L)).thenReturn(1);
        when(userRepository.removeById(7L)).thenReturn(true);

        assertTrue(service.removeById(7L));
        verify(tokenSessionService).invalidateAllForUser(7L);

        when(userRepository.removeById(8L)).thenReturn(false);
        assertFalse(service.removeById(8L));
        verify(tokenSessionService, never()).invalidateAllForUser(8L);
    }

    @Test
    void removeByIdsInvalidatesAllTokensWhenUsersAreSoftDeleted() {
        when(userRepository.releaseUsernames(List.of(7L, 8L))).thenReturn(2);
        when(userRepository.removeByIds(List.of(7L, 8L))).thenReturn(true);

        assertTrue(service.removeByIds(List.of(7L, 8L)));

        verify(userRepository).releaseUsernames(List.of(7L, 8L));
        verify(userRepository).removeByIds(List.of(7L, 8L));
        verify(tokenSessionService).invalidateAllForUser(7L);
        verify(tokenSessionService).invalidateAllForUser(8L);
    }

    @Test
    void updateStatusSyncsSaTokenDisableStateAndInvalidatesBeforeReEnable() {
        SysUser enabled = new SysUser();
        enabled.setId(7L);
        enabled.setStatus(1);
        SysUser disabled = new SysUser();
        disabled.setId(7L);
        disabled.setStatus(0);
        when(userRepository.getById(7L)).thenReturn(enabled, disabled);
        when(userRepository.updateStatus(7L, 0)).thenReturn(1);
        when(userRepository.updateStatus(7L, 1)).thenReturn(1);

        service.updateStatus(7L, 0);
        service.updateStatus(7L, 1);

        verify(userRepository).updateStatus(7L, 0);
        verify(userRepository).bumpTokenVersion(7L);
        verify(userRepository).updateStatus(7L, 1);
        verify(userRepository, never()).updateById(any(SysUser.class));
        InOrder order = inOrder(tokenSessionService);
        order.verify(tokenSessionService).disableUser(7L);
        order.verify(tokenSessionService).invalidateAllForUser(7L);
        order.verify(tokenSessionService).enableUser(7L);
    }

    @Test
    void updateStatusRepeatedEnableDoesNotInvalidateActiveSessions() {
        SysUser enabled = new SysUser();
        enabled.setId(7L);
        enabled.setStatus(1);
        when(userRepository.getById(7L)).thenReturn(enabled);
        when(userRepository.updateStatus(7L, 1)).thenReturn(1);
        when(tokenSessionService.isDisabled(7L)).thenReturn(false);

        service.updateStatus(7L, 1);

        verify(userRepository).updateStatus(7L, 1);
        verify(userRepository, never()).updateById(any(SysUser.class));
        verify(tokenSessionService, never()).invalidateAllForUser(anyLong());
        verify(tokenSessionService, never()).enableUser(anyLong());
    }

    @Test
    void updateStatusRejectsMissingUserWithNamedMessage() {
        when(userRepository.getById(99L)).thenReturn(null);

        BusinessException missingBeforeUpdate = assertThrows(BusinessException.class,
                () -> service.updateStatus(99L, 0));
        assertEquals(201, missingBeforeUpdate.getCode());
        assertEquals("用户不存在", missingBeforeUpdate.getMessage());
        verify(userRepository, never()).updateStatus(anyLong(), any());
        verify(tokenSessionService, never()).disableUser(anyLong());

        SysUser existing = new SysUser();
        existing.setId(7L);
        existing.setStatus(1);
        when(userRepository.getById(7L)).thenReturn(existing);
        when(userRepository.updateStatus(7L, 0)).thenReturn(0);

        BusinessException missingOnUpdate = assertThrows(BusinessException.class,
                () -> service.updateStatus(7L, 0));
        assertEquals(201, missingOnUpdate.getCode());
        assertEquals("用户不存在", missingOnUpdate.getMessage());
        verify(tokenSessionService, never()).disableUser(anyLong());
    }

    @Test
    void updateStatusRejectsOutOfRangeStatusWithoutTouchingRepository() {
        BusinessException high = assertThrows(BusinessException.class,
                () -> service.updateStatus(7L, 2));
        assertEquals(201, high.getCode());
        assertEquals("状态只能为 0 或 1", high.getMessage());

        BusinessException low = assertThrows(BusinessException.class,
                () -> service.updateStatus(7L, -1));
        assertEquals(201, low.getCode());
        assertEquals("状态只能为 0 或 1", low.getMessage());

        BusinessException nullStatus = assertThrows(BusinessException.class,
                () -> service.updateStatus(7L, null));
        assertEquals(201, nullStatus.getCode());
        assertEquals("状态只能为 0 或 1", nullStatus.getMessage());

        verify(userRepository, never()).getById(anyLong());
        verify(userRepository, never()).updateStatus(anyLong(), any());
        verify(tokenSessionService, never()).disableUser(anyLong());
    }

    @Test
    void updateUserRejectsMissingUserAndHandlesPasswordChangeInService() {
        when(userRepository.getById(99L)).thenReturn(null);
        SysUser missing = new SysUser();
        missing.setId(99L);
        BusinessException missingError = assertThrows(BusinessException.class,
                () -> service.updateUser(missing, List.of(1L), "new-secret"));
        assertEquals(201, missingError.getCode());
        assertEquals("用户不存在", missingError.getMessage());
        verify(passwordCodec, never()).encode(any());
        verify(userRepository, never()).updateById(any(SysUser.class));

        SysUser existing = new SysUser();
        existing.setId(7L);
        existing.setStatus(1);
        existing.setPassword("stored-hash");
        when(userRepository.getById(7L)).thenReturn(existing);
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);
        when(passwordCodec.matches("same-secret", "stored-hash")).thenReturn(true);

        SysUser unchanged = new SysUser();
        unchanged.setId(7L);
        unchanged.setName("改名");
        service.updateUser(unchanged, null, "same-secret");
        verify(passwordCodec, never()).encode(any());
        verify(userRepository, never()).changePassword(anyLong(), any());

        when(passwordCodec.matches("new-secret", "stored-hash")).thenReturn(false);
        when(passwordCodec.encode("new-secret")).thenReturn("hashed-new");
        when(userRepository.changePassword(7L, "hashed-new")).thenReturn(1);

        SysUser changed = new SysUser();
        changed.setId(7L);
        changed.setPassword("should-be-cleared");
        service.updateUser(changed, null, "new-secret");
        assertNull(changed.getPassword());
        verify(userRepository).changePassword(7L, "hashed-new");
        verify(tokenSessionService).invalidateAllForUser(7L);
    }

    @Test
    void resetPasswordValidatesTargetAndEncodesBeforeDelegatingToChangePassword() {
        when(userRepository.getById(99L)).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.resetPassword(99L, "fresh-secret"));
        assertEquals(201, missing.getCode());
        assertEquals("用户不存在", missing.getMessage());
        verify(passwordCodec, never()).encode(any());
        verify(userRepository, never()).changePassword(anyLong(), any());

        SysUser existing = new SysUser();
        existing.setId(7L);
        when(userRepository.getById(7L)).thenReturn(existing);
        when(passwordCodec.encode("fresh-secret")).thenReturn("hashed-fresh");
        when(userRepository.changePassword(7L, "hashed-fresh")).thenReturn(1);

        service.resetPassword(7L, "fresh-secret");

        verify(userRepository).changePassword(7L, "hashed-fresh");
        verify(tokenSessionService).invalidateAllForUser(7L);
    }

    @Test
    void updateUserSyncsDisableAndReEnableWithoutInvalidatingAlreadyEnabledUser() {
        SysUser enabledExisting = new SysUser();
        enabledExisting.setId(7L);
        enabledExisting.setStatus(1);
        when(userRepository.getById(7L)).thenReturn(enabledExisting);
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);

        SysUser keepEnabled = new SysUser();
        keepEnabled.setId(7L);
        keepEnabled.setStatus(1);
        service.updateUser(keepEnabled, null, null);
        verify(tokenSessionService, never()).invalidateAllForUser(7L);
        verify(tokenSessionService, never()).disableUser(7L);
        verify(userRepository, never()).bumpTokenVersion(7L);

        SysUser disableUpdate = new SysUser();
        disableUpdate.setId(7L);
        disableUpdate.setStatus(0);
        service.updateUser(disableUpdate, null, null);
        verify(userRepository).bumpTokenVersion(7L);
        verify(tokenSessionService).disableUser(7L);

        SysUser disabledExisting = new SysUser();
        disabledExisting.setId(7L);
        disabledExisting.setStatus(0);
        when(userRepository.getById(7L)).thenReturn(disabledExisting);
        SysUser reEnableUpdate = new SysUser();
        reEnableUpdate.setId(7L);
        reEnableUpdate.setStatus(1);
        service.updateUser(reEnableUpdate, null, null);
        InOrder order = inOrder(tokenSessionService);
        order.verify(tokenSessionService).invalidateAllForUser(7L);
        order.verify(tokenSessionService).enableUser(7L);
    }

    @Test
    void banAndUnbanDelegateToTokenSessionServiceAndRejectSelfOrMissingUser() {
        LoginUserInfoHelper.setUserId(1L);
        try {
            BusinessException selfBan = assertThrows(BusinessException.class, () -> service.banUser(1L, 600L));
            assertEquals(201, selfBan.getCode());
            assertEquals("不能封禁当前登录用户", selfBan.getMessage());

            when(userRepository.getById(99L)).thenReturn(null);
            BusinessException missingBan = assertThrows(BusinessException.class, () -> service.banUser(99L, 600L));
            assertEquals(201, missingBan.getCode());
            assertEquals("用户不存在", missingBan.getMessage());

            SysUser target = new SysUser();
            target.setId(7L);
            target.setStatus(1);
            when(userRepository.getById(7L)).thenReturn(target);
            service.banUser(7L, 600L);
            verify(tokenSessionService).disableUser(7L, 600L);

            service.unbanUser(7L);
            verify(tokenSessionService).enableUser(7L);
        } finally {
            LoginUserInfoHelper.clear();
        }
    }

    @Test
    void banAndUnbanRejectDisabledOrPermanentlyDisabledUser() {
        LoginUserInfoHelper.setUserId(1L);
        try {
            SysUser disabled = new SysUser();
            disabled.setId(7L);
            disabled.setStatus(0);
            when(userRepository.getById(7L)).thenReturn(disabled);

            BusinessException banDisabled = assertThrows(BusinessException.class,
                    () -> service.banUser(7L, 600L));
            assertEquals(201, banDisabled.getCode());
            assertEquals("账号已停用，不能进行临时封禁", banDisabled.getMessage());

            BusinessException unbanDisabled = assertThrows(BusinessException.class,
                    () -> service.unbanUser(7L));
            assertEquals(201, unbanDisabled.getCode());
            assertEquals("账号已停用，不能通过解封恢复", unbanDisabled.getMessage());

            SysUser inconsistent = new SysUser();
            inconsistent.setId(8L);
            inconsistent.setStatus(1);
            when(userRepository.getById(8L)).thenReturn(inconsistent);
            when(tokenSessionService.isPermanentlyDisabled(8L)).thenReturn(true);

            BusinessException banPermDisabled = assertThrows(BusinessException.class,
                    () -> service.banUser(8L, 600L));
            assertEquals(201, banPermDisabled.getCode());
            assertEquals("账号已停用，不能进行临时封禁", banPermDisabled.getMessage());

            verify(tokenSessionService, never()).disableUser(anyLong(), anyLong());
            verify(tokenSessionService, never()).enableUser(anyLong());
        } finally {
            LoginUserInfoHelper.clear();
        }
    }

    @Test
    void getCurrentUserRejectsMissingOrUnauthenticatedUserWithoutNpe() {
        LoginUserInfoHelper.clear();
        try {
            BusinessException unauthenticated = assertThrows(BusinessException.class,
                    () -> service.getCurrentUser());
            assertEquals(201, unauthenticated.getCode());
            assertEquals("用户不存在", unauthenticated.getMessage());
            verify(userRepository, never()).getById(any());

            LoginUserInfoHelper.setUserId(99L);
            when(userRepository.getById(99L)).thenReturn(null);
            BusinessException missing = assertThrows(BusinessException.class,
                    () -> service.getCurrentUser());
            assertEquals(201, missing.getCode());
            assertEquals("用户不存在", missing.getMessage());

            LoginUserInfoHelper.setUserId(7L);
            SysUser existing = new SysUser();
            existing.setId(7L);
            existing.setName("张三");
            existing.setPhone("13800000000");
            when(userRepository.getById(7L)).thenReturn(existing);
            Map<String, Object> profile = service.getCurrentUser();
            assertEquals("张三", profile.get("name"));
            assertEquals("13800000000", profile.get("phone"));
        } finally {
            LoginUserInfoHelper.clear();
        }
    }

    @Test
    void updateUserAllowsNonDeptProfileEditsWhenExistingDeptIsDisabled() {
        SysDept disabledDept = new SysDept();
        disabledDept.setId(21L);
        disabledDept.setStatus(0);
        when(deptRepository.getById(21L)).thenReturn(disabledDept);

        SysUser existingInDisabledDept = new SysUser();
        existingInDisabledDept.setId(7L);
        existingInDisabledDept.setDeptId(21L);
        existingInDisabledDept.setStatus(1);
        when(userRepository.getById(7L)).thenReturn(existingInDisabledDept);
        when(userRepository.updateById(any(SysUser.class))).thenReturn(true);

        SysUser keepSameDept = new SysUser();
        keepSameDept.setId(7L);
        keepSameDept.setDeptId(21L);
        keepSameDept.setName("新名字");
        service.updateUser(keepSameDept, null, null);
        verify(userRepository).updateById(keepSameDept);

        SysUser existingInOtherDept = new SysUser();
        existingInOtherDept.setId(8L);
        existingInOtherDept.setDeptId(10L);
        existingInOtherDept.setStatus(1);
        when(userRepository.getById(8L)).thenReturn(existingInOtherDept);

        SysUser switchToDisabledDept = new SysUser();
        switchToDisabledDept.setId(8L);
        switchToDisabledDept.setDeptId(21L);
        BusinessException rejected = assertThrows(BusinessException.class,
                () -> service.updateUser(switchToDisabledDept, null, null));
        assertEquals(201, rejected.getCode());
        assertEquals("部门已停用", rejected.getMessage());
    }

    @Test
    void findDetailReturnsNullWithoutReadingPostsWhenOutOfScope() {
        DataScope scope = DataScope.of(Set.of(10L), 7L);
        when(userRepository.findByIdInScope(99L, scope)).thenReturn(Optional.empty());

        assertNull(service.findDetail(99L, scope));
        verify(sysUserPostService, never()).findUserPostIds(anyLong());

        SysUser visible = new SysUser();
        visible.setId(12L);
        visible.setUsername("bob");
        visible.setName("Bob");
        visible.setPhone("13800001111");
        visible.setDeptId(10L);
        visible.setStatus(1);
        when(userRepository.findByIdInScope(12L, scope)).thenReturn(Optional.of(visible));
        when(sysUserPostService.findUserPostIds(12L)).thenReturn(List.of(3L));

        SysUserDetailVo detail = service.findDetail(12L, scope);
        assertEquals("13800001111", detail.getPhone());
        assertEquals(10L, detail.getDeptId());
        assertEquals(List.of(3L), detail.getPostIds());
        assertFalse(detail.getHasEmployeeArchive());
    }
}
