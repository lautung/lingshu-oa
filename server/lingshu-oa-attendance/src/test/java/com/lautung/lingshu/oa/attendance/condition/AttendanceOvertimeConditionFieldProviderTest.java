package com.lautung.lingshu.oa.attendance.condition;

import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendar;
import com.lautung.lingshu.oa.attendance.calendar.AttendanceCalendarView;
import com.lautung.lingshu.oa.attendance.repository.AttendanceOvertimeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceBusinessTypes;
import com.lautung.lingshu.oa.model.attendance.AttendanceDayType;
import com.lautung.lingshu.oa.model.attendance.AttendanceOvertime;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 加班条件字段提供方（#594）：声明字段齐全，取值只信服务端定稿单据与考勤日历。 */
class AttendanceOvertimeConditionFieldProviderTest {

    private static final long APPLICANT_ID = 2L;
    private static final long DEPT_ID = 100L;
    private static final long OVERTIME_ID = 7L;
    private static final LocalDate OVERTIME_DATE = LocalDate.of(2026, 12, 12);

    private final AttendanceOvertimeRepository overtimeRepository =
            mock(AttendanceOvertimeRepository.class);
    private final AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
    private final AttendanceCalendar calendar = mock(AttendanceCalendar.class);
    private final AttendanceCalendarView calendarView = mock(AttendanceCalendarView.class);
    private final AttendanceOvertimeConditionFieldProvider provider =
            new AttendanceOvertimeConditionFieldProvider(overtimeRepository, userRepository, calendar);

    @BeforeEach
    void stubCalendar() {
        when(calendar.open(APPLICANT_ID, OVERTIME_DATE, OVERTIME_DATE)).thenReturn(calendarView);
    }

    @Test
    void declaresApplicantDeptDateHoursAndDayTypeFieldsWithoutReason() {
        assertEquals(AttendanceBusinessTypes.OVERTIME, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("applicantId", "applicantDeptId", "overtimeDate", "overtimeHours", "dayType"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals("申请人", fields.get(0).label());
        assertEquals(ConditionFieldType.USER, fields.get(0).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(0).operators());
        assertEquals("申请部门", fields.get(1).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(1).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(1).operators());
        assertEquals("加班日期", fields.get(2).label());
        assertEquals(ConditionFieldType.DATE, fields.get(2).type());
        assertEquals(List.of(ConditionOperator.BEFORE, ConditionOperator.AFTER,
                ConditionOperator.BETWEEN), fields.get(2).operators());
        assertEquals("加班时长", fields.get(3).label());
        assertEquals(ConditionFieldType.NUMBER, fields.get(3).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(3).operators());
        assertEquals("日类型", fields.get(4).label());
        assertEquals(ConditionFieldType.OPTION, fields.get(4).type());
        assertEquals(List.of(ConditionOperator.EQ, ConditionOperator.NE, ConditionOperator.ONE_OF),
                fields.get(4).operators());
        assertEquals(List.of(
                new ConditionFieldDefinition.Option("工作日", "WORKDAY"),
                new ConditionFieldDefinition.Option("休息日", "REST"),
                new ConditionFieldDefinition.Option("休假日", "HOLIDAY"),
                new ConditionFieldDefinition.Option("补班日", "MAKEUP")), fields.get(4).options());
        assertFalse(fields.stream().anyMatch(field -> "reason".equals(field.field())));
        assertFalse(fields.stream().anyMatch(field -> "事由".equals(field.label())));
    }

    @Test
    void readsFinalizedHoursDateAndCalendarDayTypeFromOvertimeDocumentNotFormValues() {
        when(overtimeRepository.getById(OVERTIME_ID)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, new BigDecimal("4.50"), "t594加班"));
        SysUser user = new SysUser();
        user.setId(APPLICANT_ID);
        user.setDeptId(DEPT_ID);
        when(userRepository.getById(APPLICANT_ID)).thenReturn(user);
        when(calendarView.dayType(OVERTIME_DATE)).thenReturn(AttendanceDayType.MAKEUP);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                APPLICANT_ID, AttendanceBusinessTypes.OVERTIME, OVERTIME_ID,
                "{\"formData\":{\"overtimeHours\":\"99\",\"overtimeDate\":\"1999-01-01\","
                        + "\"dayType\":\"REST\",\"reason\":\"伪造事由\"}}"));

