package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.PermissionCacheInvalidator;
import com.lautung.lingshu.oa.auth.service.SysRoleMenuService;
import com.lautung.lingshu.oa.auth.service.SysRoleService;
import com.lautung.lingshu.oa.auth.service.SysUserRoleService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysRoleDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import com.lautung.lingshu.oa.vo.system.AssginRoleVo;
import com.lautung.lingshu.oa.vo.system.SysDeptOptionVo;
import com.lautung.lingshu.oa.vo.system.SysRoleDetailVo;
import com.lautung.lingshu.oa.vo.system.SysRoleUserVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class SysRoleServiceImpl implements SysRoleService {

    private static final int CUSTOM_DEPARTMENTS = 2;

    private final SysRoleRepository roleRepository;

    private final SysUserRoleService sysUserRoleService;

    private final SysRoleMenuService sysRoleMenuService;

    private final SysRoleDeptRepository roleDeptRepository;

    private final SysDeptRepository deptRepository;

    private final SysUserRepository userRepository;

    private final PermissionCacheInvalidator permissionCacheInvalidator;

    public SysRoleServiceImpl(SysRoleRepository roleRepository,
                              SysUserRoleService sysUserRoleService,
                              SysRoleMenuService sysRoleMenuService,
                              SysRoleDeptRepository roleDeptRepository,
                              SysDeptRepository deptRepository,
                              SysUserRepository userRepository,
                              PermissionCacheInvalidator permissionCacheInvalidator) {
        this.roleRepository = roleRepository;
        this.sysUserRoleService = sysUserRoleService;
        this.sysRoleMenuService = sysRoleMenuService;
        this.roleDeptRepository = roleDeptRepository;
        this.deptRepository = deptRepository;
        this.userRepository = userRepository;
        this.permissionCacheInvalidator = permissionCacheInvalidator;
    }

    @Override
    @Transactional
    public boolean updateById(SysRole role) {
        boolean updated = roleRepository.updateById(role);
        if (updated) {
            permissionCacheInvalidator.invalidateRoleMembersAfterCommit(role.getId());
        }
        return updated;
    }

    @Override
    @Transactional
    public boolean removeById(Serializable roleId) {
        Long id = Long.valueOf(roleId.toString());
        lockRoleRemoval(List.of(id));
        // 成员必须在关系行被清掉之前枚举（#146）：删行后 list 读不到，提交后的缓存失效就清不到人。
        Set<Long> members = permissionCacheInvalidator.membersOfRole(id);
        boolean removed = roleRepository.removeById(roleId);
        if (removed) {
            deleteRoleRelations(id);
            permissionCacheInvalidator.invalidateUsersAfterCommit(members);
        }
        return removed;
    }

    @Override
    @Transactional
    public boolean removeById(SysRole role) {
        return role != null && removeById(role.getId());
    }

    @Override
    @Transactional
    public boolean removeByIds(Collection<?> roleIds) {
        // 空列表（含全 null 元素）是明确拒绝而非幂等无操作，与单删删不到行同为 201 家族（#156，ADR 0040）。
        List<Long> ids = roleIds == null ? List.of() : roleIds.stream()
                .filter(java.util.Objects::nonNull)
                .map(roleId -> Long.valueOf(roleId.toString()))
                .toList();
        if (ids.isEmpty()) {
            throw new BusinessException(201, "删除列表不能为空");
        }
        lockRoleRemoval(ids);
        // 同 removeById：成员枚举先于关系行删除（#146）。
        java.util.Set<Long> members = new java.util.LinkedHashSet<>();
        ids.forEach(id -> members.addAll(permissionCacheInvalidator.membersOfRole(id)));
        boolean removed = roleRepository.removeByIds(ids);
        if (removed) {
            ids.forEach(this::deleteRoleRelations);
            permissionCacheInvalidator.invalidateUsersAfterCommit(members);
        }
        return removed;
    }

    /**
     * 删除角色的统一加锁顺序（#639 review）：先按 id 升序锁受影响 sys_user 行，再按 id 升序锁
     * sys_role 行，最后才读成员并写关系行。首条查询是锁定读（即使没有成员也先执行用户锁查询）。
     */
    private void lockRoleRemoval(List<Long> roleIds) {
        userRepository.lockMemberUserIdsForRoles(roleIds);
        roleRepository.lockByIdsForUpdate(roleIds);
    }

    @Override
    public SysRole getById(Serializable id) {
        return roleRepository.getById(id);
    }

    @Override
    public List<SysRole> list() {
        return roleRepository.list();
    }

    @Override
    public IPage<SysRole> findRolePage(Page<SysRole> page, String roleName) {
        return roleRepository.pageByRoleName(page, roleName);
    }

    /** 删角色时同步回收授予关系行：用户-角色、角色-菜单与自定部门（#146/#225，逻辑删除）。 */
    private void deleteRoleRelations(Long roleId) {
        sysUserRoleService.removeByRoleId(roleId);
        sysRoleMenuService.removeByRoleId(roleId);
        clearDeptRows(roleId);
    }

    //1 查询所有角色 和 当前用户所属角色
    @Override
    public Map<String, Object> findRoleDataByUserId(Long userId) {
        return findRoleDataByUserId(userId, DataScope.unrestricted());
    }

    @Override
    public Map<String, Object> findRoleDataByUserId(Long userId, DataScope scope) {
        if (userRepository.findByIdInScope(userId, scope).isEmpty()) {
            throw new BusinessException(201, "用户不存在");
        }

        //1 查询所有角色，返回list集合，返回
        List<SysRole> allRoleList = roleRepository.list();

        //2 根据userid查询 角色用户关系表，查询userid对应所有角色id
        List<SysUserRole> existUserRoleList = sysUserRoleService.findByUserId(userId);

        List<Long> existRoleIdList =
                existUserRoleList.stream().map(c -> c.getRoleId()).collect(Collectors.toList());

        //3 根据查询所有角色id，找到对应角色信息
        //根据角色id到所有的角色的list集合进行比较
        List<SysRole> assignRoleList = new ArrayList<>();
        for (SysRole sysRole : allRoleList) {
            //比较
            if (existRoleIdList.contains(sysRole.getId())) {
                assignRoleList.add(sysRole);
            }
        }

        //4 把得到两部分数据封装map集合，返回
        Map<String, Object> roleMap = new HashMap<>();
        roleMap.put("assginRoleList", assignRoleList);
        roleMap.put("allRolesList", allRoleList);
        return roleMap;
    }

    //2 为用户分配角色
    @Override
    @Transactional
    public void doAssign(AssginRoleVo assginRoleVo) {
        doAssign(assginRoleVo, DataScope.unrestricted());
    }

    @Override
    @Transactional
    public void doAssign(AssginRoleVo assginRoleVo, DataScope scope) {
        Long targetUserId = assginRoleVo == null ? null : assginRoleVo.getUserId();
        // 整体替换先按目标用户行锁串行化（PG READ COMMITTED 下并发 delete+insert 会并集/重复）。
        if (userRepository.findByIdInScopeForUpdate(targetUserId, scope).isEmpty()) {
            throw new BusinessException(201, "用户不存在");
        }
        //校验必须在删除既有分配之前：任何非法 id 都拒绝整个分配，不改动用户既有角色（#144）。
        //已删除角色走 @TableLogic 逻辑删除，批量查询读不到，与不存在的 id 一并拒绝（#481）。
        // 整体替换走 sys_user_role 的唯一写入口；空值过滤、重复 id 去重，空列表是合法的清空。
        List<Long> requestedRoleIds = assginRoleVo.getRoleIdList();
        List<Long> roleIdList = requestedRoleIds == null
                ? List.of()
                : requestedRoleIds.stream()
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new))
                        .stream()
                        .toList();
        if (!roleIdList.isEmpty()) {
            // 第二步按 id 升序锁受影响 sys_role 行（并入用户当前角色，和 assignUsers 共用同一锁序）。
            Set<Long> existingIds = new LinkedHashSet<>(
                    roleRepository.lockAffectedRoleIdsForUserReplacement(targetUserId, roleIdList));
            // 锁定结果含用户现有角色（超集），只校验本次请求的角色都在其中。
            if (!existingIds.containsAll(roleIdList)) {
                throw new BusinessException(201, "只能分配已存在的角色");
            }
        } else {
            // 即使只清空角色，也要锁定受影响角色行，避免与并发 assignUsers 反向并集。
            roleRepository.lockAffectedRoleIdsForUserReplacement(targetUserId, roleIdList);
        }
        sysUserRoleService.replaceUserRoles(assginRoleVo.getUserId(), roleIdList);
        permissionCacheInvalidator.invalidateUserAfterCommit(assginRoleVo.getUserId());
    }

    @Override
    public IPage<SysRoleUserVo> findRoleUsers(Long roleId, String keyword, Boolean assigned,
                                              Long page, Long limit) {
        if (roleId == null || getById(roleId) == null) {
            throw new BusinessException(201, "角色不存在");
        }
        Page<SysUser> pageParam = PageWindow.of(page, limit);
        // 成员集合先读出来：@TableLogic 由实体查询带出 is_deleted = 0，service 不再拼存活谓词。
        Set<Long> memberIds = memberIdsOf(roleId);

        // 角色是全局配置：成员列表不套数据范围（ADR 0056 的例外由本端点自己声明）。
        IPage<SysUser> users = userRepository.pageRoleMembers(pageParam, memberIds, keyword, assigned);
        Page<SysRoleUserVo> result = new Page<>(users.getCurrent(), users.getSize(), users.getTotal());
        result.setRecords(users.getRecords().stream()
                .map(user -> toRoleUserVo(user,
                        assigned != null ? assigned : memberIds.contains(user.getId())))
                .toList());
        return result;
    }

    @Override
    @Transactional
    public void assignUsers(Long roleId, List<Long> userIds) {
        if (roleId == null) {
            throw new BusinessException(201, "角色不存在");
        }
        // 校验必须在删除既有成员之前：任何非法 id 都拒绝整个分配，不改动角色成员（#144 同一纪律）。
        List<Long> requested = userIds == null
                ? List.of()
                : userIds.stream()
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new))
                        .stream()
                        .toList();
        // 全局锁序（#639 review）：首条查询按 id 升序锁受影响 sys_user 行（请求用户 ∪ 角色当前成员），
        // 再按 id 升序锁 sys_role，最后读成员并写关系行；与 doAssign / 删角色路径一致，消除交叉锁环。
        Set<Long> lockedUserIds = new LinkedHashSet<>(
                userRepository.lockAffectedUserIdsForRoleReplacement(roleId, requested));
        if (roleRepository.findByIdForUpdate(roleId) == null) {
            throw new BusinessException(201, "角色不存在");
        }
        if (!requested.isEmpty() && !lockedUserIds.containsAll(requested)) {
            throw new BusinessException(201, "只能分配已存在的用户");
        }

        // 移出与加入的成员权限都可能变化，两边都在关系行变化前/后收集，提交后统一失效。
        Set<Long> affected = new LinkedHashSet<>(permissionCacheInvalidator.membersOfRole(roleId));
        sysUserRoleService.replaceRoleUsers(roleId, requested);
        affected.addAll(requested);
        permissionCacheInvalidator.invalidateUsersAfterCommit(affected);
    }

    private Set<Long> memberIdsOf(Long roleId) {
        return sysUserRoleService.findByRoleId(roleId)
                .stream()
                .map(SysUserRole::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private SysRoleUserVo toRoleUserVo(SysUser user, boolean assigned) {
        SysRoleUserVo vo = new SysRoleUserVo();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setName(user.getName());
        vo.setPhone(user.getPhone());
        vo.setDeptId(user.getDeptId());
        vo.setStatus(user.getStatus());
        vo.setAssigned(assigned);
        return vo;
    }

    @Override
    public List<String> findRoleCodesByUserId(Long userId) {
        if (userId == null) {
            return List.of();
        }
        List<Long> roleIds = sysUserRoleService.findByUserId(userId)
                .stream()
                .map(SysUserRole::getRoleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return roleRepository.findByIds(roleIds)
                .stream()
                .map(SysRole::getRoleCode)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    @Override
    @Transactional
    public void saveRole(SysRole role, List<Long> deptIds) {
        int dataScope = scopeOf(role);
        role.setDataScope(dataScope);
        // 先校验部门再写角色：非法部门不留下半个角色（同一事务里的明确拒绝）。
        List<Long> normalizedDeptIds = dataScope == CUSTOM_DEPARTMENTS
                ? validateDeptIds(deptIds)
                : List.of();
        if (dataScope == CUSTOM_DEPARTMENTS && normalizedDeptIds.isEmpty()) {
            throw new BusinessException(201, "自定部门不能为空");
        }
        if (!roleRepository.save(role)) {
            throw new BusinessException(201, "角色保存失败");
        }
        if (dataScope == CUSTOM_DEPARTMENTS) {
            replaceDeptRows(role.getId(), normalizedDeptIds);
        }
    }

    @Override
    @Transactional
    public void updateRole(SysRole role, List<Long> deptIds) {
        SysRole existing = role.getId() == null ? null : getById(role.getId());
        if (existing == null) {
            throw new BusinessException(201, "角色不存在");
        }
        int dataScope = role.getDataScope() != null ? role.getDataScope() : scopeOf(existing);
        // deptIds 为空表示不覆盖（ADR 0034）；非 2 档时即使提交部门也要按最终范围清空旧行。
        List<Long> normalizedDeptIds = deptIds != null && dataScope == CUSTOM_DEPARTMENTS
                ? validateDeptIds(deptIds)
                : null;
        if (!updateById(role)) {
            throw new BusinessException(201, "角色更新失败");
        }
        if (dataScope != CUSTOM_DEPARTMENTS) {
            clearDeptRows(role.getId());
        } else if (normalizedDeptIds != null) {
            replaceDeptRows(role.getId(), normalizedDeptIds);
        }
    }

    @Override
    public SysRoleDetailVo findDetail(Long id) {
        SysRole role = id == null ? null : getById(id);
        if (role == null) {
            return null;
        }
        SysRoleDetailVo detail = new SysRoleDetailVo();
        detail.setId(role.getId());
        detail.setRoleName(role.getRoleName());
        detail.setRoleCode(role.getRoleCode());
        detail.setDescription(role.getDescription());
        detail.setDataScope(role.getDataScope());
        detail.setDeptIds(findingDeptIds(role.getId()));
        detail.setCreateTime(role.getCreateTime());
        detail.setUpdateTime(role.getUpdateTime());
        return detail;
    }

    @Override
    public List<SysDeptOptionVo> findDeptOptions() {
        return deptRepository.findEnabledForOptions()
                .stream()
                .map(dept -> {
                    SysDeptOptionVo option = new SysDeptOptionVo();
                    option.setId(dept.getId());
                    option.setName(dept.getName());
                    option.setParentId(dept.getParentId());
                    return option;
                })
                .toList();
    }

    /** 只接受存在且未删除的部门；去重后保持提交顺序。 */
    private List<Long> validateDeptIds(List<Long> deptIds) {
        if (deptIds == null) {
            return List.of();
        }
        List<Long> distinct = deptIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .stream()
                .toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        List<Long> existing = deptRepository.findByIds(distinct).stream()
                .map(SysDept::getId)
                .toList();
        if (existing.size() != distinct.size()) {
            throw new BusinessException(201, "只能选择已存在的部门");
        }
        return distinct;
    }

    private List<Long> findingDeptIds(Long roleId) {
        return roleDeptRepository.findByRoleIdOrderedById(roleId)
                .stream()
                .map(SysRoleDept::getDeptId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private void replaceDeptRows(Long roleId, List<Long> deptIds) {
        clearDeptRows(roleId);
        for (Long deptId : deptIds) {
            SysRoleDept relation = new SysRoleDept();
            relation.setRoleId(roleId);
            relation.setDeptId(deptId);
            roleDeptRepository.save(relation);
        }
    }

    private void clearDeptRows(Long roleId) {
        roleDeptRepository.deleteByRoleId(roleId);
    }

    /** 未设置 data_scope 的老角色按 5（仅本人）理解，与 DataScopeResolver 同一口径。 */
    private int scopeOf(SysRole role) {
        return role.getDataScope() == null ? 5 : role.getDataScope();
    }

}
