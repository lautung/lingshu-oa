package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.grant.BackofficeGrant;
import com.lautung.lingshu.oa.auth.repository.SysMenuRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.service.PermissionCacheInvalidator;
import com.lautung.lingshu.oa.auth.service.SysMenuService;
import com.lautung.lingshu.oa.auth.service.SysRoleMenuService;
import com.lautung.lingshu.oa.auth.utils.MenuHelper;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysMenu;
import com.lautung.lingshu.oa.model.system.SysRoleMenu;
import com.lautung.lingshu.oa.vo.system.AssginMenuVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 菜单表 服务实现类
 * </p>
 *
 * @since 2023-02-02
 */
@Service
public class SysMenuServiceImpl implements SysMenuService {

    // 落库形状：#221 把审批两棵树迁入 /system，根行的 path 是相对段 processSet/processMgr，
    // 不是旧的顶层绝对路径；保护集必须跟着库里的 raw path 走，否则根目录可以被删掉或改名。
    private static final Set<String> PROTECTED_MENU_PATHS = Set.of(
            "/system/sysUser", "/system/sysRole", "/system/sysMenu", "/system", "processSet", "processMgr");

    private final SysMenuRepository menuRepository;

    private final SysRoleRepository roleRepository;

    private final SysRoleMenuService sysRoleMenuService;

    private final PermissionCacheInvalidator permissionCacheInvalidator;

    private final BackofficeGrant backofficeGrant;

    public SysMenuServiceImpl(SysMenuRepository menuRepository,
                              SysRoleRepository roleRepository,
                              SysRoleMenuService sysRoleMenuService,
                              PermissionCacheInvalidator permissionCacheInvalidator,
                              BackofficeGrant backofficeGrant) {
        this.menuRepository = menuRepository;
        this.roleRepository = roleRepository;
        this.sysRoleMenuService = sysRoleMenuService;
        this.permissionCacheInvalidator = permissionCacheInvalidator;
        this.backofficeGrant = backofficeGrant;
    }

    @Override
    @Transactional
    public boolean save(SysMenu menu) {
        boolean saved = menuRepository.save(menu);
        if (saved) {
            permissionCacheInvalidator.invalidateMenuMembersAfterCommit(menu.getId());
        }
        return saved;
    }

    @Override
    @Transactional
    public boolean updateById(SysMenu menu) {
        boolean updated = menuRepository.updateById(menu);
        if (updated) {
            permissionCacheInvalidator.invalidateMenuMembersAfterCommit(menu.getId());
        }
        return updated;
    }

    @Override
    public SysMenu getById(Serializable id) {
        return menuRepository.getById(id);
    }

    //菜单列表接口
    @Override
    public List<SysMenu> findNodes() {
        return MenuHelper.buildTree(backofficeGrant.backofficeMenus());
    }

    //删除菜单
    @Override
    @Transactional
    public void removeMenuById(Long id) {
        SysMenu menu = menuRepository.getById(id);
        if (menu != null && isProtectedMenuPath(menu.getPath())) {
            throw new BusinessException(201, "配置菜单入口不能删除");
        }

        //判断当前菜单是否有下一层菜单
        if (menuRepository.countChildren(id) > 0) {
            throw new BusinessException(201, "菜单不能删除");
        }
        boolean removed = menuRepository.removeById(id);
        if (removed) {
            permissionCacheInvalidator.invalidateMenuMembersAfterCommit(id);
        }
    }

    //查询所有菜单和角色分配的菜单
    @Override
    public List<SysMenu> findMenuByRoleId(Long roleId) {
        //1 只取配置类菜单，并只保留启用项
        List<SysMenu> allSysMenuList = backofficeGrant.backofficeMenus().stream()
                .filter(item -> Objects.equals(item.getStatus(), 1))
                .collect(Collectors.toList());

        //2 根据角色id roleId查询 角色菜单关系表里面 角色id对应所有的菜单id
        List<SysRoleMenu> sysRoleMenuList = sysRoleMenuService.findByRoleId(roleId);

        //3 根据获取菜单id，获取对应菜单对象
        List<Long> menuIdList = sysRoleMenuList.stream().map(c -> c.getMenuId()).collect(Collectors.toList());

        //3.1 拿着菜单id 和所有菜单集合里面id进行比较，如果相同封装
        allSysMenuList.stream().forEach(item -> {
            if (menuIdList.contains(item.getId())) {
                item.setSelect(true);
            } else {
                item.setSelect(false);
            }
        });

        //4 返回规定树形显示格式菜单列表
        List<SysMenu> sysMenuList = MenuHelper.buildTree(allSysMenuList);
        return sysMenuList;
    }

