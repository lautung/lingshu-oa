package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysDeptMapper;
import com.lautung.lingshu.oa.model.system.SysDept;
import org.springframework.stereotype.Repository;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/**
 * 部门持久化入口（#455，ADR 0086）：树排序、子树查询、移动重算与删除保护的判存收在这里，
 * service 不再构造 Wrapper。手写 {@code selectSubtreeIds} 的存活过滤保持原样。
 */
@Repository
public class SysDeptRepository extends CrudRepository<SysDeptMapper, SysDept> {

    /** 维护面全量部门：按 sortValue、id 升序。 */
    public List<SysDept> findAllOrdered() {
        return list(new LambdaQueryWrapper<SysDept>()
                .orderByAsc(SysDept::getSortValue)
                .orderByAsc(SysDept::getId));
    }

    /** 选中部门及全部下级（ancestors 包裹逗号前缀，含自身）。 */
    public List<Long> selectSubtreeIds(Long deptId) {
        return baseMapper.selectSubtreeIds(deptId);
    }

    /** 显式写 leader_user_id（允许 null，绕过实体更新 NOT_NULL 策略）。 */
    public int updateLeaderUserId(Long deptId, Long leaderUserId) {
        LambdaUpdateWrapper<SysDept> update = new LambdaUpdateWrapper<>();
        update.eq(SysDept::getId, deptId)
                .set(SysDept::getLeaderUserId, leaderUserId);
        return baseMapper.update(null, update);
    }

    /** 直接下级部门数。 */
    public long countChildren(Long parentId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<SysDept>()
                .eq(SysDept::getParentId, parentId));
        return count == null ? 0L : count;
    }

    /** 移动子树：ancestors 以 oldPath 开头的后代（排除自身）。 */
    public List<SysDept> findDescendants(String oldPath, Long excludeId) {
        return list(new LambdaQueryWrapper<SysDept>()
                .likeRight(SysDept::getAncestors, oldPath)
                .ne(SysDept::getId, excludeId));
    }

    /** 角色自定部门选项：启用部门按 parentId、sortValue、id 升序。 */
    public List<SysDept> findEnabledForOptions() {
        return list(new LambdaQueryWrapper<SysDept>()
                .eq(SysDept::getStatus, 1)
                .orderByAsc(SysDept::getParentId)
                .orderByAsc(SysDept::getSortValue)
                .orderByAsc(SysDept::getId));
    }

    /** 按 id 批量取未删除部门。 */
    public List<SysDept> findByIds(Collection<? extends Serializable> ids) {
        return list(new LambdaQueryWrapper<SysDept>().in(SysDept::getId, ids));
    }

    /**
     * 部门行锁读（{@code FOR UPDATE}）：并发移动同一部门时按部门串行化，避免读到旧路径后
     * 覆盖另一笔已提交的子树重算（PostgreSQL READ COMMITTED 每条语句新快照）。
     * 调用方须保证它是事务内第一条 DB 查询。
     */
    public SysDept findByIdForUpdate(Long id) {
        if (id == null) {
            return null;
        }
        return baseMapper.selectOne(new LambdaQueryWrapper<SysDept>()
                .eq(SysDept::getId, id)
                .last("FOR UPDATE"));
    }
}
