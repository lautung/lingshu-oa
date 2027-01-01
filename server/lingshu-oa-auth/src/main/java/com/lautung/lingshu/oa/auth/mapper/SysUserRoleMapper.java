package com.lautung.lingshu.oa.auth.mapper;

import com.lautung.lingshu.oa.model.system.SysUserRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

/**
 * <p>
 * 用户角色 Mapper 接口
 * </p>
 *
 * @since 2023-02-02
 */
public interface SysUserRoleMapper extends BaseMapper<SysUserRole> {

    /** 物理清空用户的角色关联行（关系表唯一约束，不能留下已删行占用 (user_id, role_id)）。 */
    int deletePhysicallyByUserId(@Param("userId") Long userId);

    /** 物理清空角色的成员关联行（同上）。 */
    int deletePhysicallyByRoleId(@Param("roleId") Long roleId);
}