    //为角色分配菜单
    @Override
    @Transactional
    public void doAssign(AssginMenuVo assginMenuVo) {
        Long roleId = assginMenuVo == null ? null : assginMenuVo.getRoleId();
        // 整体替换先按角色行锁串行化（PG READ COMMITTED 无间隙锁，并发 delete+insert 会并集/重复）。
        if (roleId == null || roleRepository.findByIdForUpdate(roleId) == null) {
            throw new BusinessException(201, "角色不存在");
        }

        Set<Long> existingMenuIds = sysRoleMenuService.findByRoleId(roleId).stream()
                .map(SysRoleMenu::getMenuId)
                .collect(Collectors.toSet());

        List<Long> requestedMenuIds = assginMenuVo.getMenuIdList();
        Set<Long> requested = new LinkedHashSet<>();
        if (requestedMenuIds != null) {
            requestedMenuIds.stream().filter(Objects::nonNull).forEach(requested::add);
        }
        List<Long> assignableMenuIds = new ArrayList<>();
        if (!requested.isEmpty()) {
            // 一次预加载全量菜单树快照（#481），避免循环内逐项查表与 2N 次全表读。
            BackofficeGrant.MenuCatalog catalog = backofficeGrant.menuCatalog();
            for (Long menuId : requested) {
                SysMenu menu = catalog.find(menuId);
                if (!catalog.isGrantableBackofficeMenu(menu)) {
                    // Drop legacy non-config-menu grants when the role is resubmitted.
                    // A newly requested invalid ID still rejects the whole assignment.
                    if (existingMenuIds.contains(menuId)) {
                        continue;
                    }
                    throw new BusinessException(201, "只能授予配置菜单");
                }
                // 隐藏页不单独构成权限（ADR 0056）：可见父页面未同时提交时不落库。
                Long visibleParentId = catalog.visiblePageParentId(menu);
                if (visibleParentId != null && !requested.contains(visibleParentId)) {
                    continue;
                }
                assignableMenuIds.add(menuId);
            }
        }

        //1 根据角色id 删除菜单角色表 分配数据
        sysRoleMenuService.removeByRoleId(roleId);

        //2 从参数里面获取角色新分配菜单id列表，
        // 进行遍历，把每个id数据添加菜单角色表
        for (Long menuId : assignableMenuIds) {
            SysRoleMenu sysRoleMenu = new SysRoleMenu();
            sysRoleMenu.setMenuId(menuId);
            sysRoleMenu.setRoleId(roleId);
            sysRoleMenuService.save(sysRoleMenu);
        }
        permissionCacheInvalidator.invalidateRoleMembersAfterCommit(roleId);
    }

    @Override
    public void saveMenu(SysMenu sysMenu) {
        if (sysMenu != null && isProtectedMenuPath(sysMenu.getPath())) {
            throw new BusinessException(201, "菜单路由不可重定义");
        }
        if (sysMenu == null || !backofficeGrant.isBackofficeMenu(sysMenu)) {
            throw new BusinessException(201, "只能维护配置菜单");
        }
        if (!Objects.equals(sysMenu.getType(), 2) && !StringUtils.hasText(sysMenu.getPath())) {
            throw new BusinessException(201, "路由地址不能为空");
        }
        validateButtonShape(sysMenu, null);
        save(sysMenu);
    }

