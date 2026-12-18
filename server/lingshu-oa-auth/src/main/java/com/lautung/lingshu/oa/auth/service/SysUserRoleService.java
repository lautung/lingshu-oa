package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysUserRole;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 用户角色 服务类
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysUserRoleService {

    /**
     * 替换某个用户的角色集合（用户侧「分配角色」，#144）。{@code sys_user_role} 的唯一写入口，
     * 角色侧的 {@link #replaceRoleUsers(Long, Collection)} 与它共用同一张关系表。
     */
    void replaceUserRoles(Long userId, Collection<Long> roleIds);

    /**
     * 替换某个角色的成员集合（角色侧「分配用户」，#256）；空集合是合法的清空。
     */
    void replaceRoleUsers(Long roleId, Collection<Long> userIds);

    /** 用户当前的角色关联行（用户侧分配与回读）。 */
    List<SysUserRole> findByUserId(Long userId);

    /** 角色当前的成员关联行（权限缓存失效与角色侧回读）。 */
    List<SysUserRole> findByRoleId(Long roleId);

    /** 清空角色的成员关联行（删除角色时回收，逻辑删除）。 */
    boolean removeByRoleId(Long roleId);
}
