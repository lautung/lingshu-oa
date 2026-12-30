package com.lautung.lingshu.oa.attendance.condition;

import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceLeaveTypeRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceBusinessTypes;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeave;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveType;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 请假条件字段提供方（#593）：声明字段齐全，取值只信服务端定稿的请假单。 */
class AttendanceLeaveConditionFieldProviderTest {

    private static final long APPLICANT_ID = 2L;
    private static final long DEPT_ID = 100L;
    private static final long LEAVE_ID = 7L;
    private static final long LEAVE_TYPE_ID = 101L;

    private final AttendanceLeaveRepository leaveRepository = mock(AttendanceLeaveRepository.class);
    private final AttendanceLeaveTypeRepository leaveTypeRepository =
            mock(AttendanceLeaveTypeRepository.class);
    private final AttendanceUserRepository userRepository = mock(AttendanceUserRepository.class);
    private final AttendanceLeaveConditionFieldProvider provider = new AttendanceLeaveConditionFieldProvider(
            leaveRepository, leaveTypeRepository, userRepository);

    @BeforeEach
    void stubLeaveTypes() {
        when(leaveTypeRepository.listAllOrderedBySortNo()).thenReturn(List.of(
                leaveType(LEAVE_TYPE_ID, "年假"), leaveType(102L, "事假")));
    }

    @Test
    void declaresApplicantDeptLeaveTypeDaysAndHoursFieldsWithOperators() {
        assertEquals(AttendanceBusinessTypes.LEAVE, provider.businessType());

        List<ConditionFieldDefinition> fields = provider.fields();
        assertEquals(List.of("applicantId", "applicantDeptId", "leaveTypeId", "leaveDays", "leaveHours"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals("申请人", fields.get(0).label());
        assertEquals(ConditionFieldType.USER, fields.get(0).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(0).operators());
        assertEquals("申请部门", fields.get(1).label());
        assertEquals(ConditionFieldType.DEPT, fields.get(1).type());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN), fields.get(1).operators());
        assertEquals("假期类型", fields.get(2).label());
        assertEquals(ConditionFieldType.OPTION, fields.get(2).type());
        assertEquals(List.of(ConditionOperator.EQ, ConditionOperator.NE, ConditionOperator.ONE_OF),
                fields.get(2).operators());
        assertEquals(List.of(
                new ConditionFieldDefinition.Option("年假", String.valueOf(LEAVE_TYPE_ID)),
                new ConditionFieldDefinition.Option("事假", "102")), fields.get(2).options());
        assertEquals("请假天数", fields.get(3).label());
        assertEquals(ConditionFieldType.NUMBER, fields.get(3).type());
        assertEquals(List.of(ConditionOperator.GT, ConditionOperator.GTE, ConditionOperator.EQ,
                ConditionOperator.NE, ConditionOperator.LT, ConditionOperator.LTE,
                ConditionOperator.BETWEEN), fields.get(3).operators());
        assertEquals("请假小时数", fields.get(4).label());
        assertEquals(ConditionFieldType.NUMBER, fields.get(4).type());
    }

