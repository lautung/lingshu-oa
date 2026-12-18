package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysMenuMapper;
import com.lautung.lingshu.oa.model.system.SysMenu;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 菜单持久化入口（#455，ADR 0086）：全表读、用户授予菜单 join 读与子菜单/perms 判存收在这里，
 * service 不再构造 Wrapper。{@code findMenuListByUserId} 的 XML 与显式存活过滤保持原样。
 */
@Repository
public class SysMenuRepository extends CrudRepository<SysMenuMapper, SysMenu> {

    /** 全表未删除菜单（维护与授予闭包读取）。 */
    public List<SysMenu> findAllMenus() {
        return baseMapper.selectList(null);
    }

    /** 用户角色授予的启用菜单（多表 join XML）。 */
    public List<SysMenu> findMenuListByUserId(Long userId) {
        return baseMapper.findMenuListByUserId(userId);
    }

    /** 直接子菜单数（删除保护）。 */
    public long countChildren(Long parentId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<SysMenu>()
                .eq(SysMenu::getParentId, parentId));
        return count == null ? 0L : count;
    }

    /** 按钮权限标识是否已被占用；编辑时排除自身行。 */
    public boolean existsByPermsExcluding(String perms, Long excludeId) {
        LambdaQueryWrapper<SysMenu> query = new LambdaQueryWrapper<SysMenu>()
                .eq(SysMenu::getPerms, perms);
        if (excludeId != null) {
            query.ne(SysMenu::getId, excludeId);
        }
        Long count = baseMapper.selectCount(query);
        return count != null && count > 0;
    }
}