        assertEquals(LocalDate.of(2026, 12, 12), values.get("overtimeDate"));
        assertEquals(new BigDecimal("4.50"), values.get("overtimeHours"));
        assertEquals("MAKEUP", values.get("dayType"));
        assertEquals(String.valueOf(APPLICANT_ID), values.get("applicantId"));
        assertEquals(String.valueOf(DEPT_ID), values.get("applicantDeptId"));
        assertFalse(values.containsKey("reason"));
        verify(calendar).open(APPLICANT_ID, OVERTIME_DATE, OVERTIME_DATE);
    }

    @Test
    void mapsEveryCalendarDayTypeToStableOptionValue() {
        when(overtimeRepository.getById(OVERTIME_ID)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, new BigDecimal("8.00"), "t594加班"));
        when(userRepository.getById(APPLICANT_ID)).thenReturn(null);

        Map<Integer, String> expected = Map.of(
                AttendanceDayType.WORKDAY, "WORKDAY",
                AttendanceDayType.REST, "REST",
                AttendanceDayType.HOLIDAY, "HOLIDAY",
                AttendanceDayType.MAKEUP, "MAKEUP");
        for (Map.Entry<Integer, String> entry : expected.entrySet()) {
            when(calendarView.dayType(OVERTIME_DATE)).thenReturn(entry.getKey());
            Map<String, Object> values = provider.values(new BusinessConditionContext(
                    APPLICANT_ID, AttendanceBusinessTypes.OVERTIME, OVERTIME_ID, null));
            assertEquals(entry.getValue(), values.get("dayType"));
        }
    }

    @Test
    void ungroupedApplicantGetsNullDayTypeWithoutBlockingMapping() {
        when(overtimeRepository.getById(OVERTIME_ID)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, new BigDecimal("4.00"), "t594加班"));
        when(userRepository.getById(APPLICANT_ID)).thenReturn(null);
        when(calendarView.dayType(OVERTIME_DATE)).thenReturn(AttendanceDayType.NONE);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                APPLICANT_ID, AttendanceBusinessTypes.OVERTIME, OVERTIME_ID, null));

        assertTrue(values.containsKey("dayType"));
        assertNull(values.get("dayType"));
        assertEquals(new BigDecimal("4.00"), values.get("overtimeHours"));
        assertNull(values.get("applicantDeptId"));
    }

    @Test
    void missingApplicantDepartmentIsNotAMappingFailure() {
        when(overtimeRepository.getById(OVERTIME_ID)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, new BigDecimal("6.00"), "t594加班"));
        when(userRepository.getById(APPLICANT_ID)).thenReturn(null);
        when(calendarView.dayType(OVERTIME_DATE)).thenReturn(AttendanceDayType.REST);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                APPLICANT_ID, AttendanceBusinessTypes.OVERTIME, OVERTIME_ID, null));

        assertEquals(new BigDecimal("6.00"), values.get("overtimeHours"));
        assertEquals("REST", values.get("dayType"));
        assertNull(values.get("applicantDeptId"));
    }

    @Test
    void missingOrInconsistentOvertimeDocumentBlocksMappingExplicitly() {
        assertMappingFailure(null, "条件字段映射失败：缺少加班单标识");
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, null, null), "条件字段映射失败：缺少加班单标识");

        when(overtimeRepository.getById(99L)).thenReturn(null);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 99L, null), "条件字段映射失败：加班单不存在");

        when(overtimeRepository.getById(8L)).thenReturn(overtime(
                null, OVERTIME_DATE, new BigDecimal("4.00"), "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 8L, null), "条件字段映射失败：申请人缺失");

        when(overtimeRepository.getById(9L)).thenReturn(overtime(
                3L, OVERTIME_DATE, new BigDecimal("4.00"), "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 9L, null), "条件字段映射失败：申请人与加班单不一致");

        when(overtimeRepository.getById(10L)).thenReturn(overtime(
                APPLICANT_ID, null, new BigDecimal("4.00"), "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 10L, null), "条件字段映射失败：加班日期缺失");

        when(overtimeRepository.getById(11L)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, null, "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 11L, null), "条件字段映射失败：加班时长缺失");

        when(overtimeRepository.getById(12L)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, BigDecimal.ZERO, "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 12L, null), "条件字段映射失败：加班时长缺失");

        when(overtimeRepository.getById(13L)).thenReturn(overtime(
                APPLICANT_ID, OVERTIME_DATE, new BigDecimal("-1.00"), "t594加班"));
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.OVERTIME, 13L, null), "条件字段映射失败：加班时长缺失");
    }

    private void assertMappingFailure(BusinessConditionContext context, String expectedMessage) {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> provider.values(context));
        assertEquals(201, failure.getCode());
        assertEquals(expectedMessage, failure.getMessage());
    }

    private static AttendanceOvertime overtime(Long applicantId, LocalDate date,
                                               BigDecimal hours, String reason) {
        AttendanceOvertime overtime = new AttendanceOvertime();
        overtime.setId(OVERTIME_ID);
        overtime.setApplicantId(applicantId);
        overtime.setOvertimeDate(date);
        overtime.setHours(hours);
        overtime.setReason(reason);
        return overtime;
    }
}
