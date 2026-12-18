package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import com.lautung.lingshu.oa.model.system.SysRoleMenu;
import com.lautung.lingshu.oa.security.cache.PermissionCacheKey;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Invalidates the authority JSON cached under {@code perm:cache:<username>}（#237，ADR 0060
 * 的唯一 key 构造点；失效路径不再触碰迁移前的裸 username 键）.
 */
@Service
public class PermissionCacheInvalidator {

    private final RedisTemplate<String, String> redisTemplate;

    private final SysUserService sysUserService;

    private final SysUserRoleService sysUserRoleService;

    private final SysRoleMenuService sysRoleMenuService;

    public PermissionCacheInvalidator(RedisTemplate<String, String> redisTemplate,
                                      SysUserService sysUserService,
                                      SysUserRoleService sysUserRoleService,
                                      SysRoleMenuService sysRoleMenuService) {
        this.redisTemplate = redisTemplate;
        this.sysUserService = sysUserService;
        this.sysUserRoleService = sysUserRoleService;
        this.sysRoleMenuService = sysRoleMenuService;
    }

    public void invalidateUserAfterCommit(Long userId) {
        if (userId == null) {
            return;
        }
        invalidateUsersAfterCommit(List.of(userId));
    }

    public void invalidateRoleMembersAfterCommit(Long roleId) {
        if (roleId == null) {
            return;
        }
        invalidateUsersAfterCommit(userIdsInRole(roleId));
    }

    /**
     * 仍在该角色里的成员（#146）。删除角色时关系行会先被清掉，调用方必须在删行之前
     * 用本方法枚举成员，删行后再交给 {@link #invalidateUsersAfterCommit}。
     */
    public Set<Long> membersOfRole(Long roleId) {
        if (roleId == null) {
            return Set.of();
        }
        return userIdsInRole(roleId);
    }

    public void invalidateMenuMembersAfterCommit(Long menuId) {
        if (menuId == null) {
            return;
        }
        Set<Long> userIds = new LinkedHashSet<>();
        for (SysRoleMenu roleMenu : sysRoleMenuService.findByMenuId(menuId)) {
            if (roleMenu.getRoleId() != null) {
                userIds.addAll(userIdsInRole(roleMenu.getRoleId()));
            }
        }
        invalidateUsersAfterCommit(userIds);
    }

    private Set<Long> userIdsInRole(Long roleId) {
        Set<Long> userIds = new LinkedHashSet<>();
        for (SysUserRole userRole : sysUserRoleService.findByRoleId(roleId)) {
            if (userRole.getUserId() != null) {
                userIds.add(userRole.getUserId());
            }
        }
        return userIds;
    }

    public void invalidateUsersAfterCommit(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return;
        }
        List<String> usernames = sysUserService.listByIds(userIds).stream()
                .map(SysUser::getUsername)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (usernames.isEmpty()) {
            return;
        }

        Runnable deleteCachedAuthorities = () -> usernames.forEach(username ->
                redisTemplate.delete(PermissionCacheKey.of(username)));
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteCachedAuthorities.run();
                }
            });
        } else {
            deleteCachedAuthorities.run();
        }
    }
}
