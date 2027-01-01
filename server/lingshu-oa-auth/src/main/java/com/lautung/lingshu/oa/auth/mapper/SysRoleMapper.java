package com.lautung.lingshu.oa.auth.mapper;

import com.lautung.lingshu.oa.model.system.SysRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SysRoleMapper extends BaseMapper<SysRole> {

    /** 用户角色整体替换的第二步锁定读：按 id 升序锁受影响角色（请求角色 ∪ 用户当前活跃角色）。 */
    List<Long> lockAffectedRoleIdsForUserReplacement(@Param("userId") Long userId,
                                                    @Param("requestedRoleIds") Collection<Long> requestedRoleIds);

    /** 删除角色时按 id 升序锁 sys_role 行（在用户锁之后）。 */
    List<Long> lockByIds(@Param("roleIds") Collection<Long> roleIds);
}