    @Test
    void readsFinalizedDaysHoursAndLeaveTypeFromLeaveDocumentNotFormValues() {
        when(leaveRepository.getById(LEAVE_ID)).thenReturn(leave(APPLICANT_ID, LEAVE_TYPE_ID, 4,
                new BigDecimal("32.00")));
        SysUser user = new SysUser();
        user.setId(APPLICANT_ID);
        user.setDeptId(DEPT_ID);
        when(userRepository.getById(APPLICANT_ID)).thenReturn(user);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                APPLICANT_ID, AttendanceBusinessTypes.LEAVE, LEAVE_ID,
                "{\"formData\":{\"leaveDays\":\"99\",\"leaveHours\":\"99\"}}"));

        assertEquals(String.valueOf(LEAVE_TYPE_ID), values.get("leaveTypeId"));
        assertEquals(4, values.get("leaveDays"));
        assertEquals(new BigDecimal("32.00"), values.get("leaveHours"));
        assertEquals(String.valueOf(APPLICANT_ID), values.get("applicantId"));
        assertEquals(String.valueOf(DEPT_ID), values.get("applicantDeptId"));
    }

    @Test
    void missingApplicantDepartmentIsNotAMappingFailure() {
        when(leaveRepository.getById(LEAVE_ID)).thenReturn(leave(APPLICANT_ID, LEAVE_TYPE_ID, 3,
                new BigDecimal("24.00")));
        when(userRepository.getById(APPLICANT_ID)).thenReturn(null);

        Map<String, Object> values = provider.values(new BusinessConditionContext(
                APPLICANT_ID, AttendanceBusinessTypes.LEAVE, LEAVE_ID, null));

        assertEquals(3, values.get("leaveDays"));
        assertEquals(new BigDecimal("24.00"), values.get("leaveHours"));
        assertNull(values.get("applicantDeptId"));
    }

    @Test
    void missingOrInconsistentLeaveDocumentBlocksMappingExplicitly() {
        assertMappingFailure(null, "条件字段映射失败：缺少请假单标识");
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, null, null), "条件字段映射失败：缺少请假单标识");

        when(leaveRepository.getById(99L)).thenReturn(null);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 99L, null), "条件字段映射失败：请假单不存在");

        AttendanceLeave noApplicant = leave(null, LEAVE_TYPE_ID, 1, new BigDecimal("8.00"));
        when(leaveRepository.getById(8L)).thenReturn(noApplicant);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 8L, null), "条件字段映射失败：申请人缺失");

        AttendanceLeave otherApplicant = leave(3L, LEAVE_TYPE_ID, 1, new BigDecimal("8.00"));
        when(leaveRepository.getById(9L)).thenReturn(otherApplicant);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 9L, null), "条件字段映射失败：申请人与请假单不一致");

        AttendanceLeave noType = leave(APPLICANT_ID, null, 1, new BigDecimal("8.00"));
        when(leaveRepository.getById(10L)).thenReturn(noType);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 10L, null), "条件字段映射失败：假期类型缺失");

        AttendanceLeave noDays = leave(APPLICANT_ID, LEAVE_TYPE_ID, null, new BigDecimal("8.00"));
        when(leaveRepository.getById(11L)).thenReturn(noDays);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 11L, null), "条件字段映射失败：请假天数缺失");

        AttendanceLeave zeroDays = leave(APPLICANT_ID, LEAVE_TYPE_ID, 0, new BigDecimal("8.00"));
        when(leaveRepository.getById(12L)).thenReturn(zeroDays);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 12L, null), "条件字段映射失败：请假天数缺失");

        AttendanceLeave noHours = leave(APPLICANT_ID, LEAVE_TYPE_ID, 1, null);
        when(leaveRepository.getById(13L)).thenReturn(noHours);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 13L, null), "条件字段映射失败：请假小时数缺失");

        AttendanceLeave zeroHours = leave(APPLICANT_ID, LEAVE_TYPE_ID, 1, BigDecimal.ZERO);
        when(leaveRepository.getById(14L)).thenReturn(zeroHours);
        assertMappingFailure(new BusinessConditionContext(APPLICANT_ID,
                AttendanceBusinessTypes.LEAVE, 14L, null), "条件字段映射失败：请假小时数缺失");
    }

    private void assertMappingFailure(BusinessConditionContext context, String expectedMessage) {
        BusinessException failure = assertThrows(BusinessException.class,
                () -> provider.values(context));
        assertEquals(201, failure.getCode());
        assertEquals(expectedMessage, failure.getMessage());
    }

    private static AttendanceLeaveType leaveType(Long id, String name) {
        AttendanceLeaveType type = new AttendanceLeaveType();
        type.setId(id);
        type.setName(name);
        return type;
    }

    private static AttendanceLeave leave(Long applicantId, Long leaveTypeId, Integer days,
                                         BigDecimal hours) {
        AttendanceLeave leave = new AttendanceLeave();
        leave.setId(LEAVE_ID);
        leave.setApplicantId(applicantId);
        leave.setLeaveTypeId(leaveTypeId);
        leave.setDays(days);
        leave.setHours(hours);
        return leave;
    }
}
