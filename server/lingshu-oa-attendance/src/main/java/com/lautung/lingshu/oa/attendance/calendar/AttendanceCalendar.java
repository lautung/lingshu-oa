package com.lautung.lingshu.oa.attendance.calendar;

import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupMemberRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceHolidayRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceShiftRepository;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroup;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroupMember;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 考勤日历（#293，ADR 0074；#450 四层波，ADR 0086）：按用户与日期区间打开一个日历
 * 视图，工作日优先级与日工时公式的唯一 owner。打开时一次装载成员、考勤组、班次与区间
 * 节假日，视图可反复问日类型、区间工作日数与日工时，不逐日回表。
 *
 * <p>事实与拒绝分离：日历只回答日期事实，不回答「能不能提交请假」，也不抛
 * 「未加入考勤组/无有效班次」的 201。未入组、无班次返回可判定的空形状，拒绝
 * 文案与时机留在消费方——请假定稿按现有 201 命名拒绝，日状态保持
 * {@code hasGroup=false} 的未落状态 VO。
 *
 * <p>工作日公式（ADR 0073）：补班日覆盖休息日与组工作日，休假日覆盖组工作日，
 * 否则按组工作日多选；日工时 = 下班 − 上班 − 午休（无午休不减），非正数兜底
 * 8 小时。请假提交与逐日推导（月度统计经日状态）都从这里取同一份口径。
 */
@Service
public class AttendanceCalendar {

    private final AttendanceGroupMemberRepository memberRepository;

    private final AttendanceGroupRepository groupRepository;

    private final AttendanceShiftRepository shiftRepository;

    private final AttendanceHolidayRepository holidayRepository;

    public AttendanceCalendar(AttendanceGroupMemberRepository memberRepository,
                              AttendanceGroupRepository groupRepository,
                              AttendanceShiftRepository shiftRepository,
                              AttendanceHolidayRepository holidayRepository) {
        this.memberRepository = memberRepository;
        this.groupRepository = groupRepository;
        this.shiftRepository = shiftRepository;
        this.holidayRepository = holidayRepository;
    }

    /**
     * 为 {@code [startDate, endDate]}（含首尾）打开日历视图：成员、考勤组、班次与
     * 区间节假日一次装载，之后视图上的查询都不再回表。区间由调用方保证非空且
     * 首晚于尾不成立（事实与拒绝分离，区间非法的 201 是写路径消费方的事）。
     */
    public AttendanceCalendarView open(Long userId, LocalDate startDate, LocalDate endDate) {
        AttendanceGroupMember member = memberRepository.findByUserId(userId);
        AttendanceGroup group = member == null ? null : groupRepository.getById(member.getGroupId());
        AttendanceShift shift = group == null ? null : shiftRepository.getById(group.getShiftId());
        Map<LocalDate, Integer> holidays = holidaysBetween(startDate, endDate);
        return new AttendanceCalendarView(member, group, shift, holidays, startDate, endDate);
    }

    /**
     * 为多个用户在 {@code [startDate, endDate]}（含首尾）批量打开日历视图：成员、考勤组、
     * 班次与区间节假日均按常数次查询装载，不随用户数线性放大。
     */
    public Map<Long, AttendanceCalendarView> openBatch(Collection<Long> userIds,
                                                       LocalDate startDate,
                                                       LocalDate endDate) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> uniqueUserIds = new LinkedHashSet<>();
        for (Long userId : userIds) {
            if (userId != null) {
                uniqueUserIds.add(userId);
            }
        }
        if (uniqueUserIds.isEmpty()) {
            return Map.of();
        }

        Map<Long, AttendanceGroupMember> membersByUser = new HashMap<>();
        Set<Long> groupIds = new LinkedHashSet<>();
        for (AttendanceGroupMember member : memberRepository.listByUserIds(uniqueUserIds)) {
            if (member != null && member.getUserId() != null) {
                membersByUser.put(member.getUserId(), member);
                if (member.getGroupId() != null) {
                    groupIds.add(member.getGroupId());
                }
            }
        }

        Map<Long, AttendanceGroup> groupsById = new HashMap<>();
        Set<Long> shiftIds = new LinkedHashSet<>();
        if (!groupIds.isEmpty()) {
            for (AttendanceGroup group : groupRepository.listByIds(groupIds)) {
                if (group != null && group.getId() != null) {
                    groupsById.put(group.getId(), group);
                    if (group.getShiftId() != null) {
                        shiftIds.add(group.getShiftId());
                    }
                }
            }
        }

        Map<Long, AttendanceShift> shiftsById = new HashMap<>();
        if (!shiftIds.isEmpty()) {
            for (AttendanceShift shift : shiftRepository.listByIds(shiftIds)) {
                if (shift != null && shift.getId() != null) {
                    shiftsById.put(shift.getId(), shift);
                }
            }
        }

        Map<LocalDate, Integer> holidays = holidaysBetween(startDate, endDate);
        Map<Long, AttendanceCalendarView> views = new LinkedHashMap<>();
        for (Long userId : uniqueUserIds) {
            AttendanceGroupMember member = membersByUser.get(userId);
            AttendanceGroup group = member == null ? null : groupsById.get(member.getGroupId());
            AttendanceShift shift = group == null ? null : shiftsById.get(group.getShiftId());
            views.put(userId, new AttendanceCalendarView(
                    member, group, shift, holidays, startDate, endDate));
        }
        return views;
    }

    private Map<LocalDate, Integer> holidaysBetween(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, Integer> holidays = new HashMap<>();
        List<AttendanceHoliday> rows = holidayRepository.listBetween(startDate, endDate);
        for (AttendanceHoliday row : rows) {
            holidays.put(row.getHolidayDate(), row.getDayType());
        }
        return holidays;
    }
}
