package com.lautung.lingshu.oa.attendance.calendar;

import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupMemberRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceHolidayRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceShiftRepository;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayType;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroup;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroupMember;
import com.lautung.lingshu.oa.model.attendance.AttendanceHoliday;
import com.lautung.lingshu.oa.model.attendance.AttendanceShift;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 考勤日历 module 单测（#293，ADR 0074）：工作日优先级（休假日覆盖 &gt; 补班日覆盖 &gt;
 * 组工作日）、组工作日多选解析、未入组/无班次的可判定空形状、跨月区间装载与日工时
 * 公式（下班 − 上班 − 午休，非正数兜底 8 小时）在这里唯一断言。Repository 用
 * Mockito mock，不起 Spring 上下文。
 */
class AttendanceCalendarTest {

    private static final long USER_ID = 29301L;
    private static final long GROUP_ID = 293L;
    private static final long SHIFT_ID = 2930L;

    /** 2026-03-02 周一 至 2026-03-08 周日，与考勤合同测试同一固定周。 */
    private static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);
    private static final LocalDate TUESDAY = LocalDate.of(2026, 3, 3);
    private static final LocalDate WEDNESDAY = LocalDate.of(2026, 3, 4);
    private static final LocalDate THURSDAY = LocalDate.of(2026, 3, 5);
    private static final LocalDate FRIDAY = LocalDate.of(2026, 3, 6);
    private static final LocalDate SATURDAY = LocalDate.of(2026, 3, 7);
    private static final LocalDate SUNDAY = LocalDate.of(2026, 3, 8);

    private final AttendanceGroupMemberRepository memberRepository =
            mock(AttendanceGroupMemberRepository.class);
    private final AttendanceGroupRepository groupRepository =
            mock(AttendanceGroupRepository.class);
    private final AttendanceShiftRepository shiftRepository =
            mock(AttendanceShiftRepository.class);
    private final AttendanceHolidayRepository holidayRepository =
            mock(AttendanceHolidayRepository.class);

    private final AttendanceCalendar calendar =
            new AttendanceCalendar(memberRepository, groupRepository, shiftRepository, holidayRepository);

    @BeforeEach
    void stubMemberGroupShift() {
        when(memberRepository.findByUserId(USER_ID)).thenReturn(memberOf());
        when(groupRepository.getById(GROUP_ID)).thenReturn(groupOf("1,2,3,4,5"));
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(standardShift());
    }

    private static AttendanceGroupMember memberOf() {
        AttendanceGroupMember member = new AttendanceGroupMember();
        member.setUserId(USER_ID);
        member.setGroupId(GROUP_ID);
        return member;
    }

    private static AttendanceGroup groupOf(String workdays) {
        AttendanceGroup group = new AttendanceGroup();
        group.setId(GROUP_ID);
        group.setShiftId(SHIFT_ID);
        group.setWorkdays(workdays);
        return group;
    }

    private static AttendanceShift standardShift() {
        AttendanceShift shift = new AttendanceShift();
        shift.setId(SHIFT_ID);
        shift.setStartTime(LocalTime.of(9, 0));
        shift.setEndTime(LocalTime.of(18, 0));
        shift.setLunchStart(LocalTime.of(12, 0));
        shift.setLunchEnd(LocalTime.of(13, 0));
        return shift;
    }

    private static AttendanceHoliday holiday(LocalDate date, int dayType) {
        AttendanceHoliday row = new AttendanceHoliday();
        row.setHolidayDate(date);
        row.setDayType(dayType);
        return row;
    }

    private void stubHolidays(AttendanceHoliday... rows) {
        when(holidayRepository.listBetween(any(), any())).thenReturn(List.of(rows));
    }

    @Test
    void holidayOverridesGroupWorkday() {
        stubHolidays(holiday(WEDNESDAY, AttendanceHoliday.DAY_TYPE_HOLIDAY));
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        // 组工作日（周三）被休假日覆盖。
        assertEquals(AttendanceDayType.HOLIDAY, view.dayType(WEDNESDAY));
        assertFalse(view.isWorkday(WEDNESDAY));
        assertEquals(4, view.workdayCount());
        // 其余组工作日照常。
        assertEquals(AttendanceDayType.WORKDAY, view.dayType(MONDAY));
        assertTrue(view.isWorkday(MONDAY));
    }

    @Test
    void makeupOverridesWeekendRest() {
        stubHolidays(holiday(SATURDAY, AttendanceHoliday.DAY_TYPE_WORKDAY));
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        // 休息日（周六）被补班日覆盖。
        assertEquals(AttendanceDayType.MAKEUP, view.dayType(SATURDAY));
        assertTrue(view.isWorkday(SATURDAY));
        assertEquals(6, view.workdayCount());
        // 周日没有补班配置，仍是休息日。
        assertEquals(AttendanceDayType.REST, view.dayType(SUNDAY));
    }

    @Test
    void groupWorkdaysParsingFollowsMultiSelectFormula() {
        // 带空格与脏值的多选串：脏值当作不包含，不让一条坏配置拦住解析。
        when(groupRepository.getById(GROUP_ID)).thenReturn(groupOf("1, 2 ,x,3"));
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        assertEquals(AttendanceDayType.WORKDAY, view.dayType(MONDAY));
        assertEquals(AttendanceDayType.WORKDAY, view.dayType(TUESDAY));
        assertEquals(AttendanceDayType.WORKDAY, view.dayType(WEDNESDAY));
        assertEquals(AttendanceDayType.REST, view.dayType(THURSDAY));
        assertEquals(3, view.workdayCount());

        // workdays 缺失时全部按休息日，不臆造工作日。
        when(groupRepository.getById(GROUP_ID)).thenReturn(groupOf(null));
        AttendanceCalendarView blankView = calendar.open(USER_ID, MONDAY, FRIDAY);
        assertEquals(AttendanceDayType.REST, blankView.dayType(MONDAY));
        assertEquals(0, blankView.workdayCount());
    }

    @Test
    void notInGroupAnswersUndecidableEmptyShape() {
        when(memberRepository.findByUserId(USER_ID)).thenReturn(null);
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        assertFalse(view.hasMember());
        assertFalse(view.hasGroup());
        assertNull(view.group());
        assertNull(view.shift());
        assertEquals(AttendanceDayType.NONE, view.dayType(MONDAY));
        assertFalse(view.isWorkday(MONDAY));
        assertEquals(0, view.workdayCount());
        assertEquals(0, BigDecimal.ZERO.compareTo(view.dailyHours()));
    }

    @Test
    void danglingGroupKeepsMemberAnswerableButDayUndecidable() {
        // 成员行在、组行没了：hasMember 与 hasGroup 分开回答，请假定稿靠它区分两种 201。
        when(groupRepository.getById(GROUP_ID)).thenReturn(null);
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        assertTrue(view.hasMember());
        assertFalse(view.hasGroup());
        assertNull(view.group());
        assertEquals(AttendanceDayType.NONE, view.dayType(MONDAY));
        assertEquals(0, view.workdayCount());
    }

    @Test
    void missingShiftKeepsCalendarFactsAnswerable() {
        // 组在、班次没了：日类型仍可判定，日工时给空形状（0），拒绝文案留给消费方。
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(null);
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        assertTrue(view.hasMember());
        assertTrue(view.hasGroup());
        assertNull(view.shift());
        assertEquals(AttendanceDayType.WORKDAY, view.dayType(MONDAY));
        assertEquals(5, view.workdayCount());
        assertEquals(0, BigDecimal.ZERO.compareTo(view.dailyHours()));
    }

    @Test
    void crossMonthRangeLoadsHolidaysOnceAndCountsAcrossMonths() {
        // 2026-02-27 周五 至 2026-03-03 周二：2/28 休假日、3/2 休假日、3/1 周日休息。
        stubHolidays(holiday(LocalDate.of(2026, 2, 28), AttendanceHoliday.DAY_TYPE_HOLIDAY),
                holiday(LocalDate.of(2026, 3, 2), AttendanceHoliday.DAY_TYPE_HOLIDAY));
        AttendanceCalendarView view = calendar.open(USER_ID,
                LocalDate.of(2026, 2, 27), LocalDate.of(2026, 3, 3));
        assertEquals(AttendanceDayType.HOLIDAY, view.dayType(LocalDate.of(2026, 2, 28)));
        assertEquals(AttendanceDayType.HOLIDAY, view.dayType(LocalDate.of(2026, 3, 2)));
        assertEquals(AttendanceDayType.REST, view.dayType(LocalDate.of(2026, 3, 1)));
        assertEquals(2, view.workdayCount());
        // 区间节假日一次装载：反复问日类型不逐日回表。
        verify(holidayRepository, times(1)).listBetween(any(), any());
    }

    @Test
    void dailyHoursDeductsLunchInsideShift() {
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, MONDAY);
        // 09:00–18:00 扣 12:00–13:00 午休 = 8 小时。
        assertEquals(0, new BigDecimal("8.00").compareTo(view.dailyHours()));

        AttendanceShift noLunch = standardShift();
        noLunch.setLunchStart(null);
        noLunch.setLunchEnd(null);
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(noLunch);
        AttendanceCalendarView noLunchView = calendar.open(USER_ID, MONDAY, MONDAY);
        // 无午休不减：09:00–18:00 = 9 小时。
        assertEquals(0, new BigDecimal("9.00").compareTo(noLunchView.dailyHours()));
    }

    @Test
    void nonPositiveOrMissingDailyHoursFallBackToEight() {
        // 下班不晚于上班：兜底 8 小时。
        AttendanceShift degenerate = standardShift();
        degenerate.setEndTime(LocalTime.of(9, 0));
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(degenerate);
        assertEquals(0, new BigDecimal("8").compareTo(
                calendar.open(USER_ID, MONDAY, MONDAY).dailyHours()));

        // 午休吞掉整段班：非正工时兜底 8 小时。
        AttendanceShift swallowed = standardShift();
        swallowed.setLunchStart(LocalTime.of(9, 0));
        swallowed.setLunchEnd(LocalTime.of(18, 0));
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(swallowed);
        assertEquals(0, new BigDecimal("8").compareTo(
                calendar.open(USER_ID, MONDAY, MONDAY).dailyHours()));

        // 班次时刻缺失：兜底 8 小时。
        AttendanceShift noTimes = standardShift();
        noTimes.setStartTime(null);
        noTimes.setEndTime(null);
        when(shiftRepository.getById(SHIFT_ID)).thenReturn(noTimes);
        assertEquals(0, new BigDecimal("8").compareTo(
                calendar.open(USER_ID, MONDAY, MONDAY).dailyHours()));
    }

    @Test
    void opensContextOnceAndAnswersRepeatedlyWithoutRequerying() {
        stubHolidays(holiday(WEDNESDAY, AttendanceHoliday.DAY_TYPE_HOLIDAY));
        AttendanceCalendarView view = calendar.open(USER_ID, MONDAY, SUNDAY);
        for (LocalDate date = MONDAY; !date.isAfter(SUNDAY); date = date.plusDays(1)) {
            view.dayType(date);
            view.isWorkday(date);
        }
        view.workdayCount();
        view.dailyHours();
        // 打开视图只装载一次成员/考勤组/班次/节假日，反复问不再回表。
        verify(memberRepository, times(1)).findByUserId(USER_ID);
        verify(groupRepository, times(1)).getById(GROUP_ID);
        verify(shiftRepository, times(1)).getById(SHIFT_ID);
        verify(holidayRepository, times(1)).listBetween(any(), any());
    }

    @Test
    void openBatchLoadsMembersGroupsShiftsAndHolidaysInConstantQueries() {
        long secondUser = 29302L;
        long ungroupedUser = 29303L;
        AttendanceGroupMember secondMember = new AttendanceGroupMember();
        secondMember.setUserId(secondUser);
        secondMember.setGroupId(GROUP_ID);

        when(memberRepository.listByUserIds(anyCollection()))
                .thenReturn(List.of(memberOf(), secondMember));
        when(groupRepository.listByIds(anyCollection()))
                .thenReturn(List.of(groupOf("1,2,3,4,5")));
        when(shiftRepository.listByIds(anyCollection()))
                .thenReturn(List.of(standardShift()));
        stubHolidays(holiday(WEDNESDAY, AttendanceHoliday.DAY_TYPE_HOLIDAY));

        Map<Long, AttendanceCalendarView> views = calendar.openBatch(
                List.of(USER_ID, secondUser, ungroupedUser), MONDAY, SUNDAY);

        assertEquals(3, views.size());
        assertTrue(views.get(USER_ID).hasGroup());
        assertEquals(4, views.get(USER_ID).workdayCount());
        assertTrue(views.get(secondUser).hasGroup());
        assertEquals(4, views.get(secondUser).workdayCount());
        assertFalse(views.get(ungroupedUser).hasGroup());
        assertEquals(0, views.get(ungroupedUser).workdayCount());

        verify(memberRepository, times(1)).listByUserIds(anyCollection());
        verify(groupRepository, times(1)).listByIds(anyCollection());
        verify(shiftRepository, times(1)).listByIds(anyCollection());
        verify(holidayRepository, times(1)).listBetween(MONDAY, SUNDAY);
        verify(memberRepository, never()).findByUserId(any());
        verify(groupRepository, never()).getById(any());
        verify(shiftRepository, never()).getById(any());
    }
}
