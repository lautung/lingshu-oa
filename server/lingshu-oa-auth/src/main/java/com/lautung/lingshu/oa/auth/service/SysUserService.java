package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.system.SysUserDetailVo;
import com.baomidou.mybatisplus.spring.service.IService;

import java.util.List;
import java.util.Map;

/**
 * <p>
 * 用户表 服务类
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysUserService extends IService<SysUser> {

    //更新状态
    void updateStatus(Long id, Integer status);

    //改密：写入新哈希并递增令牌版本，作废该用户此前签发的全部会话
    void changePassword(Long id, String encodedPassword);

    //头像对象键：只写 head_url 列；返回 false 表示用户行不存在
    boolean updateHeadUrl(Long id, String headUrl);

    //根据用户名进行查询
    SysUser getUserByUserName(String username);

    Map<String, Object> getCurrentUser();

    /** 用户编辑回读（#249）：实体列 + {@code sys_user_post} 的岗位集合；不存在返回 null。 */
    SysUserDetailVo findDetail(Long id);

    /**
     * 建号并挂岗位（同一事务，ADR 0034）：postIds 缺省/空列表表示不挂；
     * 部门存在且启用、任一岗位不存在或已停用都拒绝整个请求，不留下半个用户（#248/#249）。
     */
    void saveUser(SysUser user, List<Long> postIds);

    /**
     * 更新用户并同步岗位（同一事务）：postIds 未传（null）保留既有关联，
     * 空列表清空，非空列表整体替换；显式 deptId 要求存在且启用；非法时拒绝整个请求（#248/#249）。
     * {@code encodedPassword} 非 null 时在同一事务内先改密（递增令牌版本）；部门/岗位校验
     * 先于改密，校验失败不会留下已改的密码与作废的会话（#260 二轮）。
     */
    void updateUser(SysUser user, List<Long> postIds, String encodedPassword);

    /**
     * 临时封禁用户（#346 US 10）：与 {@code sys_user.status} 正交，仅作用于 Sa-Token 封禁态。
     */
    void banUser(Long id, long seconds);

    /** 解除临时封禁（#346 US 10）。 */
    void unbanUser(Long id);

    /**
     * 组织归属镜像（#376，ADR 0071）：把账号的 {@code dept_id} 覆盖为档案值，并把
     * {@code sys_user_post} 整体替换为单值主岗位。档案保存/调岗通过时由 hr 在同一事务调用。
     */
    void syncUserOrganizationFromArchive(Long userId, Long deptId, Long postId);

    /**
     * 离职停用（#376，ADR 0071）：置 {@code status=0}、推进 {@code token_version}，
     * 提交后置 Sa-Token 停用态；不删在线会话、不强退。离职单通过时由 hr 在同事务调用。
     */
    void deactivateUserOnResign(Long userId);
}
