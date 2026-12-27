package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceGroupMemberMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroupMember;
import com.lautung.lingshu.oa.vo.attendance.AttendanceMemberVo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 考勤组成员关系持久化入口（#450，ADR 0086）：纯关系表硬删；成员行 join 用户名与姓名
 * 的查询、按用户查所属组、按组清理与冲突计数收在这里。
 */
@Repository
public class AttendanceGroupMemberRepository
        extends CrudRepository<AttendanceGroupMemberMapper, AttendanceGroupMember> {

    /** 考勤组成员行 join 用户名与姓名，按用户名、id 升序。 */
    public List<AttendanceMemberVo> listMemberRows(Long groupId) {
        return baseMapper.selectMemberRows(groupId);
    }

    /** 指定用户的成员关系行（一人最多一组，唯一索引兜底）；不存在返回 {@code null}。 */
    public AttendanceGroupMember findByUserId(Long userId) {
        return baseMapper.selectOne(new LambdaQueryWrapper<AttendanceGroupMember>()
                .eq(AttendanceGroupMember::getUserId, userId));
    }

    /** 批量查询指定用户的成员关系行。 */
    public List<AttendanceGroupMember> listByUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceGroupMember>()
                .in(AttendanceGroupMember::getUserId, userIds));
    }

    /** 清除某一考勤组的全部成员关系行（硬删）。 */
    public void deleteByGroupId(Long groupId) {
        baseMapper.delete(new LambdaQueryWrapper<AttendanceGroupMember>()
                .eq(AttendanceGroupMember::getGroupId, groupId));
    }

    /** 批量写入成员关系行（#492）：一次 BATCH 准备，公共字段仍由 handler 填充。 */
    public void saveAll(Collection<AttendanceGroupMember> members) {
        if (members == null || members.isEmpty()) {
            return;
        }
        saveBatch(members, members.size());
    }

    /** 这批用户中已加入其他组（排除自身组）的关系行数。 */
    public long countByUserIdsExcludingGroup(Collection<Long> userIds, Long excludeGroupId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AttendanceGroupMember>()
                .in(AttendanceGroupMember::getUserId, userIds)
                .ne(excludeGroupId != null, AttendanceGroupMember::getGroupId, excludeGroupId));
        return count == null ? 0L : count;
    }
}
