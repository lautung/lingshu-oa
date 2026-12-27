package com.lautung.lingshu.oa.auth.controller;

import com.lautung.lingshu.oa.auth.datascope.DataScopeResolver;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.vo.system.SysUserBanRequest;
import com.lautung.lingshu.oa.vo.system.SysUserQueryVo;
import com.lautung.lingshu.oa.vo.system.SysUserResetPasswordRequest;
import com.lautung.lingshu.oa.vo.system.SysUserSaveRequest;
import com.lautung.lingshu.oa.vo.system.SysUserUpdateRequest;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysUserControllerTest {

    private final SysUserService service = mock(SysUserService.class);
    private final PasswordCodec passwordCodec = mock(PasswordCodec.class);
    private final DataScopeResolver dataScopeResolver = mock(DataScopeResolver.class);
    private final com.lautung.lingshu.oa.auth.service.SysDeptService sysDeptService =
            mock(com.lautung.lingshu.oa.auth.service.SysDeptService.class);
    private final com.lautung.lingshu.oa.auth.service.SysPostService sysPostService =
            mock(com.lautung.lingshu.oa.auth.service.SysPostService.class);
    private final SysUserController controller = new SysUserController();

    @BeforeEach
    void injectDependencies() {
        ReflectionTestUtils.setField(controller, "service", service);
        ReflectionTestUtils.setField(controller, "passwordCodec", passwordCodec);
        ReflectionTestUtils.setField(controller, "dataScopeResolver", dataScopeResolver);
        ReflectionTestUtils.setField(controller, "sysDeptService", sysDeptService);
        ReflectionTestUtils.setField(controller, "sysPostService", sysPostService);
        when(dataScopeResolver.resolve(any())).thenReturn(DataScope.unrestricted());
        when(service.findUserPage(any(), any(), any(), any())).thenReturn(new Page<>(1, 10));
    }

    @AfterEach
    void clearLoginUser() {
        LoginUserInfoHelper.removeUserId();
    }

    @Test
    void updatesTheStatusAndDeletesUsers() {
        assertEquals(200, controller.updateStatus(3L, 1).getCode());
        assertEquals(200, controller.remove(3L).getCode());

        verify(service).updateStatus(3L, 1);
        verify(service).removeById(3L);
    }

    @Test
    void updateStatusRejectsOutOfRangeValues() {
        BusinessException high = assertThrows(BusinessException.class,
                () -> controller.updateStatus(3L, 2));
        assertEquals(201, high.getCode());
        assertEquals("状态只能为 0 或 1", high.getMessage());

        BusinessException low = assertThrows(BusinessException.class,
                () -> controller.updateStatus(3L, -1));
        assertEquals(201, low.getCode());
        assertEquals("状态只能为 0 或 1", low.getMessage());

        verify(service, never()).updateStatus(any(), any());
    }

    @Test
    void pagesUsersWithEveryOptionalFilter() {
        Result blank = controller.index(1L, 10L, new SysUserQueryVo());
        assertEquals(200, blank.getCode());

        SysUserQueryVo filtered = new SysUserQueryVo();
        filtered.setKeyword("张三");
        filtered.setStatus(1);
        Result result = controller.index(1L, 10L, filtered);

        assertEquals(200, result.getCode());
        assertTrue(result.getData() instanceof Page);
        verify(service).findUserPage(any(), eq(filtered), any(), eq(DataScope.unrestricted()));
    }

    @Test
    void scopesTheUserPageByDepartmentAndOwnRow() {
        LoginUserInfoHelper.setUserId(7L);
        DataScope scope = DataScope.of(Set.of(10L, 11L), 7L);
        when(dataScopeResolver.resolve(7L)).thenReturn(scope);

        controller.index(1L, 10L, new SysUserQueryVo());

        verify(service).findUserPage(any(), any(), any(), eq(scope));
    }

    @Test
    void emptyDataScopeReturnsZeroRowsInsteadOfEverything() {
        LoginUserInfoHelper.setUserId(7L);
        DataScope scope = DataScope.of(Set.of(), null);
        when(dataScopeResolver.resolve(7L)).thenReturn(scope);

        controller.index(1L, 10L, new SysUserQueryVo());

        verify(service).findUserPage(any(), any(), any(), eq(scope));
    }

    @Test
    void selfOnlyScopeUsesTheUserRowWithoutADepartmentPredicate() {
        LoginUserInfoHelper.setUserId(7L);
        DataScope scope = DataScope.of(Set.of(), 7L);
        when(dataScopeResolver.resolve(7L)).thenReturn(scope);

        controller.index(1L, 10L, new SysUserQueryVo());

        verify(service).findUserPage(any(), any(), any(), eq(scope));
    }

    @Test
    void unrestrictedScopeAddsNoPredicate() {
        LoginUserInfoHelper.setUserId(7L);
        when(dataScopeResolver.resolve(7L)).thenReturn(DataScope.unrestricted());

        controller.index(1L, 10L, new SysUserQueryVo());

        verify(service).findUserPage(any(), any(), any(), eq(DataScope.unrestricted()));
    }

    @Test
    void readsASingleUserWithTheirPosts() {
        LoginUserInfoHelper.setUserId(7L);
        DataScope scope = DataScope.of(Set.of(10L), 7L);
        when(dataScopeResolver.resolve(7L)).thenReturn(scope);
        com.lautung.lingshu.oa.vo.system.SysUserDetailVo detail = new com.lautung.lingshu.oa.vo.system.SysUserDetailVo();
        detail.setId(3L);
        detail.setPostIds(List.of(7L, 8L));
        when(service.findDetail(3L, scope)).thenReturn(detail);

        assertEquals(detail, controller.get(3L).getData());
        verify(service).findDetail(3L, scope);
    }

    @Test
    void alwaysEncodesTheSubmittedPasswordOnSave() {
        when(passwordCodec.encode("111111")).thenReturn("hashed");

        SysUserSaveRequest request = new SysUserSaveRequest();
        request.setUsername("new-user");
        request.setPassword("111111");
        request.setName("新用户");
        controller.save(request);

        ArgumentCaptor<SysUser> saved = ArgumentCaptor.forClass(SysUser.class);
        verify(service).saveUser(saved.capture(), isNull());
        assertEquals("hashed", saved.getValue().getPassword());
        assertEquals("new-user", saved.getValue().getUsername());
        assertEquals("新用户", saved.getValue().getName());
        // 创建不给主键：save 只创建（ADR 0034）。
        assertNull(saved.getValue().getId());
        // 空白密码在建账号处就被 201 挡下（RequestValidationContractTest），这里不再有跳过编码的分支。
        verify(passwordCodec, never()).encode("");
    }

    @Test
    void leavesThePasswordColumnAloneWhenAnUpdateOmitsIt() {
        SysUser existing = new SysUser();
        existing.setId(3L);
        existing.setPassword("stored");
        when(service.getById(3L)).thenReturn(existing);

        SysUserUpdateRequest update = new SysUserUpdateRequest();
        update.setId(3L);
        controller.updateById(update);

        ArgumentCaptor<SysUser> written = ArgumentCaptor.forClass(SysUser.class);
        verify(service).updateUser(written.capture(), isNull(), isNull());
        assertNull(written.getValue().getPassword());
        // 公共字段由 CommonFieldsMetaObjectHandler 填（ADR 0031），控制器不再自己写 update_time。
        assertNull(written.getValue().getUpdateTime());
        assertNull(written.getValue().getTokenVersion());
        verify(passwordCodec, never()).encode(any());
        verify(service, never()).changePassword(any(), any());
    }

    @Test
    void doesNotWriteAPasswordForAMissingRow() {
        SysUserUpdateRequest update = new SysUserUpdateRequest();
        update.setId(3L);
        update.setPassword("new-secret");
        when(service.getById(3L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.updateById(update));

        assertEquals(201, error.getCode());
        assertEquals("用户不存在", error.getMessage());
        verify(passwordCodec, never()).encode(any());
        verify(service, never()).changePassword(any(), any());
        verify(service, never()).updateById(any());
        verify(service, never()).updateUser(any(), any(), any());
    }

    @Test
    void passesPostIdsToTheTransactionalUserWrite() {
        SysUser existing = new SysUser();
        existing.setId(3L);
        existing.setPassword("stored");
        when(service.getById(3L)).thenReturn(existing);
        List<Long> postIds = List.of(7L, 8L);

        SysUserUpdateRequest update = new SysUserUpdateRequest();
        update.setId(3L);
        update.setPostIds(postIds);
        controller.updateById(update);
        verify(service).updateUser(any(SysUser.class), eq(postIds), isNull());

        SysUserSaveRequest save = new SysUserSaveRequest();
        save.setUsername("new-user");
        save.setPassword("111111");
        save.setName("新用户");
        save.setPostIds(postIds);
        when(passwordCodec.encode("111111")).thenReturn("hashed");
        controller.save(save);
        verify(service).saveUser(any(SysUser.class), eq(postIds));
    }

    @Test
    void handsTheEncodedPasswordToTheTransactionalUserWrite() {
        SysUser existing = new SysUser();
        existing.setId(3L);
        existing.setPassword("stored");
        existing.setTokenVersion(2L);
        when(service.getById(3L)).thenReturn(existing);
        when(passwordCodec.matches("new-secret", "stored")).thenReturn(false);
        when(passwordCodec.encode("new-secret")).thenReturn("hashed-new");
        SysUserUpdateRequest update = new SysUserUpdateRequest();
        update.setId(3L);
        update.setPassword("new-secret");

        controller.updateById(update);

        ArgumentCaptor<SysUser> written = ArgumentCaptor.forClass(SysUser.class);
        // 改密与用户行/岗位同步同一事务：控制器不再单独提交 changePassword（#260 二轮）。
        verify(service, never()).changePassword(any(), any());
        verify(service).updateUser(written.capture(), isNull(), eq("hashed-new"));
        assertNull(written.getValue().getPassword());
    }

    @Test
    void leavesAnIdenticalPasswordUnhashedOnUpdate() {
        SysUser existing = new SysUser();
        existing.setId(3L);
        existing.setPassword("stored-hash");
        when(service.getById(3L)).thenReturn(existing);
        when(passwordCodec.matches("same", "stored-hash")).thenReturn(true);
        SysUserUpdateRequest update = new SysUserUpdateRequest();
        update.setId(3L);
        update.setPassword("same");

        controller.updateById(update);

        ArgumentCaptor<SysUser> written = ArgumentCaptor.forClass(SysUser.class);
        verify(service).updateUser(written.capture(), isNull(), isNull());
        assertNull(written.getValue().getPassword());
        assertNull(written.getValue().getTokenVersion());
        verify(passwordCodec, never()).encode(any());
        verify(service, never()).changePassword(any(), any());
    }

    @Test
    void resetsThePasswordWithoutRequiringTheOldOne() {
        SysUser existing = new SysUser();
        existing.setId(3L);
        existing.setPassword("stored-hash");
        when(service.getById(3L)).thenReturn(existing);
        when(passwordCodec.encode("fresh-secret")).thenReturn("hashed-fresh");
        SysUserResetPasswordRequest reset = new SysUserResetPasswordRequest();
        reset.setNewPassword("fresh-secret");

        assertEquals(200, controller.resetPassword(3L, reset).getCode());

        verify(passwordCodec, never()).matches(any(), any());
        verify(service).changePassword(3L, "hashed-fresh");
        verify(service, never()).updateById(any());
    }

    @Test
    void doesNotWriteAPasswordWhenTheResetTargetIsMissing() {
        when(service.getById(3L)).thenReturn(null);
        SysUserResetPasswordRequest reset = new SysUserResetPasswordRequest();
        reset.setNewPassword("fresh-secret");

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.resetPassword(3L, reset));

        assertEquals(201, error.getCode());
        assertEquals("用户不存在", error.getMessage());
        verify(passwordCodec, never()).encode(any());
        verify(service, never()).changePassword(any(), any());
    }

    @Test
    void bansAndUnbansUserThroughService() {
        SysUserBanRequest banRequest = new SysUserBanRequest();
        banRequest.setSeconds(1800L);

        assertEquals(200, controller.ban(3L, banRequest).getCode());
        assertEquals(200, controller.unban(3L).getCode());

        verify(service).banUser(3L, 1800L);
        verify(service).unbanUser(3L);
    }
}
