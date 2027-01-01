package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.grant.BackofficeGrant;
import com.lautung.lingshu.oa.auth.repository.SysMenuRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.service.PermissionCacheInvalidator;
import com.lautung.lingshu.oa.auth.service.SysRoleMenuService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysMenu;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysRoleMenu;
import com.lautung.lingshu.oa.vo.system.AssginMenuVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * updateMenu 的落库形状判定（ADR 0036）：目录转成菜单页而组件仍为空时拒绝。
 * 显式送空白的组件路径已在 HTTP 边界被 DTO 拒绝；这里只判「请求不发 component、沿用旧行」的形状。
 * 持久化经 Repository（#455，ADR 0086）。
 */
class SysMenuServiceImplTest {

    private final SysMenuRepository menuRepository = mock(SysMenuRepository.class);
    private final SysRoleRepository roleRepository = mock(SysRoleRepository.class);
    private final SysRoleMenuService roleMenuService = mock(SysRoleMenuService.class);
    private final PermissionCacheInvalidator cacheInvalidator = mock(PermissionCacheInvalidator.class);
    private final BackofficeGrant backofficeGrant = mock(BackofficeGrant.class);
    private final SysMenuServiceImpl service = new SysMenuServiceImpl(
            menuRepository, roleRepository, roleMenuService, cacheInvalidator, backofficeGrant);

    @BeforeEach
    void stubDuplicatePermsCheck() {
        when(menuRepository.existsByPermsExcluding(anyString(), any())).thenReturn(false);
    }

    @Test
    void directoryConvertedToPageWithoutComponentIsRejected() {
        SysMenu existing = directory(9L, "审批查询");
        SysMenu update = new SysMenu();
        update.setId(9L);
        update.setType(1);
        update.setName("审批查询页");
        when(backofficeGrant.isBackofficeMenu(any(SysMenu.class))).thenReturn(true);
        when(menuRepository.getById(9L)).thenReturn(existing);

        BusinessException error = assertThrows(BusinessException.class, () -> service.updateMenu(update));

        assertEquals(201, error.getCode());
        assertEquals("类型为菜单时组件路径不能为空", error.getMsg());
        verify(menuRepository).getById(9L);
    }

    @Test
    void pageUpdateWithoutComponentKeepsTheExistingComponent() {
        SysMenu existing = page(4L, "部门管理", "system/sysdept/list");
        SysMenu update = new SysMenu();
        update.setId(4L);
        update.setType(1);
        update.setName("部门管理改名");
        when(backofficeGrant.isBackofficeMenu(any(SysMenu.class))).thenReturn(true);
        when(menuRepository.getById(4L)).thenReturn(existing);
        when(menuRepository.updateById(update)).thenReturn(true);

        service.updateMenu(update);

        verify(menuRepository).updateById(update);
    }

