package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysRoleMenu;

import java.util.List;

/**
 * <p>
 * 角色菜单 服务类
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysRoleMenuService {

    /** 角色当前的菜单授予行。 */
    List<SysRoleMenu> findByRoleId(Long roleId);

    /** 菜单被哪些角色授予（权限缓存按菜单失效成员）。 */
    List<SysRoleMenu> findByMenuId(Long menuId);

    /** 清空角色的菜单授予行（逻辑删除）。 */
    boolean removeByRoleId(Long roleId);

    /** 新增一条角色菜单授予行。 */
    boolean save(SysRoleMenu relation);
}
