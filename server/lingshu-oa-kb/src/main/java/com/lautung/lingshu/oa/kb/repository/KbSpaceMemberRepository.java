package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbSpaceMemberMapper;
import com.lautung.lingshu.oa.model.kb.KbSpaceMember;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 知识空间协作者持久化入口（#454，ADR 0086）：按空间查询、目标查重、管理员计数与按空间删除
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class KbSpaceMemberRepository extends CrudRepository<KbSpaceMemberMapper, KbSpaceMember> {

    /** 某空间的全部协作者行（权限解析用）。 */
    public List<KbSpaceMember> listBySpaceId(Long spaceId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbSpaceMember>()
                .eq(KbSpaceMember::getSpaceId, spaceId));
    }

    /**
     * 批量查询一批空间的全部协作者行（可见空间列表一次取回，避免逐空间查询；#507）。
     * 空集合直接返回空表，不查库。
     */
    public List<KbSpaceMember> listBySpaceIds(Collection<Long> spaceIds) {
        if (spaceIds == null || spaceIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<KbSpaceMember>()
                .in(KbSpaceMember::getSpaceId, spaceIds));
    }

    /** 某空间的全部协作者行，按 id 升序（列表展示用）。 */
    public List<KbSpaceMember> listBySpaceIdOrderById(Long spaceId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbSpaceMember>()
                .eq(KbSpaceMember::getSpaceId, spaceId)
                .orderByAsc(KbSpaceMember::getId));
    }

    /** 按空间与目标查找已有协作者行（upsert 去重）。 */
    public Optional<KbSpaceMember> findBySpaceAndTarget(Long spaceId, String targetType,
                                                        Long targetId) {
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<KbSpaceMember>()
                .eq(KbSpaceMember::getSpaceId, spaceId)
                .eq(KbSpaceMember::getTargetType, targetType)
                .eq(KbSpaceMember::getTargetId, targetId)));
    }

    /** 删除某空间的全部协作者行（删空间时同事务调用）。 */
    public int deleteBySpaceId(Long spaceId) {
        return baseMapper.delete(new LambdaQueryWrapper<KbSpaceMember>()
                .eq(KbSpaceMember::getSpaceId, spaceId));
    }

    /** 统计某空间内指定角色、排除指定成员行后的剩余成员数（最后一名管理员守卫）。 */
    public long countBySpaceAndRoleExcluding(Long spaceId, String role, Long excludeMemberId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<KbSpaceMember>()
                .eq(KbSpaceMember::getSpaceId, spaceId)
                .eq(KbSpaceMember::getRole, role)
                .ne(KbSpaceMember::getId, excludeMemberId));
        return count == null ? 0L : count;
    }
}