    @Test
    void buttonMustHangUnderAPage() {
        SysMenu button = button(0L);
        when(backofficeGrant.isBackofficeMenu(button)).thenReturn(true);
        when(menuRepository.getById(0L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class, () -> service.saveMenu(button));

        assertEquals(201, error.getCode());
        assertEquals("按钮必须挂在页面下", error.getMsg());
    }

    @Test
    void buttonWithPageParentIsSaved() {
        SysMenu button = button(4L);
        when(backofficeGrant.isBackofficeMenu(button)).thenReturn(true);
        when(menuRepository.getById(4L)).thenReturn(page(4L, "用户管理", "system/sysUser/list"));
        when(menuRepository.save(button)).thenReturn(true);

        service.saveMenu(button);

        verify(menuRepository).save(button);
    }

    @Test
    void buttonUpdateCanKeepTheExistingPermsAndParent() {
        SysMenu existing = button(4L);
        existing.setId(8L);
        SysMenu update = new SysMenu();
        update.setId(8L);
        update.setType(2);
        update.setName("新增用户改名");
        when(backofficeGrant.isBackofficeMenu(any(SysMenu.class))).thenReturn(true);
        when(menuRepository.getById(8L)).thenReturn(existing);
        when(menuRepository.getById(4L)).thenReturn(page(4L, "用户管理", "system/sysUser/list"));
        when(menuRepository.updateById(update)).thenReturn(true);

        service.updateMenu(update);

        verify(menuRepository).updateById(update);
    }

    @Test
    void duplicateButtonPermsAreRejected() {
        SysMenu button = button(4L);
        when(backofficeGrant.isBackofficeMenu(button)).thenReturn(true);
        when(menuRepository.getById(4L)).thenReturn(page(4L, "用户管理", "system/sysUser/list"));
        when(menuRepository.existsByPermsExcluding(anyString(), any())).thenReturn(true);

        BusinessException error = assertThrows(BusinessException.class, () -> service.saveMenu(button));

        assertEquals(201, error.getCode());
        assertEquals("权限标识已存在", error.getMsg());
        verify(menuRepository, never()).save(button);
    }

    @Test
    void aButtonUpdateExcludesItsOwnPermsFromTheUniquenessCheck() {
        SysMenu existing = button(4L);
        existing.setId(8L);
        SysMenu update = new SysMenu();
        update.setId(8L);
        update.setName("新增用户改名");
        when(backofficeGrant.isBackofficeMenu(any(SysMenu.class))).thenReturn(true);
        when(menuRepository.getById(8L)).thenReturn(existing);
        when(menuRepository.getById(4L)).thenReturn(page(4L, "用户管理", "system/sysUser/list"));
        when(menuRepository.updateById(update)).thenReturn(true);

        service.updateMenu(update);

        verify(menuRepository).existsByPermsExcluding("system:user:add", 8L);
        verify(menuRepository).updateById(update);
    }

    @Test
    void doAssignRejectsMissingRoleWithoutReadingMenusOrWritingGrants() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        when(roleRepository.findByIdForUpdate(999L)).thenReturn(null);
        AssginMenuVo request = new AssginMenuVo();
        request.setRoleId(999L);
        request.setMenuIdList(List.of(1L, 2L));

        BusinessException error = assertThrows(BusinessException.class,
                () -> realGrantService.doAssign(request));

        assertEquals(201, error.getCode());
        assertEquals("角色不存在", error.getMessage());
        verifyNoInteractions(menuRepository, roleMenuService, cacheInvalidator);
    }

    @Test
    void doAssignReadsMenuTableOnceForMultipleMenusWithoutPerItemReads() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        when(roleRepository.findByIdForUpdate(5L)).thenReturn(role(5L));
        when(roleMenuService.findByRoleId(5L)).thenReturn(List.of());

        SysMenu root = directory(1L, "系统管理");
        root.setStatus(1);
        SysMenu pageA = page(2L, "用户管理", "system/sysUser/list");
        pageA.setStatus(1);
        SysMenu pageB = page(3L, "角色管理", "system/sysRole/list");
        pageB.setStatus(1);
        SysMenu hidden = new SysMenu();
        hidden.setId(4L);
        hidden.setParentId(3L);
        hidden.setName("分配权限");
        hidden.setType(1);
        hidden.setPath("assignAuth");
        hidden.setComponent("system/sysRole/assignAuth");
        hidden.setStatus(1);
        SysMenu button = button(2L);
        button.setId(6L);
        when(menuRepository.findAllMenus()).thenReturn(List.of(root, pageA, pageB, hidden, button));

        AssginMenuVo request = new AssginMenuVo();
        request.setRoleId(5L);
        request.setMenuIdList(Arrays.asList(1L, 2L, 3L, 4L, 6L, null, 2L));

        realGrantService.doAssign(request);

