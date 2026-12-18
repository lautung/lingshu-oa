package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysRoleMenuRepository;
import com.lautung.lingshu.oa.auth.service.SysRoleMenuService;
import com.lautung.lingshu.oa.model.system.SysRoleMenu;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * <p>
 * 角色菜单 服务实现类
 * </p>
 *
 * @since 2023-02-02
 */
@Service
public class SysRoleMenuServiceImpl implements SysRoleMenuService {

    private final SysRoleMenuRepository roleMenuRepository;

    public SysRoleMenuServiceImpl(SysRoleMenuRepository roleMenuRepository) {
        this.roleMenuRepository = roleMenuRepository;
    }

    @Override
    public List<SysRoleMenu> findByRoleId(Long roleId) {
        return roleMenuRepository.findByRoleId(roleId);
    }

    @Override
    public List<SysRoleMenu> findByMenuId(Long menuId) {
        return roleMenuRepository.findByMenuId(menuId);
    }

    @Override
    public boolean removeByRoleId(Long roleId) {
        return roleMenuRepository.deleteByRoleId(roleId);
    }

    @Override
    public boolean save(SysRoleMenu relation) {
        return roleMenuRepository.save(relation);
    }
}
