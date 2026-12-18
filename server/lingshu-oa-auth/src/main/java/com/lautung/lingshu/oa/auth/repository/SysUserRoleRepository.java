package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysUserRoleMapper;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 用户角色关联持久化入口（#455，ADR 0086）：按用户/角色读与按固定侧清理收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class SysUserRoleRepository extends CrudRepository<SysUserRoleMapper, SysUserRole> {

    /** 用户当前的角色关联行。 */
    public List<SysUserRole> findByUserId(Long userId) {
        return list(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getUserId, userId));
    }

    /** 角色当前的成员关联行。 */
    public List<SysUserRole> findByRoleId(Long roleId) {
        return list(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getRoleId, roleId));
    }

    /** 清空用户的角色关联行（逻辑删除）。 */
    public boolean deleteByUserId(Long userId) {
        return baseMapper.delete(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getUserId, userId)) > 0;
    }

    /** 清空角色的成员关联行（逻辑删除）。 */
    public boolean deleteByRoleId(Long roleId) {
        return baseMapper.delete(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getRoleId, roleId)) > 0;
    }
}
