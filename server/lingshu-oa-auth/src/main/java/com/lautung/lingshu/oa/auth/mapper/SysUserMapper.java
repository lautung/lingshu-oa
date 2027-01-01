package com.lautung.lingshu.oa.auth.mapper;

import com.lautung.lingshu.oa.model.system.SysUser;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 用户表 Mapper 接口
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysUserMapper extends BaseMapper<SysUser> {

    /**
     * Writes the new password and retires the old tokens in one statement: the increment reads
     * the row's current version, so concurrent password changes cannot lose or repeat a bump.
     */
    @Update("UPDATE sys_user SET password = #{password}, token_version = token_version + 1, "
            + "update_time = CURRENT_TIMESTAMP WHERE id = #{id} AND is_deleted = 0")
    int changePassword(@Param("id") Long id, @Param("password") String password);

    /**
     * 只推进令牌版本（#376，ADR 0071）：离职停用要作废旧凭证，但这既不是改密也不该伪造密码。
     * 单条 UPDATE 读当前版本递增，并发递增不丢失；行不存在返回 0。
     */
    @Update("UPDATE sys_user SET token_version = token_version + 1, "
            + "update_time = CURRENT_TIMESTAMP WHERE id = #{id} AND is_deleted = 0")
    int bumpTokenVersion(@Param("id") Long id);

    /**
     * 角色成员整体替换的首条锁定读：按 id 升序锁受影响用户（请求加入者 ∪ 角色当前活跃成员），
     * 保证后续按同一锁序再锁 sys_role 并写 sys_user_role 时无反向锁环（#639 review）。
     */
    List<Long> lockAffectedUserIdsForRoleReplacement(@Param("roleId") Long roleId,
                                                    @Param("requestedUserIds") Collection<Long> requestedUserIds);

    /** 删除角色的首条锁定读：按 id 升序锁该角色当前活跃成员用户行。 */
    List<Long> lockMemberUserIdsForRoles(@Param("roleIds") Collection<Long> roleIds);
}
