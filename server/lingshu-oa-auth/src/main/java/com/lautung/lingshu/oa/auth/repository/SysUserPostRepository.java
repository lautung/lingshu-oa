package com.lautung.lingshu.oa.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.auth.mapper.SysUserPostMapper;
import com.lautung.lingshu.oa.model.system.SysUserPost;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 用户岗位关联持久化入口（#455，ADR 0086）：按用户读/删与在岗计数收在这里，
 * service 不再构造 Wrapper。{@code countLiveUsersByPostId} 的注解 SQL 保持原样。
 */
@Repository
public class SysUserPostRepository extends CrudRepository<SysUserPostMapper, SysUserPost> {

    /** 某用户的岗位关联，按关联行 id 升序。 */
    public List<SysUserPost> findByUserIdOrderedById(Long userId) {
        return list(new LambdaQueryWrapper<SysUserPost>()
                .eq(SysUserPost::getUserId, userId)
                .orderByAsc(SysUserPost::getId));
    }

    /** 一批用户的岗位关联，按关联行 id 升序（导出批量投影）。 */
    public List<SysUserPost> findByUserIdsOrderedById(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return list(new LambdaQueryWrapper<SysUserPost>()
                .in(SysUserPost::getUserId, userIds)
                .orderByAsc(SysUserPost::getId));
    }

    /** 清空用户的岗位关联（逻辑删除）。 */
    public boolean deleteByUserId(Long userId) {
        return baseMapper.delete(new LambdaQueryWrapper<SysUserPost>()
                .eq(SysUserPost::getUserId, userId)) > 0;
    }

    /** 统计挂在岗位上的未删除用户数（注解 SQL：两表都显式存活过滤）。 */
    public long countLiveUsersByPostId(Long postId) {
        return baseMapper.countLiveUsersByPostId(postId);
    }
}
