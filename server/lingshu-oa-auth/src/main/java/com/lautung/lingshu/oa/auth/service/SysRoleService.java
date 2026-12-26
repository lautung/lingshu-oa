package com.lautung.lingshu.oa.auth.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.vo.system.AssginRoleVo;
import com.lautung.lingshu.oa.vo.system.SysDeptOptionVo;
import com.lautung.lingshu.oa.vo.system.SysRoleDetailVo;
import com.lautung.lingshu.oa.vo.system.SysRoleUserVo;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface SysRoleService {

    //1 查询所有角色 和 当前用户所属角色
    Map<String, Object> findRoleDataByUserId(Long userId);

    /** 受数据范围约束的分配角色目标查询（#480）：目标用户不存在或不在数据范围内时 201 拒绝。 */
    Map<String, Object> findRoleDataByUserId(Long userId, DataScope scope);

    //2 为用户分配角色
    void doAssign(AssginRoleVo assginRoleVo);

    /** 受数据范围约束的为用户分配角色（#480）：目标用户不存在或不在数据范围内时 201 拒绝，不改关系行。 */
    void doAssign(AssginRoleVo assginRoleVo, DataScope scope);

    //3 用户被授予的角色 key（/info 展示用，不参与判定）
    List<String> findRoleCodesByUserId(Long userId);

    /**
     * 新建角色并同步自定部门（同一事务）。dataScope=2 时 deptIds 不能为空；
     * dataScope 由 {@code toEntity()} 落成默认 5。
     */
    void saveRole(SysRole role, List<Long> deptIds);

    /**
     * 更新角色并同步自定部门（同一事务）。字段为空不覆盖（ADR 0034）：
     * 最终范围为 2 且 deptIds 非空时替换部门行；范围为非 2 时清空部门行。
     */
    void updateRole(SysRole role, List<Long> deptIds);

    /** 角色编辑回读：实体字段 + 自定部门id列表。 */
    SysRoleDetailVo findDetail(Long id);

    /** 角色数据范围的自定部门选项：启用且未删除，按 parent/sort/id 排序。 */
    List<SysDeptOptionVo> findDeptOptions();

    /**
     * 角色侧成员分页（#256）。{@code assigned} 为 true 只看成员、false 只看非成员、null 不过滤；
     * 角色是全局配置，不套数据范围。关键字匹配用户名/姓名/手机号。
     */
    IPage<SysRoleUserVo> findRoleUsers(Long roleId, String keyword, Boolean assigned, Long page, Long limit);

    /**
     * 角色侧整体替换成员集合（#256）：与用户侧「分配角色」共用 {@code sys_user_role} 写路径，
     * 空列表清空；非法用户先校验后删除，受影响用户（移出与加入）的权限缓存都在提交后失效。
     */
    void assignUsers(Long roleId, List<Long> userIds);

    /** 按 id 读角色（权限缓存契约与内部回读的显式方法，#455 收口）。 */
    SysRole getById(Serializable id);

    /** 全量未删除角色（管理页下拉与分配页）。 */
    List<SysRole> list();

    /** 更新角色并失效角色成员权限缓存（契约测试直接调用，#455 显式声明）。 */
    boolean updateById(SysRole role);

    /** 删除角色并回收授予关系、失效成员权限缓存。 */
    boolean removeById(Serializable roleId);

    /** 按实体删除角色：非 null 委托 id 重载，保持原重写语义。 */
    boolean removeById(SysRole role);

    /**
     * 批量删除角色：空列表（含全 null）抛 201「删除列表不能为空」；成功时逐个回收关系并失效成员缓存。
     */
    boolean removeByIds(Collection<?> roleIds);

    /** 角色管理分页：角色名模糊筛选（空值不过滤），返回 MyBatis-Plus 分页形状。 */
    IPage<SysRole> findRolePage(Page<SysRole> page, String roleName);
}
