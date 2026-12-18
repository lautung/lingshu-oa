package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysRoleDeptMapper;
import com.lautung.lingshu.oa.model.system.SysRoleDept;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 角色自定部门持久化入口（#455，ADR 0086）：按角色读/删收在这里，service 不再构造 Wrapper。
 */
@Repository
public class SysRoleDeptRepository extends CrudRepository<SysRoleDeptMapper, SysRoleDept> {

    /** 多个角色的自定部门行（数据范围档位 2 并集）。 */
    public List<SysRoleDept> findByRoleIds(Collection<Long> roleIds) {
        return list(new LambdaQueryWrapper<SysRoleDept>().in(SysRoleDept::getRoleId, roleIds));
    }

    /** 单个角色的自定部门行，按 id 升序（编辑回读）。 */
    public List<SysRoleDept> findByRoleIdOrderedById(Long roleId) {
        return list(new LambdaQueryWrapper<SysRoleDept>()
                .eq(SysRoleDept::getRoleId, roleId)
                .orderByAsc(SysRoleDept::getId));
    }

    /** 清空角色的自定部门行（逻辑删除）。 */
    public boolean deleteByRoleId(Long roleId) {
        return baseMapper.delete(new LambdaQueryWrapper<SysRoleDept>()
                .eq(SysRoleDept::getRoleId, roleId)) > 0;
    }
}
