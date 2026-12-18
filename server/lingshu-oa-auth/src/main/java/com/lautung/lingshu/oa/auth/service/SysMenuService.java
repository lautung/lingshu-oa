package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysMenu;
import com.lautung.lingshu.oa.vo.system.AssginMenuVo;

import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 菜单表 服务类
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysMenuService {

    //菜单列表接口
    List<SysMenu> findNodes();

    //删除菜单
    void removeMenuById(Long id);

    //查询所有菜单和角色分配的菜单
    List<SysMenu> findMenuByRoleId(Long roleId);

    //角色分配菜单
    void doAssign(AssginMenuVo assginMenuVo);

    void saveMenu(SysMenu sysMenu);

    void updateMenu(SysMenu sysMenu);

    /** 按 id 读菜单（授权契约与回读的显式方法，#455 收口）。 */
    SysMenu getById(Serializable id);

    /** 保存菜单并失效菜单成员权限缓存（契约测试直接调用，#455 显式声明）。 */
    boolean save(SysMenu menu);

    /** 更新菜单并失效菜单成员权限缓存（契约测试直接调用，#455 显式声明）。 */
    boolean updateById(SysMenu menu);
}