        verify(menuRepository, times(1)).findAllMenus();
        verify(menuRepository, never()).getById(any());
        verify(roleMenuService).removeByRoleId(5L);
        verify(roleMenuService, times(5)).save(any(SysRoleMenu.class));
        verify(cacheInvalidator).invalidateRoleMembersAfterCommit(5L);
    }

    @Test
    void doAssignSkipsMenuTableReadWhenClearingAllMenus() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        when(roleRepository.findByIdForUpdate(5L)).thenReturn(role(5L));
        when(roleMenuService.findByRoleId(5L)).thenReturn(List.of());

        AssginMenuVo request = new AssginMenuVo();
        request.setRoleId(5L);
        request.setMenuIdList(Arrays.asList(null, null));

        realGrantService.doAssign(request);

        verifyNoInteractions(menuRepository);
        verify(roleMenuService).removeByRoleId(5L);
        verify(roleMenuService, never()).save(any(SysRoleMenu.class));
        verify(cacheInvalidator).invalidateRoleMembersAfterCommit(5L);
    }

    @Test
    void doAssignDropsUnparentedHiddenPageAndRejectsUnknownMenuWithoutWriting() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        when(roleRepository.findByIdForUpdate(5L)).thenReturn(role(5L));
        when(roleMenuService.findByRoleId(5L)).thenReturn(List.of());

        SysMenu root = directory(1L, "系统管理");
        root.setStatus(1);
        SysMenu pageB = page(3L, "角色管理", "system/sysRole/list");
        pageB.setStatus(1);
        SysMenu hidden = new SysMenu();
        hidden.setId(4L);
        hidden.setParentId(3L);
        hidden.setName("分配权限");
        hidden.setType(1);
        hidden.setPath("assignAuth");
        hidden.setComponent("system/sysRole/assignAuth");
        hidden.setStatus(1);
        when(menuRepository.findAllMenus()).thenReturn(List.of(root, pageB, hidden));

        AssginMenuVo hiddenOnly = new AssginMenuVo();
        hiddenOnly.setRoleId(5L);
        hiddenOnly.setMenuIdList(List.of(4L));
        realGrantService.doAssign(hiddenOnly);
        verify(roleMenuService, never()).save(any(SysRoleMenu.class));

        AssginMenuVo withUnknown = new AssginMenuVo();
        withUnknown.setRoleId(5L);
        withUnknown.setMenuIdList(List.of(3L, 999L));
        BusinessException error = assertThrows(BusinessException.class,
                () -> realGrantService.doAssign(withUnknown));
        assertEquals(201, error.getCode());
        assertEquals("只能授予配置菜单", error.getMessage());
        verify(roleMenuService, times(1)).removeByRoleId(5L);
    }

    @Test
    void partialUpdateWithOnlyIdAndNamePreservesExistingAttributesAndPassesRealGrant() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        SysMenu root = directory(1L, "系统管理");
        root.setPath("/system");
        root.setStatus(1);
        SysMenu page = page(4L, "部门管理", "system/sysdept/list");
        page.setSortValue(3);
        page.setStatus(1);
        when(menuRepository.findAllMenus()).thenReturn(List.of(root, page));
        when(menuRepository.getById(4L)).thenReturn(page);
        when(menuRepository.updateById(any(SysMenu.class))).thenReturn(true);

        SysMenu patch = new SysMenu();
        patch.setId(4L);
        patch.setName("部门改名");

        realGrantService.updateMenu(patch);

        verify(menuRepository).updateById(patch);
        assertNull(patch.getType());
        assertNull(patch.getParentId());
        assertNull(patch.getPath());
        assertNull(patch.getComponent());
        assertNull(patch.getStatus());
        verify(cacheInvalidator).invalidateMenuMembersAfterCommit(4L);
    }

    @Test
    void partialUpdateOnProtectedMenuAllowsRenameWhileBlockingIdentityOrStatusChanges() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        SysMenu root = directory(1L, "系统管理");
        root.setPath("/system");
        root.setStatus(1);
        SysMenu userPage = page(2L, "用户管理", "system/sysUser/list");
        userPage.setPath("/system/sysUser");
        userPage.setStatus(1);
        when(menuRepository.findAllMenus()).thenReturn(List.of(root, userPage));
        when(menuRepository.getById(2L)).thenReturn(userPage);
        when(menuRepository.updateById(any(SysMenu.class))).thenReturn(true);

        SysMenu renameOnly = new SysMenu();
        renameOnly.setId(2L);
        renameOnly.setName("用户中心");
        realGrantService.updateMenu(renameOnly);
        verify(menuRepository).updateById(renameOnly);

        SysMenu disableOnly = new SysMenu();
        disableOnly.setId(2L);
        disableOnly.setStatus(0);
        BusinessException disabledError = assertThrows(BusinessException.class,
                () -> realGrantService.updateMenu(disableOnly));
        assertEquals(201, disabledError.getCode());
        assertEquals("菜单路由不可重定义", disabledError.getMessage());

        SysMenu changeTypeOnly = new SysMenu();
        changeTypeOnly.setId(2L);
        changeTypeOnly.setType(0);
        BusinessException typeError = assertThrows(BusinessException.class,
                () -> realGrantService.updateMenu(changeTypeOnly));
        assertEquals(201, typeError.getCode());
        assertEquals("菜单路由不可重定义", typeError.getMessage());
    }

    @Test
    void updateMenuRejectsBlankPathForDirectoryPageAndButtonConversion() {
        SysMenuServiceImpl realGrantService = new SysMenuServiceImpl(
                menuRepository, roleRepository, roleMenuService, cacheInvalidator,
                new BackofficeGrant(menuRepository));
        SysMenu root = directory(1L, "系统管理");
        root.setPath("/system");
        root.setStatus(1);
        SysMenu page = page(4L, "部门管理", "system/sysdept/list");
        page.setStatus(1);
        SysMenu button = button(4L);
        button.setId(8L);
        when(menuRepository.findAllMenus()).thenReturn(List.of(root, page, button));
        when(menuRepository.getById(4L)).thenReturn(page);
        when(menuRepository.getById(8L)).thenReturn(button);

        SysMenu clearPath = new SysMenu();
        clearPath.setId(4L);
        clearPath.setPath("");
        BusinessException blankError = assertThrows(BusinessException.class,
                () -> realGrantService.updateMenu(clearPath));
        assertEquals(201, blankError.getCode());
        assertEquals("路由地址不能为空", blankError.getMessage());

        SysMenu convertButtonWithoutPath = new SysMenu();
        convertButtonWithoutPath.setId(8L);
        convertButtonWithoutPath.setType(1);
        convertButtonWithoutPath.setComponent("system/custom/list");
        BusinessException conversionError = assertThrows(BusinessException.class,
                () -> realGrantService.updateMenu(convertButtonWithoutPath));
        assertEquals(201, conversionError.getCode());
        assertEquals("路由地址不能为空", conversionError.getMessage());
        verify(menuRepository, never()).updateById(any(SysMenu.class));

        SysMenu partialButtonUpdate = new SysMenu();
        partialButtonUpdate.setId(8L);
        partialButtonUpdate.setName("按钮改名");
        partialButtonUpdate.setPath("");
        when(menuRepository.updateById(partialButtonUpdate)).thenReturn(true);
        realGrantService.updateMenu(partialButtonUpdate);
        verify(menuRepository).updateById(partialButtonUpdate);
    }

    @Test
    void updateMenuFailsExplicitlyWhenTargetMissingOrZeroRowsUpdated() {
        when(menuRepository.getById(999L)).thenReturn(null);
        SysMenu missing = new SysMenu();
        missing.setId(999L);
        missing.setName("不存在");
        BusinessException missingError = assertThrows(BusinessException.class,
                () -> service.updateMenu(missing));
        assertEquals(201, missingError.getCode());
        assertEquals("菜单不存在", missingError.getMessage());

        SysMenu existing = page(4L, "部门管理", "system/sysdept/list");
        SysMenu update = new SysMenu();
        update.setId(4L);
        update.setName("并发已删");
        when(menuRepository.getById(4L)).thenReturn(existing);
        when(backofficeGrant.isBackofficeMenu(any(SysMenu.class))).thenReturn(true);
        when(menuRepository.updateById(update)).thenReturn(false);

        BusinessException zeroRowsError = assertThrows(BusinessException.class,
                () -> service.updateMenu(update));
        assertEquals(201, zeroRowsError.getCode());
        assertEquals("菜单不存在", zeroRowsError.getMessage());
        verify(cacheInvalidator, never()).invalidateMenuMembersAfterCommit(any());
    }

    private SysRole role(Long id) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setRoleName("角色" + id);
        return role;
    }

    private SysMenu button(Long parentId) {
        SysMenu menu = new SysMenu();
        menu.setParentId(parentId);
        menu.setName("新增用户");
        menu.setType(2);
        menu.setPath("");
        menu.setComponent("");
        menu.setPerms("system:user:add");
        menu.setStatus(1);
        return menu;
    }

    private SysMenu directory(Long id, String name) {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(0L);
        menu.setName(name);
        menu.setType(0);
        menu.setPath("query");
        menu.setComponent("");
        return menu;
    }

    private SysMenu page(Long id, String name, String component) {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(1L);
        menu.setName(name);
        menu.setType(1);
        menu.setPath("deptList");
        menu.setComponent(component);
        return menu;
    }
}
