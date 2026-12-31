package com.lautung.lingshu.oa.process.repository;

import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.mapper.ProcessOrgReadMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * process 域只读跨表入口（#456，ADR 0086）：{@link ProcessOrgReadMapper} 不继承
 * {@code BaseMapper}，用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}），
 * 只暴露语义读方法；每条 XML 查询显式带存活过滤（ADR 0050）。
 */
@Repository
public class ProcessOrgReadRepository {

    private final ProcessOrgReadMapper mapper;

    public ProcessOrgReadRepository(ProcessOrgReadMapper mapper) {
        this.mapper = mapper;
    }

    /** 按用户名取未删用户（不筛启用状态）的部门归属；无匹配返回空（部门负责人解析）。 */
    public Optional<SysUser> findAliveUserByUsername(String username) {
        return Optional.ofNullable(mapper.selectAliveUserByUsername(username));
    }

    /** 按用户 id 取未删用户（不筛启用状态）的部门归属；无匹配返回空（条件字段快照）。 */
    public Optional<SysUser> findAliveUserById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectAliveUserById(userId));
    }

    /** 按部门 id 取启用未删部门；无匹配返回空。 */
    public Optional<SysDept> findEnabledDeptById(Long deptId) {
        return Optional.ofNullable(mapper.selectEnabledDeptById(deptId));
    }

    /** 按用户 id 取未删用户（不筛启用状态）的用户名；无匹配返回空（发起人回读）。 */
    public Optional<String> findAliveUsernameById(Long userId) {
        return Optional.ofNullable(mapper.selectActiveUsernameById(userId));
    }

    /** 按用户 id 取启用未删用户的用户名；无匹配返回空（部门负责人解析）。 */
    public Optional<String> findEnabledUsernameById(Long userId) {
        return Optional.ofNullable(mapper.selectEnabledUsernameById(userId));
    }

    /** 角色启用成员用户名，按用户名排序。 */
    public List<String> listRoleMemberUsernames(Long roleId) {
        return mapper.selectRoleMemberUsernames(roleId);
    }

    /** 岗位启用成员用户名，按用户名排序。 */
    public List<String> listPostMemberUsernames(Long postId) {
        return mapper.selectPostMemberUsernames(postId);
    }

    /** 存活角色数（sys_role 无停用档，只认未删）。 */
    public int countAliveRole(Long roleId) {
        return mapper.countAliveRole(roleId);
    }

    /** 启用岗位数。 */
    public int countEnabledPost(Long postId) {
        return mapper.countEnabledPost(postId);
    }

    /** 规则目标选项：存活角色（按 id 升序）。 */
    public List<SysRole> listAliveRoles() {
        return mapper.selectAliveRoles();
    }

    /** 规则目标选项：启用岗位（按 id 升序）。 */
    public List<SysPost> listEnabledPosts() {
        return mapper.selectEnabledPosts();
    }

    /** 规则目标选项（#575）：启用未删用户列表。 */
    public List<SysUser> listEnabledUsers() {
        return mapper.selectEnabledUsers();
    }

    /** 版本差异名称回显（review #587）：按 id 集合批量取启用未删用户，空集不查库。 */
    public List<SysUser> listEnabledUsersByIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectEnabledUsersByIds(userIds);
    }

    /** 版本差异名称回显（review #587）：按 id 集合批量取存活角色，空集不查库。 */
    public List<SysRole> listAliveRolesByIds(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectAliveRolesByIds(roleIds);
    }

    /** 版本差异名称回显（review #587）：按 id 集合批量取启用岗位，空集不查库。 */
    public List<SysPost> listEnabledPostsByIds(Collection<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectEnabledPostsByIds(postIds);
    }

    /** 审批行发起人 user_id（存活审批行）；无行或 user_id 为空返回空。 */
    public Optional<Long> findProcessApplicantId(Long processId) {
        return Optional.ofNullable(mapper.selectProcessUserId(processId));
    }

    /** 审批行发起时冻结的条件字段快照（存活审批行）；无行或为空返回空（#595）。 */
    public Optional<String> findConditionSnapshotByProcessId(Long processId) {
        return Optional.ofNullable(mapper.selectConditionSnapshotByProcessId(processId));
    }

    /** 给定用户 id 中启用且未删的 id。 */
    public List<Long> listActiveUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectActiveUserIds(userIds);
    }

    /** 启用且未删用户（id + name），排除指定 id，按 name、id 排序；原生 LIMIT/OFFSET 分页（#469）。 */
    public List<SysUser> listEnabledRecipientsExcluding(Long excludedUserId, long offset, long limit) {
        return mapper.selectEnabledRecipientsExcluding(excludedUserId, offset, limit);
    }

    /** 启用且未删用户（id + name）：先排除集合与关键字过滤，再按 name、id 排序 LIMIT（评审 5107757280）。 */
    public List<SysUser> listEnabledRecipientsExcludingIds(
            Collection<Long> excludedIds, String keyword, long limit) {
        return mapper.selectEnabledRecipientsExcludingIds(excludedIds, keyword, limit);
    }

    /** 模拟申请人回读（#581）：未删用户的账号/姓名/状态/部门与部门名。 */
    public Optional<SysUser> findSimulationApplicantById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectSimulationApplicantById(userId));
    }

    /** 模拟可选申请人（#581）：启用未删用户，按数据范围与关键字过滤。 */
    public List<SysUser> listEnabledUsersInScope(DataScope scope, String keyword, int limit) {
        return mapper.selectEnabledUsersInScope(scope, keyword, limit);
    }

    /** 模拟审批人展示信息（#581）：按用户名取 id/姓名/部门。 */
    public List<SysUser> listUsersByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return List.of();
        }
        return mapper.selectUsersByUsernames(usernames);
    }
}
