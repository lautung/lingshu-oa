package com.lautung.lingshu.oa.auth.datascope;

import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysRoleRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRoleRepository;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysRoleDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.model.system.SysUserRole;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 数据范围解析器（ADR 0053/0057）：把用户角色上的五档 {@code sys_role.data_scope} 解析成
 * {@link DataScope}，每个请求解析一次，不缓存。
 *
 * <p>五档：{@code 1} 全部、{@code 2} 自定部门（读 {@code sys_role_dept}）、{@code 3} 本部门、
 * {@code 4} 本部门及以下（{@code ancestors LIKE '%,<本部门 id>,%'}，含自身）、{@code 5} 仅本人。
 * 多角色取并集：任一角色 {@code 1} → {@code unrestricted}；{@code 2/3/4} 的部门并进部门集；
 * 任一角色 {@code 5} → 设本人行。没有角色、或只有 {@code 3/4} 但本人无部门，得到空集 → 零行。
 *
 * <p>只返回值对象，不猜业务列：部门列与本人列由四个接入查询各自回答。
 *
 * <p>实现放在 auth（读角色与组织表），消费方只依赖 security 的 {@link DataScopeProvider}：
 * audit 这类下游模块不能反向依赖 auth（ADR 0054 的模块边）。持久化经 Repository（#455，ADR 0086）。
 */
@Component
public class DataScopeResolver implements DataScopeProvider {

    private static final int ALL = 1;
    private static final int CUSTOM_DEPARTMENTS = 2;
    private static final int OWN_DEPARTMENT = 3;
    private static final int OWN_DEPARTMENT_AND_BELOW = 4;
    private static final int SELF_ONLY = 5;

    private final SysUserRepository userRepository;
    private final SysUserRoleRepository userRoleRepository;
    private final SysRoleRepository roleRepository;
    private final SysRoleDeptRepository roleDeptRepository;
    private final SysDeptRepository deptRepository;

    public DataScopeResolver(SysUserRepository userRepository,
                             SysUserRoleRepository userRoleRepository,
                             SysRoleRepository roleRepository,
                             SysRoleDeptRepository roleDeptRepository,
                             SysDeptRepository deptRepository) {
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.roleRepository = roleRepository;
        this.roleDeptRepository = roleDeptRepository;
        this.deptRepository = deptRepository;
    }

    /**
     * 解析该用户可见范围。未认证（{@code userId == null}）按零行处理，调用方仍需先过认证与 gate。
     */
    @Override
    public DataScope resolve(Long userId) {
        if (userId == null) {
            return DataScope.of(Set.of(), null);
        }

        List<Long> roleIds = rolesOf(userId);
        if (roleIds.isEmpty()) {
            return DataScope.of(Set.of(), null);
        }
        List<SysRole> roles = roleRepository.findByIds(roleIds);
        if (roles.isEmpty()) {
            return DataScope.of(Set.of(), null);
        }
        if (roles.stream().anyMatch(role -> scopeOf(role) == ALL)) {
            return DataScope.unrestricted();
        }

        Set<Long> deptIds = new LinkedHashSet<>();
        deptIds.addAll(customDepartments(roles));
        deptIds.addAll(ownDepartment(roles, userId));

        boolean selfOnly = roles.stream().anyMatch(role -> scopeOf(role) == SELF_ONLY);
        return DataScope.of(deptIds, selfOnly ? userId : null);
    }

    private List<Long> rolesOf(Long userId) {
        return userRoleRepository.findByUserId(userId)
                .stream()
                .map(SysUserRole::getRoleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /** 自定部门（档位 2）：只认 {@code sys_role_dept}，且部门必须仍在当前树里。 */
    private Set<Long> customDepartments(List<SysRole> roles) {
        List<Long> customRoleIds = roles.stream()
                .filter(role -> scopeOf(role) == CUSTOM_DEPARTMENTS)
                .map(SysRole::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (customRoleIds.isEmpty()) {
            return Set.of();
        }
        List<Long> requested = roleDeptRepository.findByRoleIds(customRoleIds)
                .stream()
                .map(SysRoleDept::getDeptId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (requested.isEmpty()) {
            return Set.of();
        }
        // 软删部门不进入可见集：按当前树解析，不做历史快照。
        return deptRepository.findByIds(requested)
                .stream()
                .map(SysDept::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** 本部门（档位 3）与本部门及以下（档位 4）；本人无部门或部门已删则不产出。 */
    private Set<Long> ownDepartment(List<SysRole> roles, Long userId) {
        boolean own = roles.stream().anyMatch(role -> scopeOf(role) == OWN_DEPARTMENT);
        boolean below = roles.stream().anyMatch(role -> scopeOf(role) == OWN_DEPARTMENT_AND_BELOW);
        if (!own && !below) {
            return Set.of();
        }
        SysUser user = userRepository.getById(userId);
        Long deptId = user == null ? null : user.getDeptId();
        if (deptId == null || deptRepository.getById(deptId) == null) {
            return Set.of();
        }
        Set<Long> deptIds = new LinkedHashSet<>();
        deptIds.add(deptId);
        if (below) {
            deptIds.addAll(deptRepository.selectSubtreeIds(deptId));
        }
        return deptIds;
    }

    /** 老角色没有 data_scope 时按列默认值 5（仅本人）理解，保持受限而不是意外放开。 */
    private int scopeOf(SysRole role) {
        return role.getDataScope() == null ? SELF_ONLY : role.getDataScope();
    }
}
