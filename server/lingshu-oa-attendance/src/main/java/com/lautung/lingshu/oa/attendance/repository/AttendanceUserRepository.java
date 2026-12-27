package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceUserMapper;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.attendance.AttendanceRepairUserVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 考勤域用户只读入口（#450，ADR 0086）：跨表小读（显式存活过滤）收在这里；
 * 申请人快照与按 id 批查走 {@link CrudRepository} 继承的 {@code getById}/{@code listByIds}。
 */
@Repository
public class AttendanceUserRepository extends CrudRepository<AttendanceUserMapper, SysUser> {

    /**
     * 锁住申请人用户行（#491）：提交事务内首条 DB 语句必须是本方法（或紧跟单据行锁），
     * 本方法内部不前置普通读，保证 InnoDB REPEATABLE READ 下能看见对手已提交单据。
     */
    public Optional<SysUser> lockByIdForUpdate(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 可见成员候选（启用且未删，姓名/用户名包含匹配，五档数据范围，按用户名、id 升序）。 */
    public List<AttendanceRepairUserVo> selectScopedUsers(String name, Long userId, DataScope scope) {
        return baseMapper.selectScopedUsers(name, userId, scope);
    }

    /** 成员是否处于五档数据范围内（含停用未删账号，用于分离范围外与停用语义）。 */
    public boolean isUserInScope(Long userId, DataScope scope) {
        return userId != null && baseMapper.countScopedUserById(userId, scope) > 0;
    }

    /** 批量判定成员是否处于五档数据范围内（含停用未删账号），返回命中的用户 id。 */
    public Set<Long> listScopedUserIds(Collection<Long> userIds, DataScope scope) {
        if (userIds == null || userIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(baseMapper.selectScopedUserIds(userIds, scope));
    }

    /** 启用且未删的用户，按用户名、id 升序；考勤组成员候选。 */
    public List<SysUser> listEnabledOrderedByUsername() {
        return baseMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getStatus, 1)
                .orderByAsc(SysUser::getUsername)
                .orderByAsc(SysUser::getId));
    }
}