    @Override
    public void updateMenu(SysMenu sysMenu) {
        if (sysMenu == null || sysMenu.getId() == null) {
            throw new BusinessException(201, "菜单不存在");
        }
        SysMenu existingMenu = menuRepository.getById(sysMenu.getId());
        if (existingMenu == null) {
            throw new BusinessException(201, "菜单不存在");
        }
        SysMenu merged = mergeMenu(existingMenu, sysMenu);
        if (!backofficeGrant.isBackofficeMenu(merged)) {
            throw new BusinessException(201, "只能维护配置菜单");
        }
        String oldPath = existingMenu.getPath();
        String newPath = merged.getPath();
        boolean reservedPathIsChanging = isProtectedMenuPath(newPath)
                && !Objects.equals(oldPath, newPath);
        boolean reservedMenuIdentityIsChanging = isProtectedMenuPath(oldPath)
                && (!Objects.equals(oldPath, newPath)
                || !Objects.equals(existingMenu.getType(), merged.getType())
                || !Objects.equals(existingMenu.getParentId(), merged.getParentId()));
        boolean reservedMenuIsBeingDisabled = isProtectedMenuPath(oldPath)
                && merged.getStatus() != null
                && !Objects.equals(merged.getStatus(), 1);
        if (reservedPathIsChanging || reservedMenuIdentityIsChanging || reservedMenuIsBeingDisabled) {
            throw new BusinessException(201, "菜单路由不可重定义");
        }
        if (!Objects.equals(merged.getType(), 2) && !StringUtils.hasText(merged.getPath())) {
            throw new BusinessException(201, "路由地址不能为空");
        }
        // 请求里不发 component 即保留旧行，边界判不了目录转菜单后的最终形状，这里按落库结果判（ADR 0036）。
        if (landsAsPageWithoutComponent(merged, existingMenu)) {
            throw new BusinessException(201, "类型为菜单时组件路径不能为空");
        }
        validateButtonShape(merged, existingMenu);
        if (!updateById(sysMenu)) {
            throw new BusinessException(201, "菜单不存在");
        }
    }

    private static SysMenu mergeMenu(SysMenu existing, SysMenu patch) {
        SysMenu merged = new SysMenu();
        merged.setId(existing.getId());
        merged.setParentId(patch.getParentId() != null ? patch.getParentId() : existing.getParentId());
        merged.setName(patch.getName() != null ? patch.getName() : existing.getName());
        merged.setType(patch.getType() != null ? patch.getType() : existing.getType());
        merged.setPath(patch.getPath() != null ? patch.getPath() : existing.getPath());
        merged.setComponent(patch.getComponent() != null ? patch.getComponent() : existing.getComponent());
        merged.setPerms(patch.getPerms() != null ? patch.getPerms() : existing.getPerms());
        merged.setIcon(patch.getIcon() != null ? patch.getIcon() : existing.getIcon());
        merged.setSortValue(patch.getSortValue() != null ? patch.getSortValue() : existing.getSortValue());
        merged.setStatus(patch.getStatus() != null ? patch.getStatus() : existing.getStatus());
        return merged;
    }

    /**
     * 按钮点的落库形状（ADR 0056）：必须挂在页面上，perms 必填，path/component 为空。
     * 更新请求省略的字段沿用旧行，因此按最终形状判，而不是只看请求体。
     */
    private void validateButtonShape(SysMenu update, SysMenu existing) {
        Integer type = update.getType() != null
                ? update.getType()
                : (existing == null ? null : existing.getType());
        if (!Objects.equals(type, 2)) {
            return;
        }
        Long parentId = update.getParentId() != null
                ? update.getParentId()
                : (existing == null ? null : existing.getParentId());
        SysMenu parent = parentId == null ? null : menuRepository.getById(parentId);
        if (parent == null || !Objects.equals(parent.getType(), 1)) {
            throw new BusinessException(201, "按钮必须挂在页面下");
        }
        String perms = update.getPerms() != null
                ? update.getPerms()
                : (existing == null ? null : existing.getPerms());
        String path = update.getPath() != null
                ? update.getPath()
                : (existing == null ? null : existing.getPath());
        String component = update.getComponent() != null
                ? update.getComponent()
                : (existing == null ? null : existing.getComponent());
        if (!StringUtils.hasText(perms)) {
            throw new BusinessException(201, "按钮权限标识不能为空");
        }
        if (StringUtils.hasText(path)) {
            throw new BusinessException(201, "按钮的路由地址必须为空");
        }
        if (StringUtils.hasText(component)) {
            throw new BusinessException(201, "按钮的组件路径必须为空");
        }
        Long excludeId = existing == null ? null : existing.getId();
        if (menuRepository.existsByPermsExcluding(perms, excludeId)) {
            throw new BusinessException(201, "权限标识已存在");
        }
    }

    /** 更新落库后的最终形状：请求字段为空沿用旧行。目录转成菜单页而组件仍为空时拒绝。 */
    private boolean landsAsPageWithoutComponent(SysMenu update, SysMenu existing) {
        Integer type = update.getType() != null
                ? update.getType()
                : (existing == null ? null : existing.getType());
        String component = update.getComponent() != null
                ? update.getComponent()
                : (existing == null ? null : existing.getComponent());
        return Objects.equals(type, 1) && !StringUtils.hasText(component);
    }

    private boolean isProtectedMenuPath(String path) {
        return path != null && PROTECTED_MENU_PATHS.contains(path);
    }

}
