package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendancePunchMapper;
import com.lautung.lingshu.oa.model.attendance.AttendancePunch;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveSpanVo;
import com.lautung.lingshu.oa.vo.attendance.AttendancePunchQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendancePunchVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 打卡事件流水持久化入口（#450，ADR 0086）：后台记录分页、区间流水与推导用请假区间
 * 收在这里；分页/范围 SQL 原样透传 Mapper XML。
 */
@Repository
public class AttendancePunchRepository extends CrudRepository<AttendancePunchMapper, AttendancePunch> {

    /** 后台打卡记录分页（五档数据范围，打卡时间倒序、id 决胜）。 */
    public IPage<AttendancePunchVo> pagePunch(Page<AttendancePunchVo> page,
                                              AttendancePunchQueryVo query,
                                              DataScope scope) {
        return baseMapper.selectPunchPage(page, query, scope);
    }

    /** 推导用请假区间（审批通过，按 id 升序）。 */
    public List<AttendanceLeaveSpanVo> listApprovedLeaves(Long userId,
                                                          LocalDate beginDate,
                                                          LocalDate endDate) {
        return baseMapper.selectApprovedLeaves(userId, beginDate, endDate);
    }

    /** 批量查询推导用请假区间（审批通过，按 id 升序）。 */
    public List<AttendanceLeaveSpanVo> listApprovedLeavesByUserIds(Collection<Long> userIds,
                                                                   LocalDate beginDate,
                                                                   LocalDate endDate) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectApprovedLeavesByUserIds(userIds, beginDate, endDate);
    }

    /** 本人日期区间内的全部打卡流水（按日期、打卡时刻、id 升序）。 */
    public List<AttendancePunch> listBetween(Long userId, LocalDate beginDate, LocalDate endDate) {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendancePunch>()
                .eq(AttendancePunch::getUserId, userId)
                .ge(AttendancePunch::getPunchDate, beginDate)
                .le(AttendancePunch::getPunchDate, endDate)
                .orderByAsc(AttendancePunch::getPunchDate)
                .orderByAsc(AttendancePunch::getPunchTime)
                .orderByAsc(AttendancePunch::getId));
    }

    /** 批量查询指定用户集合在日期区间内的全部打卡流水（按日期、打卡时刻、id 升序）。 */
    public List<AttendancePunch> listBetweenByUserIds(Collection<Long> userIds,
                                                      LocalDate beginDate,
                                                      LocalDate endDate) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<AttendancePunch>()
                .in(AttendancePunch::getUserId, userIds)
                .ge(AttendancePunch::getPunchDate, beginDate)
                .le(AttendancePunch::getPunchDate, endDate)
                .orderByAsc(AttendancePunch::getPunchDate)
                .orderByAsc(AttendancePunch::getPunchTime)
                .orderByAsc(AttendancePunch::getId));
    }
}
