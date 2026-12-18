package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysUserRoleRepository;
import com.lautung.lingshu.oa.auth.service.SysUserRoleService;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 用户角色 服务实现类
 * </p>
 *
 * @since 2023-02-02
 */
@Service
public class SysUserRoleServiceImpl implements SysUserRoleService {

    private final SysUserRoleRepository userRoleRepository;

    public SysUserRoleServiceImpl(SysUserRoleRepository userRoleRepository) {
        this.userRoleRepository = userRoleRepository;
    }

    @Override
    @Transactional
    public void replaceUserRoles(Long userId, Collection<Long> roleIds) {
        replace(userId, roleIds, true);
    }

    @Override
    @Transactional
    public void replaceRoleUsers(Long roleId, Collection<Long> userIds) {
        replace(roleId, userIds, false);
    }

    /**
     * 同一张关系表的整体替换：按固定侧删干净后逐行重建。
     * {@code fixedIsUser=true} 表示固定 userId、集合是 roleIds；false 则固定 roleId、集合是 userIds。
     * 两个公共入口保留各自的语义，不把方向判断漏给调用方。
     */
    private void replace(Long fixedId, Collection<Long> otherIds, boolean fixedIsUser) {
        if (fixedIsUser) {
            userRoleRepository.deleteByUserId(fixedId);
        } else {
            userRoleRepository.deleteByRoleId(fixedId);
        }
        for (Long otherId : otherIds) {
            SysUserRole relation = new SysUserRole();
            relation.setUserId(fixedIsUser ? fixedId : otherId);
            relation.setRoleId(fixedIsUser ? otherId : fixedId);
            userRoleRepository.save(relation);
        }
    }

    @Override
    public List<SysUserRole> findByUserId(Long userId) {
        return userRoleRepository.findByUserId(userId);
    }

    @Override
    public List<SysUserRole> findByRoleId(Long roleId) {
        return userRoleRepository.findByRoleId(roleId);
    }

    @Override
    public boolean removeByRoleId(Long roleId) {
        return userRoleRepository.deleteByRoleId(roleId);
    }
}
