package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysRoleMenuMapper;
import com.lautung.lingshu.oa.model.system.SysRoleMenu;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 角色菜单关联持久化入口（#455，ADR 0086）：按角色/菜单读与按角色清理收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class SysRoleMenuRepository extends CrudRepository<SysRoleMenuMapper, SysRoleMenu> {

    /** 角色的菜单授予行。 */
    public List<SysRoleMenu> findByRoleId(Long roleId) {
        return list(new LambdaQueryWrapper<SysRoleMenu>()
                .eq(SysRoleMenu::getRoleId, roleId));
    }

    /** 菜单被哪些角色授予。 */
    public List<SysRoleMenu> findByMenuId(Long menuId) {
        return list(new LambdaQueryWrapper<SysRoleMenu>()
                .eq(SysRoleMenu::getMenuId, menuId));
    }

    /** 清空角色的菜单授予行（逻辑删除）。 */
    public boolean deleteByRoleId(Long roleId) {
        return baseMapper.delete(new LambdaQueryWrapper<SysRoleMenu>()
                .eq(SysRoleMenu::getRoleId, roleId)) > 0;
    }
}
