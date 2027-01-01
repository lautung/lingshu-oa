package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysRoleMapper;
import com.lautung.lingshu.oa.model.system.SysRole;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/**
 * 角色持久化入口（#455，ADR 0086）：角色名筛选分页与按 id 批量读收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class SysRoleRepository extends CrudRepository<SysRoleMapper, SysRole> {

    /** 角色管理分页：角色名模糊筛选（空串/空白视为不筛选的旧语义见 {@link StringUtils#hasLength}）。 */
    public IPage<SysRole> pageByRoleName(Page<SysRole> page, String roleName) {
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasLength(roleName)) {
            wrapper.apply("LOWER(role_name) LIKE LOWER(CONCAT('%', {0}, '%'))", roleName);
        }
        return baseMapper.selectPage(page, wrapper);
    }

    /** 按 id 批量取未删除角色。 */
    public List<SysRole> findByIds(Collection<? extends Serializable> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return list(new LambdaQueryWrapper<SysRole>().in(SysRole::getId, ids));
    }

    /**
     * 角色行锁读（{@code FOR UPDATE}）：并发整体替换角色菜单/成员时按角色串行化。
     * 调用方须保证它是事务内第一条 DB 查询（CODING_STANDARDS「获锁前无非锁读」；
     * PostgreSQL READ COMMITTED 下后续查询按提交后的最新行重算）。
     */
    public SysRole findByIdForUpdate(Long id) {
        if (id == null) {
            return null;
        }
        return baseMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getId, id)
                .last("FOR UPDATE"));
    }

    /**
     * 用户角色整体替换的第二步锁定读：按 id 升序锁受影响角色（请求角色 ∪ 用户当前活跃角色）。
     * 全局锁序为先 sys_user 再 sys_role（#639 review）。
     */
    public List<Long> lockAffectedRoleIdsForUserReplacement(Long userId, Collection<Long> requestedRoleIds) {
        if (userId == null) {
            return List.of();
        }
        return baseMapper.lockAffectedRoleIdsForUserReplacement(userId,
                requestedRoleIds == null ? List.of() : requestedRoleIds);
    }

    /** 删除角色时按 id 升序锁 sys_role 行（在用户锁之后）。 */
    public List<Long> lockByIdsForUpdate(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.lockByIds(roleIds);
    }
}
