package com.lautung.lingshu.oa.process.mapper;

import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * process 域只读跨表 Mapper（ADR 0086/0050）：承载审批人解析、规则目标校验、发起人回读与
 * 抄送用户校验的 {@code sys_*}/{@code oa_process} 小读；不继承 {@code BaseMapper}，每条 XML
 * 查询显式带存活过滤（{@code is_deleted = 0}）；启用/停用按原 SQL 语义逐条保留。
 */
@Mapper
public interface ProcessOrgReadMapper {

    /** 按用户名取未删用户（不筛启用状态）的 id/dept_id；无匹配返回 null（部门负责人解析）。 */
    SysUser selectAliveUserByUsername(@Param("username") String username);

    /** 按用户 id 取未删用户（不筛启用状态）的 id/dept_id；无匹配返回 null（条件字段快照）。 */
    SysUser selectAliveUserById(@Param("userId") Long userId);

    /** 按部门 id 取启用未删部门的 id/leader_user_id；无匹配返回 null。 */
    SysDept selectEnabledDeptById(@Param("deptId") Long deptId);

    /** 按用户 id 取未删用户（不筛启用状态）的用户名；无匹配返回 null（发起人回读）。 */
    String selectActiveUsernameById(@Param("userId") Long userId);

    /** 按用户 id 取启用未删用户的用户名；无匹配返回 null（部门负责人解析）。 */
    String selectEnabledUsernameById(@Param("userId") Long userId);

    /** 角色启用成员用户名（成员行与用户行都未删且用户启用，按用户名排序）。 */
    List<String> selectRoleMemberUsernames(@Param("roleId") Long roleId);

    /** 岗位启用成员用户名（成员行与用户行都未删且用户启用，按用户名排序）。 */
    List<String> selectPostMemberUsernames(@Param("postId") Long postId);

    /** 存活角色数（sys_role 无停用档，只认 is_deleted = 0）。 */
    int countAliveRole(@Param("roleId") Long roleId);

    /** 启用岗位数（status = 1 且未删）。 */
    int countEnabledPost(@Param("postId") Long postId);

    /** 规则目标选项：存活角色（id + role_name，按 id 升序）。 */
    List<SysRole> selectAliveRoles();

    /** 规则目标选项：启用岗位（id + name，按 id 升序）。 */
    List<SysPost> selectEnabledPosts();

    /** 规则目标选项（#575）：启用未删用户（id + name，按 name、id 排序）。 */
    List<SysUser> selectEnabledUsers();

    /** 版本差异名称回显（review #587）：按引用 id 批量取启用未删用户（id + name）。 */
    List<SysUser> selectEnabledUsersByIds(@Param("userIds") Collection<Long> userIds);

    /** 版本差异名称回显（review #587）：按引用 id 批量取存活角色（id + role_name）。 */
    List<SysRole> selectAliveRolesByIds(@Param("roleIds") Collection<Long> roleIds);

    /** 版本差异名称回显（review #587）：按引用 id 批量取启用岗位（id + name）。 */
    List<SysPost> selectEnabledPostsByIds(@Param("postIds") Collection<Long> postIds);

    /** 审批行发起人 user_id（存活审批行）；无行或 user_id 为空返回 null。 */
    Long selectProcessUserId(@Param("processId") Long processId);

    /** 审批行发起时冻结的条件字段快照（存活审批行）；无行或为空返回 null（#595 组织负责人来源解析）。 */
    String selectConditionSnapshotByProcessId(@Param("processId") Long processId);

    /** 给定用户 id 中启用且未删的 id。 */
    List<Long> selectActiveUserIds(@Param("userIds") Collection<Long> userIds);

    /** 启用且未删用户（id + name），排除指定 id，按 name、id 排序；原生 LIMIT/OFFSET 分页（#469）。 */
    List<SysUser> selectEnabledRecipientsExcluding(@Param("excludedUserId") Long excludedUserId,
                                                   @Param("offset") long offset,
                                                   @Param("limit") long limit);

    /**
     * 启用且未删用户（id + name）：先按排除集合与关键字（姓名/用户名不区分大小写子串）过滤，
     * 再按 name、id 排序 LIMIT（评审 5107757280）。
     */
    List<SysUser> selectEnabledRecipientsExcludingIds(@Param("excludedIds") Collection<Long> excludedIds,
                                                      @Param("keyword") String keyword,
                                                      @Param("limit") long limit);

    /** 模拟申请人回读（#581）：未删用户 id/username/name/status/dept_id + 部门名；无匹配返回 null。 */
    SysUser selectSimulationApplicantById(@Param("userId") Long userId);

    /** 模拟可选申请人（#581）：启用未删用户 + 部门名，按数据范围与关键字过滤；原生 LIMIT。 */
    List<SysUser> selectEnabledUsersInScope(@Param("scope") DataScope scope,
                                            @Param("keyword") String keyword,
                                            @Param("limit") int limit);

    /** 模拟审批人展示信息（#581）：按用户名取未删用户 id/username/name/dept_id。 */
    List<SysUser> selectUsersByUsernames(@Param("usernames") Collection<String> usernames);
}
